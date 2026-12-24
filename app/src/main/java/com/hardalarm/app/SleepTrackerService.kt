package com.hardalarm.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.sqrt

/**
 * Tracks a sleep session from the bedside nightstand:
 * - Waits cleanly for sleep sounds to finish (optional, speaker-safe mode)
 * - Uses adaptive ambient noise floor so nearby speaker doesn't spam false clips
 * - Records snore & night sound clips directly to WAV files with 1s pre-roll
 * - Builds acoustic timeline buckets & pulls smartwatch Heart Rate via Health Connect on wake-up
 */
class SleepTrackerService : Service() {

    @Volatile
    private var running = false
    private var monitorThread: Thread? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private var sessionId: String = ""
    private var sessionStartMillis: Long = 0L
    private var initialMixSummary: String = "Тишина"
    private var micEnabled: Boolean = false
    private var waitForSoundTimer: Boolean = true
    private var sensitivity: SnoreSensitivity = SnoreSensitivity.LOW

    private val recordedClips = mutableListOf<SleepClip>()
    private val timelineBuckets = mutableListOf<SleepMinuteBucket>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                if (!running) {
                    startTrackingSession()
                }
            }
            ACTION_STOP_AND_SAVE, ACTION_FINISH_FROM_ALARM -> {
                val fromAlarm = intent.action == ACTION_FINISH_FROM_ALARM
                stopAndFinalizeSession(fromAlarm)
                return START_NOT_STICKY
            }
        }
        return START_STICKY
    }

    private fun hasMicPermission(): Boolean {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun startTrackingSession() {
        sessionId = "s_${System.currentTimeMillis()}"
        sessionStartMillis = System.currentTimeMillis()
        recordedClips.clear()
        timelineBuckets.clear()

        val mix = SleepRepository.loadMix(this)
        initialMixSummary = mix.activeSummary()
        micEnabled = SleepRepository.isSnoreRecordingEnabled(this) && hasMicPermission()
        waitForSoundTimer = SleepRepository.isWaitForSoundTimerEnabled(this)
        sensitivity = SleepRepository.getSnoreSensitivity(this)

        running = true
        isTracking = true
        isStarting = false
        trackingStartMillis = sessionStartMillis
        liveClipsCount = 0
        liveLevelPercent = 0
        liveStatusText = if (micEnabled) "Калибровка тишины..." else "Трекер сна активен"

        val notif = buildNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && micEnabled) {
                startForeground(NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(NOTIFICATION_ID, notif)
            }
        } catch (_: SecurityException) {
            micEnabled = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(NOTIFICATION_ID, notif)
            }
        }

        acquireWakeLock()

        monitorThread = Thread({ runMonitorLoop() }, "HardAlarm-SleepTracker").apply {
            start()
        }
    }

    private fun stopAndFinalizeSession(fromAlarm: Boolean) {
        if (!running && !isTracking) {
            stopSelf()
            return
        }
        running = false
        isTracking = false
        isStarting = false
        liveLevelPercent = 0

        val t = monitorThread
        monitorThread = null
        if (t != null && t !== Thread.currentThread()) {
            try {
                t.join(1200L)
            } catch (_: Exception) {
            }
        }

        // Also stop sleep sounds when waking up
        if (SleepSoundService.isPlaying) {
            try {
                startService(Intent(this, SleepSoundService::class.java).apply {
                    action = SleepSoundService.ACTION_STOP
                })
            } catch (_: Exception) {
            }
        }

        val endMillis = System.currentTimeMillis()
        val durationMin = (endMillis - sessionStartMillis) / 60_000L

        // Save session if at least 1 minute (or if clips were recorded / alarm triggered)
        if (durationMin >= 1L || recordedClips.isNotEmpty() || fromAlarm) {
            val clipsCopy = synchronized(recordedClips) { recordedClips.toList() }
            val bucketsCopy = synchronized(timelineBuckets) {
                if (timelineBuckets.isEmpty()) {
                    listOf(SleepMinuteBucket(sessionStartMillis, 12, 0))
                } else {
                    timelineBuckets.toList()
                }
            }
            val snoreCount = clipsCopy.count { it.isSnore }
            val snoreSec = clipsCopy.filter { it.isSnore }.sumOf { it.durationSeconds }
            val score = calculateSleepScore(durationMin.coerceAtLeast(1L), snoreSec, bucketsCopy)

            val session = SleepSession(
                id = sessionId,
                startMillis = sessionStartMillis,
                endMillis = endMillis,
                sleepScore = score,
                snoreCount = snoreCount,
                snoreTotalSeconds = snoreSec,
                soundMixSummary = initialMixSummary,
                clips = clipsCopy,
                buckets = bucketsCopy,
                heartRatePoints = emptyList()
            )
            SleepRepository.addOrUpdateSession(this, session)
            lastCompletedSessionId = session.id

            // Async fetch smartwatch Heart Rate from Health Connect on app-level scope
            HealthConnectManager.syncSessionHeartRateAsync(
                applicationContext,
                session.id,
                sessionStartMillis,
                endMillis
            )
        }

        releaseWakeLock()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        running = false
        isTracking = false
        isStarting = false
        releaseWakeLock()
        super.onDestroy()
    }

    private fun runMonitorLoop() {
        val sampleRate = 16000
        val chunkSamples = 1600 // 100 ms
        var recorder: AudioRecord? = null

        val preRollChunks = ArrayDeque<ShortArray>() // 1.0 sec pre-roll (10 chunks)
        var noiseFloor = 380f
        var calibratedChunks = 0

        var isRecordingClip = false
        var clipBuffer: ByteArrayOutputStream? = null
        var clipStartMs = 0L
        var clipSilenceChunks = 0
        var clipTotalChunks = 0
        var clipPeakRms = 0f
        var clipZcrSum = 0f
        var clipSnoreFrames = 0

        var bucketStartMs = System.currentTimeMillis()
        var bucketNoiseAcc = 0f
        var bucketCount = 0
        var bucketSnoreSec = 0

        val readBuf = ShortArray(chunkSamples)

        fun flushActiveClip() {
            if (!isRecordingClip) return
            val bytes = clipBuffer?.toByteArray()
            val durSec = (clipTotalChunks / 10).coerceAtLeast(1)
            val avgZcr = if (clipTotalChunks > 0) clipZcrSum / clipTotalChunks else 0.2f
            // Snoring generally has lower zero-crossing rate (low-mid rumble) and multiple strong frames
            val isSnore = avgZcr < 0.17f && clipSnoreFrames >= 8

            if (bytes != null && durSec >= 2 && synchronized(recordedClips) { recordedClips.size < MAX_CLIPS_PER_NIGHT }) {
                val dir = File(filesDir, "sleep_clips/$sessionId")
                dir.mkdirs()
                val clipId = UUID.randomUUID().toString().take(8)
                val outFile = File(dir, "clip_${clipStartMs}_$clipId.wav")
                if (writeWavFile(outFile, bytes, sampleRate)) {
                    val peakPct = ((clipPeakRms / 8000f) * 100f).toInt().coerceIn(10, 100)
                    val clip = SleepClip(
                        id = clipId,
                        timestampMillis = clipStartMs,
                        durationSeconds = durSec,
                        filePath = outFile.absolutePath,
                        isSnore = isSnore,
                        peakLevel = peakPct
                    )
                    synchronized(recordedClips) {
                        recordedClips.add(clip)
                        liveClipsCount = recordedClips.size
                    }
                    if (isSnore) {
                        bucketSnoreSec += durSec
                    }
                }
            }
            isRecordingClip = false
            clipBuffer = null
            clipTotalChunks = 0
            clipSilenceChunks = 0
            clipPeakRms = 0f
            clipZcrSum = 0f
            clipSnoreFrames = 0
        }

        fun recordBucketIfReady(nowMs: Long, force: Boolean = false) {
            if (!force && nowMs - bucketStartMs < BUCKET_INTERVAL_MS) return
            if (bucketCount > 0) {
                val avgLevel = (bucketNoiseAcc / bucketCount).toInt().coerceIn(6, 100)
                synchronized(timelineBuckets) {
                    if (timelineBuckets.size < 200) {
                        timelineBuckets.add(SleepMinuteBucket(bucketStartMs, avgLevel, bucketSnoreSec))
                    }
                }
            } else if (!micEnabled) {
                synchronized(timelineBuckets) {
                    if (timelineBuckets.size < 200) {
                        timelineBuckets.add(SleepMinuteBucket(bucketStartMs, 14, 0))
                    }
                }
            }
            bucketStartMs = nowMs
            bucketNoiseAcc = 0f
            bucketCount = 0
            bucketSnoreSec = 0
        }

        try {
            while (running) {
                val nowMs = System.currentTimeMillis()
                recordBucketIfReady(nowMs, force = false)

                if (!micEnabled) {
                    liveStatusText = "Трекер сна активен (без микрофона)"
                    liveLevelPercent = 0
                    try {
                        Thread.sleep(1000L)
                    } catch (_: InterruptedException) {
                        break
                    }
                    continue
                }

                // Never record the morning alarm ringtone as a fake snore clip
                if (AlarmRingService.isServiceRunning) {
                    if (isRecordingClip) {
                        isRecordingClip = false
                        clipBuffer = null
                        clipTotalChunks = 0
                        clipSilenceChunks = 0
                    }
                    if (recorder != null) {
                        runCatching { recorder?.stop(); recorder?.release() }
                        recorder = null
                    }
                    liveStatusText = "Пауза записи во время звонка будильника"
                    liveLevelPercent = 0
                    try {
                        Thread.sleep(500L)
                    } catch (_: InterruptedException) {
                        break
                    }
                    continue
                }

                // Speaker-safe standby: wait until sleep sound timer fades out
                val waitingForSounds = waitForSoundTimer &&
                    SleepSoundService.isPlaying &&
                    SleepSoundService.timerEndMillis > nowMs

                if (waitingForSounds) {
                    if (isRecordingClip) flushActiveClip()
                    if (recorder != null) {
                        runCatching { recorder?.stop(); recorder?.release() }
                        recorder = null
                    }
                    val leftMin = (((SleepSoundService.timerEndMillis - nowMs) + 59_999L) / 60_000L).coerceAtLeast(1L)
                    liveStatusText = "Запись храпа стартанёт после таймера (через $leftMin мин)"
                    liveLevelPercent = 0
                    try {
                        Thread.sleep(1000L)
                    } catch (_: InterruptedException) {
                        break
                    }
                    continue
                }

                // Initialize AudioRecord lazily
                if (recorder == null) {
                    val minBuf = AudioRecord.getMinBufferSize(
                        sampleRate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT
                    ).coerceAtLeast(chunkSamples * 4)
                    try {
                        val ar = AudioRecord(
                            MediaRecorder.AudioSource.MIC,
                            sampleRate,
                            AudioFormat.CHANNEL_IN_MONO,
                            AudioFormat.ENCODING_PCM_16BIT,
                            minBuf
                        )
                        if (ar.state == AudioRecord.STATE_INITIALIZED) {
                            ar.startRecording()
                            recorder = ar
                            calibratedChunks = 0
                            noiseFloor = 380f
                            preRollChunks.clear()
                        } else {
                            ar.release()
                            micEnabled = false
                            liveStatusText = "Микрофон недоступен"
                            continue
                        }
                    } catch (_: SecurityException) {
                        micEnabled = false
                        liveStatusText = "Нет доступа к микрофону"
                        continue
                    } catch (_: Exception) {
                        micEnabled = false
                        liveStatusText = "Ошибка запуска микрофона"
                        continue
                    }
                }

                val read = recorder.read(readBuf, 0, chunkSamples)
                if (read <= 0) {
                    try { Thread.sleep(50L) } catch (_: InterruptedException) { break }
                    continue
                }

                // Compute RMS and zero-crossing rate
                var sumSq = 0.0
                var crossings = 0
                for (i in 0 until read) {
                    val s = readBuf[i].toDouble()
                    sumSq += s * s
                    if (i > 0 && ((readBuf[i - 1] >= 0 && readBuf[i] < 0) || (readBuf[i - 1] < 0 && readBuf[i] >= 0))) {
                        crossings++
                    }
                }
                val rms = sqrt(sumSq / read).toFloat()
                val zcr = crossings.toFloat() / read.toFloat()

                // Maintain 1-second pre-roll
                val copyChunk = readBuf.copyOf(read)
                preRollChunks.addLast(copyChunk)
                while (preRollChunks.size > 10) preRollChunks.removeFirst()

                // Initial 3-second room calibration
                if (calibratedChunks < 30) {
                    calibratedChunks++
                    noiseFloor = if (calibratedChunks == 1) rms.coerceAtLeast(180f) else (noiseFloor * 0.85f + rms * 0.15f)
                    liveStatusText = "Калибровка шума комнаты..."
                    liveLevelPercent = ((rms / 4500f) * 100f).toInt().coerceIn(2, 100)
                    continue
                }

                val levelPct = ((rms / 5500f) * 100f).toInt().coerceIn(5, 100)
                liveLevelPercent = levelPct
                bucketNoiseAcc += levelPct
                bucketCount++

                val triggerRms = maxOf(noiseFloor * sensitivity.ratioThreshold, sensitivity.minRms)
                val isLoud = rms >= triggerRms

                if (!isRecordingClip) {
                    // Gently adapt baseline room/speaker floor when quiet
                    noiseFloor = (noiseFloor * 0.992f + rms.coerceAtMost(noiseFloor * 1.6f) * 0.008f)
                        .coerceIn(140f, 3200f)

                    liveStatusText = if (liveClipsCount > 0) {
                        "Мониторинг сна · записей: $liveClipsCount"
                    } else {
                        "Тихий мониторинг храпа активен"
                    }

                    if (isLoud && synchronized(recordedClips) { recordedClips.size < MAX_CLIPS_PER_NIGHT }) {
                        isRecordingClip = true
                        clipStartMs = nowMs
                        clipBuffer = ByteArrayOutputStream(sampleRate * 2 * 6)
                        clipSilenceChunks = 0
                        clipTotalChunks = 0
                        clipPeakRms = rms
                        clipZcrSum = 0f
                        clipSnoreFrames = 0
                        for (pre in preRollChunks) {
                            appendPcmLittleEndian(clipBuffer!!, pre)
                            clipTotalChunks++
                        }
                    }
                } else {
                    liveStatusText = "Запись ночного звука..."
                    appendPcmLittleEndian(clipBuffer!!, copyChunk)
                    clipTotalChunks++
                    if (rms > clipPeakRms) clipPeakRms = rms
                    clipZcrSum += zcr
                    if (isLoud) {
                        clipSilenceChunks = 0
                        if (zcr < 0.18f) clipSnoreFrames++
                    } else {
                        clipSilenceChunks++
                    }
                    // End clip after 2.2s of silence OR 14s max duration
                    if (clipSilenceChunks >= 22 || clipTotalChunks >= 140) {
                        flushActiveClip()
                    }
                }
            }
        } finally {
            flushActiveClip()
            recordBucketIfReady(System.currentTimeMillis(), force = true)
            runCatching { recorder?.stop(); recorder?.release() }
        }
    }

    private fun appendPcmLittleEndian(out: ByteArrayOutputStream, samples: ShortArray) {
        for (s in samples) {
            val v = s.toInt()
            out.write(v and 0xFF)
            out.write((v shr 8) and 0xFF)
        }
    }

    private fun writeWavFile(file: File, pcmData: ByteArray, sampleRate: Int): Boolean {
        return try {
            val totalAudioLen = pcmData.size.toLong()
            val totalDataLen = totalAudioLen + 36L
            val byteRate = sampleRate * 2L
            val header = ByteArray(44)
            header[0] = 'R'.code.toByte(); header[1] = 'I'.code.toByte()
            header[2] = 'F'.code.toByte(); header[3] = 'F'.code.toByte()
            header[4] = (totalDataLen and 0xff).toByte()
            header[5] = ((totalDataLen shr 8) and 0xff).toByte()
            header[6] = ((totalDataLen shr 16) and 0xff).toByte()
            header[7] = ((totalDataLen shr 24) and 0xff).toByte()
            header[8] = 'W'.code.toByte(); header[9] = 'A'.code.toByte()
            header[10] = 'V'.code.toByte(); header[11] = 'E'.code.toByte()
            header[12] = 'f'.code.toByte(); header[13] = 'm'.code.toByte()
            header[14] = 't'.code.toByte(); header[15] = ' '.code.toByte()
            header[16] = 16; header[17] = 0; header[18] = 0; header[19] = 0
            header[20] = 1; header[21] = 0 // PCM
            header[22] = 1; header[23] = 0 // Mono
            header[24] = (sampleRate and 0xff).toByte()
            header[25] = ((sampleRate shr 8) and 0xff).toByte()
            header[26] = ((sampleRate shr 16) and 0xff).toByte()
            header[27] = ((sampleRate shr 24) and 0xff).toByte()
            header[28] = (byteRate and 0xff).toByte()
            header[29] = ((byteRate shr 8) and 0xff).toByte()
            header[30] = ((byteRate shr 16) and 0xff).toByte()
            header[31] = ((byteRate shr 24) and 0xff).toByte()
            header[32] = 2; header[33] = 0 // Block align
            header[34] = 16; header[35] = 0 // Bits per sample
            header[36] = 'd'.code.toByte(); header[37] = 'a'.code.toByte()
            header[38] = 't'.code.toByte(); header[39] = 'a'.code.toByte()
            header[40] = (totalAudioLen and 0xff).toByte()
            header[41] = ((totalAudioLen shr 8) and 0xff).toByte()
            header[42] = ((totalAudioLen shr 16) and 0xff).toByte()
            header[43] = ((totalAudioLen shr 24) and 0xff).toByte()

            FileOutputStream(file).use { fos ->
                fos.write(header)
                fos.write(pcmData)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun calculateSleepScore(
        durationMin: Long,
        snoreSec: Int,
        buckets: List<SleepMinuteBucket>
    ): Int {
        // Duration component (max 65 pts, optimal 7.5–9h = 450–540 min)
        val durScore = when {
            durationMin >= 450 -> 65
            durationMin >= 360 -> 50 + ((durationMin - 360) * 15 / 90).toInt()
            durationMin >= 180 -> 30 + ((durationMin - 180) * 20 / 180).toInt()
            else -> (durationMin * 30 / 180).toInt().coerceAtLeast(15)
        }
        // Calmness component (max 35 pts, reduced by heavy snoring / noisy nights)
        val snorePenalty = (snoreSec / 18).coerceAtMost(22)
        val avgNoise = if (buckets.isNotEmpty()) buckets.map { it.noiseLevel }.average().toInt() else 15
        val noisePenalty = ((avgNoise - 25).coerceAtLeast(0) / 4).coerceAtMost(13)
        return (durScore + (35 - snorePenalty - noisePenalty)).coerceIn(25, 100)
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Отслеживание сна",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Ночной трекер сна и запись храпа"
            setSound(null, null)
            enableVibration(false)
        }
        nm.createNotificationChannel(channel)

        val openIntent = Intent(this, SleepSessionActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            this,
            40_001,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("Режим сна активен")
            .setContentText(if (micEnabled) "Мониторинг храпа и ночных звуков" else "Отслеживание времени сна")
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }

    private fun acquireWakeLock() {
        releaseWakeLock()
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "HardAlarm::SleepTrackerWakeLock"
            ).apply {
                acquire(12 * 60 * 60 * 1000L) // up to 12h
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {
        }
        wakeLock = null
    }

    companion object {
        const val ACTION_START = "com.hardalarm.app.SLEEP_TRACK_START"
        const val ACTION_STOP_AND_SAVE = "com.hardalarm.app.SLEEP_TRACK_STOP"
        const val ACTION_FINISH_FROM_ALARM = "com.hardalarm.app.SLEEP_TRACK_ALARM_DONE"
        private const val CHANNEL_ID = "hard_alarm_sleep_tracker_channel"
        private const val NOTIFICATION_ID = 203
        private const val MAX_CLIPS_PER_NIGHT = 25
        private const val BUCKET_INTERVAL_MS = 180_000L // 3 minutes

        @Volatile
        var isTracking: Boolean = false

        @Volatile
        var isStarting: Boolean = false

        @Volatile
        var trackingStartMillis: Long = 0L

        @Volatile
        var liveClipsCount: Int = 0

        @Volatile
        var liveLevelPercent: Int = 0

        @Volatile
        var liveStatusText: String = ""

        @Volatile
        var lastCompletedSessionId: String? = null
    }
}
