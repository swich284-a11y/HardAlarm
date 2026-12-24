package com.hardalarm.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tanh

class SleepSoundService : Service() {

    @Volatile
    private var running = false
    @Volatile
    private var currentMix: SleepSoundMix = SleepSoundMix()
    @Volatile
    private var playStartMillis: Long = 0L

    private var renderThread: Thread? = null
    private var audioTrack: AudioTrack? = null
    private var customPlayer: MediaPlayer? = null
    private var activeCustomUri: String = ""
    private var wakeLock: PowerManager.WakeLock? = null

    private val customLock = Any()
    private val trackLock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopPlayback()
                return START_NOT_STICKY
            }
            ACTION_EXTEND_TIMER -> {
                val addMin = intent.getIntExtra(EXTRA_MINUTES, 15)
                if (running) {
                    val base = if (timerEndMillis > System.currentTimeMillis()) {
                        timerEndMillis
                    } else {
                        System.currentTimeMillis()
                    }
                    timerEndMillis = base + addMin * 60_000L
                    updateNotification()
                }
                return START_STICKY
            }
            ACTION_UPDATE_MIX -> {
                currentMix = SleepRepository.loadMix(this)
                if (running) {
                    syncCustomPlayer(currentMix, currentEnvelopeMultiplier())
                    if (!currentMix.hasAnySound()) {
                        stopPlayback()
                        return START_NOT_STICKY
                    }
                    updateNotification()
                }
                return START_STICKY
            }
            ACTION_START -> {
                currentMix = SleepRepository.loadMix(this)
                customAudioError = false
                if (!currentMix.hasAnySound()) {
                    enterForeground()
                    stopPlayback()
                    return START_NOT_STICKY
                }
                val mins = currentMix.timerMinutes
                timerEndMillis = if (mins > 0) System.currentTimeMillis() + mins * 60_000L else 0L
                startPlayback()
            }
        }
        return START_STICKY
    }

    private fun enterForeground() {
        val notif = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(NOTIFICATION_ID, notif)
        }
    }

    private fun startPlayback() {
        enterForeground()
        acquireWakeLock()

        if (running && renderThread?.isAlive == true) {
            isPlaying = true
            syncCustomPlayer(currentMix, currentEnvelopeMultiplier())
            updateNotification()
            return
        }

        playStartMillis = System.currentTimeMillis()
        syncCustomPlayer(currentMix, 0.05f)
        running = true
        isPlaying = true
        renderThread = Thread({ runAudioLoop() }, "HardAlarm-SleepMixer").apply {
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    private fun stopPlayback() {
        running = false
        isPlaying = false
        timerEndMillis = 0L

        val t = renderThread
        renderThread = null
        if (t != null && t !== Thread.currentThread()) {
            try {
                t.join(500L)
            } catch (_: Exception) {
            }
        }

        releaseCustomPlayer()
        releaseAudioTrack()
        releaseWakeLock()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        running = false
        isPlaying = false
        timerEndMillis = 0L
        releaseCustomPlayer()
        releaseAudioTrack()
        releaseWakeLock()
        super.onDestroy()
    }

    private fun currentEnvelopeMultiplier(): Float {
        val now = System.currentTimeMillis()
        val fadeIn = ((now - playStartMillis).coerceAtLeast(0L).toFloat() / FADE_IN_MS.toFloat()).coerceIn(0f, 1f)
        val end = timerEndMillis
        if (end <= 0L) return fadeIn
        val left = end - now
        if (left <= 0L) return 0f
        val fadeOut = if (left < FADE_OUT_MS) (left.toFloat() / FADE_OUT_MS.toFloat()).coerceIn(0f, 1f) else 1f
        return fadeIn * fadeOut
    }

    private fun syncCustomPlayer(mix: SleepSoundMix, env: Float) {
        synchronized(customLock) {
            val uriStr = mix.customAudioUri.trim()
            val vol = (mix.customVolume / 100f) * env
            if (uriStr.isEmpty() || mix.customVolume <= 0) {
                releaseCustomPlayerLocked()
                return
            }
            if (customPlayer != null && activeCustomUri == uriStr) {
                try {
                    customPlayer?.setVolume(vol, vol)
                    if (customPlayer?.isPlaying == false) customPlayer?.start()
                } catch (_: Exception) {
                }
                return
            }
            releaseCustomPlayerLocked()
            try {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
                val mp = MediaPlayer()
                mp.setAudioAttributes(attrs)
                mp.setDataSource(this, Uri.parse(uriStr))
                mp.isLooping = true
                mp.prepare()
                mp.setVolume(vol, vol)
                mp.start()
                customPlayer = mp
                activeCustomUri = uriStr
                customAudioError = false
            } catch (_: Exception) {
                customAudioError = true
                releaseCustomPlayerLocked()
            }
        }
    }

    private fun releaseCustomPlayer() {
        synchronized(customLock) {
            releaseCustomPlayerLocked()
        }
    }

    private fun releaseCustomPlayerLocked() {
        try {
            customPlayer?.stop()
            customPlayer?.release()
        } catch (_: Exception) {
        }
        customPlayer = null
        activeCustomUri = ""
    }

    private fun releaseAudioTrack() {
        synchronized(trackLock) {
            try {
                audioTrack?.pause()
                audioTrack?.flush()
                audioTrack?.stop()
                audioTrack?.release()
            } catch (_: Exception) {
            }
            audioTrack = null
        }
    }

    private fun runAudioLoop() {
        val sampleRate = 22050
        val framesPerChunk = 1024
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(framesPerChunk * 4)

        val track = try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (_: Exception) {
            mainHandler.post { stopPlayback() }
            return
        }

        synchronized(trackLock) {
            audioTrack = track
        }
        try {
            track.play()
        } catch (_: Exception) {
            mainHandler.post { stopPlayback() }
            return
        }

        val pcm = ShortArray(framesPerChunk * 2)
        val dsp = SleepDspEngine(sampleRate)
        var lastCustomSyncMs = 0L

        while (running) {
            val end = timerEndMillis
            val now = System.currentTimeMillis()
            if (end > 0L && now >= end) {
                running = false
                break
            }
            val env = currentEnvelopeMultiplier()
            val mix = currentMix
            if (now - lastCustomSyncMs > 250L) {
                lastCustomSyncMs = now
                synchronized(customLock) {
                    val cVol = (mix.customVolume / 100f) * env
                    try {
                        customPlayer?.setVolume(cVol, cVol)
                    } catch (_: Exception) {
                    }
                }
            }

            dsp.renderStereo(pcm, framesPerChunk, mix, env)

            try {
                val written = track.write(pcm, 0, pcm.size)
                if (written < 0) break
            } catch (_: Exception) {
                break
            }
        }

        releaseAudioTrack()
        if (isPlaying) {
            mainHandler.post { stopPlayback() }
        }
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Звуки для сна",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Фоновый микшер звуков засыпания"
            setSound(null, null)
            enableVibration(false)
        }
        nm.createNotificationChannel(channel)

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_TAB, MainActivity.TAB_SLEEP)
        }
        val openPi = PendingIntent.getActivity(
            this,
            30_001,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, SleepSoundService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPi = PendingIntent.getService(
            this,
            30_002,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val timerText = if (timerEndMillis > System.currentTimeMillis()) {
            val minsLeft = (((timerEndMillis - System.currentTimeMillis()) + 59_999L) / 60_000L).coerceAtLeast(1L)
            "Таймер: ещё $minsLeft мин"
        } else {
            "Без таймера"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
            .setContentTitle("Звуки для сна · $timerText")
            .setContentText(currentMix.activeSummary())
            .setOngoing(true)
            .setContentIntent(openPi)
            .addAction(0, "Остановить", stopPi)
            .build()
    }

    private fun updateNotification() {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIFICATION_ID, buildNotification())
        } catch (_: Exception) {
        }
    }

    private fun acquireWakeLock() {
        releaseWakeLock()
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "HardAlarm::SleepSoundWakeLock"
            ).apply {
                acquire(10 * 60 * 60 * 1000L)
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
        const val ACTION_START = "com.hardalarm.app.SLEEP_SOUND_START"
        const val ACTION_STOP = "com.hardalarm.app.SLEEP_SOUND_STOP"
        const val ACTION_UPDATE_MIX = "com.hardalarm.app.SLEEP_SOUND_UPDATE"
        const val ACTION_EXTEND_TIMER = "com.hardalarm.app.SLEEP_SOUND_EXTEND"
        const val EXTRA_MINUTES = "extra_minutes"
        private const val CHANNEL_ID = "hard_alarm_sleep_sound_channel"
        private const val NOTIFICATION_ID = 202
        private const val FADE_IN_MS = 3_000L
        private const val FADE_OUT_MS = 20_000L

        @Volatile
        var isPlaying: Boolean = false

        @Volatile
        var timerEndMillis: Long = 0L

        @Volatile
        var customAudioError: Boolean = false
    }
}

private class SleepDspEngine(private val sr: Int) {
    private var rng = 0x5DEECE66DL
    private var sampleCounter = 0L

    private var p0L = 0f; private var p1L = 0f; private var p2L = 0f
    private var p0R = 0f; private var p1R = 0f; private var p2R = 0f
    private var brownL = 0f
    private var brownR = 0f

    private var dropAmp = 0f; private var dropFreq = 2200f; private var dropPhase = 0f; private var dropPan = 0.5f
    private var thunderEnv = 0f; private var thunderLp = 0f; private var thunderCooldown = sr * 10

    private var seaLpL = 0f; private var seaLpR = 0f
    private var brookLp = 0f

    private var streetBedL = 0f; private var streetBedR = 0f
    private var laneAActive = false; private var laneAPos = 0f; private var laneASpeed = 0.000010f
    private var laneAHeavy = false; private var laneALpL = 0f; private var laneALpR = 0f
    private var laneACooldown = sr * 2
    private var laneBActive = false; private var laneBPos = 0f; private var laneBSpeed = 0.000009f
    private var laneBHeavy = false; private var laneBLpL = 0f; private var laneBLpR = 0f
    private var laneBCooldown = sr * 6
    private var enginePhaseA = 0f
    private var enginePhaseB = 0f
    private var windLpL = 0f; private var windLpR = 0f

    private var fireLpL = 0f; private var fireLpR = 0f
    private var crackleEnv = 0f; private var cracklePan = 0.5f
    private var trainLp = 0f

    private fun nextWhite(): Float {
        var x = rng
        x = x xor (x shl 13)
        x = x xor (x ushr 7)
        x = x xor (x shl 17)
        rng = x
        return ((x ushr 40).toFloat() / 16777216f) * 2f - 1f
    }

    private fun nextUniform01(): Float = (nextWhite() + 1f) * 0.5f

    fun renderStereo(out: ShortArray, frames: Int, mix: SleepSoundMix, masterEnv: Float) {
        val rainGain = (mix.rainVolume / 100f) * 0.65f
        val seaGain = (mix.seaVolume / 100f) * 0.68f
        val streetGain = (mix.streetVolume / 100f) * 0.74f
        val cozyGain = (mix.cozyVolume / 100f) * 0.68f

        val rainVar = mix.rainVariant
        val seaVar = mix.seaVariant
        val streetVar = mix.streetVariant
        val cozyVar = mix.cozyVariant

        val invSr = 1.0 / sr.toDouble()

        for (i in 0 until frames) {
            val t = sampleCounter * invSr
            sampleCounter++

            val wL = nextWhite()
            val wR = nextWhite()

            p0L = 0.997f * p0L + wL * 0.029f
            p1L = 0.985f * p1L + wL * 0.032f
            p2L = 0.950f * p2L + wL * 0.048f
            val pinkL = p0L + p1L + p2L + wL * 0.018f

            p0R = 0.997f * p0R + wR * 0.029f
            p1R = 0.985f * p1R + wR * 0.032f
            p2R = 0.950f * p2R + wR * 0.048f
            val pinkR = p0R + p1R + p2R + wR * 0.018f

            brownL = (brownL + wL * 0.042f) * 0.988f
            brownR = (brownR + wR * 0.042f) * 0.988f

            var accL = 0f
            var accR = 0f

            if (rainGain > 0.001f) {
                val slowDrift = 0.88f + 0.12f * sin(2.0 * PI * 0.045 * t).toFloat()
                when (rainVar) {
                    SleepSoundVariant.RAIN_HEAVY -> {
                        accL += (pinkL * 1.85f + brownL * 0.45f) * slowDrift * rainGain
                        accR += (pinkR * 1.85f + brownR * 0.45f) * slowDrift * rainGain
                    }
                    SleepSoundVariant.RAIN_WINDOW -> {
                        if (dropAmp < 0.004f && nextUniform01() < 0.0006f) {
                            dropAmp = 0.14f + nextUniform01() * 0.22f
                            dropFreq = 1350f + nextUniform01() * 1900f
                            dropPhase = 0f
                            dropPan = 0.15f + nextUniform01() * 0.70f
                        }
                        var dropSig = 0f
                        if (dropAmp > 0.001f) {
                            dropPhase += (2.0 * PI * dropFreq * invSr).toFloat()
                            dropSig = sin(dropPhase.toDouble()).toFloat() * dropAmp
                            dropAmp *= 0.992f
                        }
                        val bedL = (pinkL * 1.35f + brownL * 0.55f) * slowDrift
                        val bedR = (pinkR * 1.35f + brownR * 0.55f) * slowDrift
                        accL += (bedL + dropSig * (1f - dropPan)) * rainGain
                        accR += (bedR + dropSig * dropPan) * rainGain
                    }
                    else -> {
                        thunderCooldown--
                        if (thunderCooldown <= 0) {
                            thunderEnv = 0.85f + nextUniform01() * 0.35f
                            thunderCooldown = (sr * (11f + nextUniform01() * 16f)).toInt()
                        }
                        var thunderSig = 0f
                        if (thunderEnv > 0.002f) {
                            val rawSub = (wL + wR) * 0.5f
                            thunderLp += 0.016f * (rawSub - thunderLp)
                            val rumbleMod = 0.65f + 0.35f * sin(2.0 * PI * 0.85 * t).toFloat()
                            thunderSig = thunderLp * thunderEnv * 5.2f * rumbleMod
                            thunderEnv *= 0.999935f
                        }
                        accL += (pinkL * 1.55f * slowDrift + thunderSig) * rainGain
                        accR += (pinkR * 1.55f * slowDrift + thunderSig * 0.96f) * rainGain
                    }
                }
            }

            if (seaGain > 0.001f) {
                when (seaVar) {
                    SleepSoundVariant.SEA_OCEAN -> {
                        val swell = (0.5 - 0.5 * cos(2.0 * PI * 0.105 * t)).toFloat()
                        val foam = swell * swell
                        val cutoff = 0.04f + 0.24f * foam
                        seaLpL += cutoff * ((pinkL * 1.7f + brownL * 0.7f) - seaLpL)
                        seaLpR += cutoff * ((pinkR * 1.7f + brownR * 0.7f) - seaLpR)
                        val env = 0.30f + 0.70f * foam
                        accL += (seaLpL * env + brownL * 0.35f) * seaGain
                        accR += (seaLpR * env + brownR * 0.35f) * seaGain
                    }
                    SleepSoundVariant.SEA_SHORE -> {
                        val waveL = (0.5 - 0.5 * cos(2.0 * PI * 0.175 * t)).toFloat()
                        val waveR = (0.5 - 0.5 * cos(2.0 * PI * 0.175 * t + 0.35)).toFloat()
                        accL += (pinkL * (0.45f + 0.85f * waveL * waveL) + brownL * 0.45f) * seaGain
                        accR += (pinkR * (0.45f + 0.85f * waveR * waveR) + brownR * 0.45f) * seaGain
                    }
                    else -> {
                        val mod1 = 0.5f + 0.5f * sin(2.0 * PI * 0.62 * t).toFloat()
                        val mod2 = 0.5f + 0.5f * sin(2.0 * PI * 1.37 * t + 1.1).toFloat()
                        val bCut = 0.12f + 0.16f * mod1
                        brookLp += bCut * (pinkL - brookLp)
                        accL += (brookLp * 1.5f + pinkL * 0.45f * mod2) * seaGain
                        accR += (brookLp * 1.35f + pinkR * 0.55f * (1f - mod2 * 0.5f)) * seaGain
                    }
                }
            }

            if (streetGain > 0.001f) {
                val cityBreath = 0.90f + 0.10f * sin(2.0 * PI * 0.03 * t).toFloat()
                streetBedL += 0.022f * ((brownL * 1.25f + pinkL * 0.42f) - streetBedL)
                streetBedR += 0.022f * ((brownR * 1.25f + pinkR * 0.42f) - streetBedR)

                when (streetVar) {
                    SleepSoundVariant.STREET_AVENUE, SleepSoundVariant.STREET_WET -> {
                        val isWet = streetVar == SleepSoundVariant.STREET_WET

                        if (!laneAActive) {
                            laneACooldown--
                            if (laneACooldown <= 0) {
                                laneAActive = true
                                laneAPos = 0f
                                laneAHeavy = nextUniform01() < 0.28f
                                laneASpeed = if (laneAHeavy) {
                                    0.0000060f + nextUniform01() * 0.0000035f
                                } else {
                                    0.0000095f + nextUniform01() * 0.0000065f
                                }
                                laneACooldown = (sr * ((if (isWet) 2.2f else 3.2f) + nextUniform01() * 5.8f)).toInt()
                            }
                        }

                        if (!laneBActive) {
                            laneBCooldown--
                            if (laneBCooldown <= 0) {
                                laneBActive = true
                                laneBPos = 0f
                                laneBHeavy = nextUniform01() < 0.25f
                                laneBSpeed = if (laneBHeavy) {
                                    0.0000058f + nextUniform01() * 0.0000035f
                                } else {
                                    0.0000090f + nextUniform01() * 0.0000070f
                                }
                                laneBCooldown = (sr * ((if (isWet) 2.8f else 4.0f) + nextUniform01() * 7.2f)).toInt()
                            }
                        }

                        var trafficL = 0f
                        var trafficR = 0f

                        if (laneAActive) {
                            laneAPos += laneASpeed
                            if (laneAPos >= 1f) {
                                laneAActive = false
                            } else {
                                val env = sin(PI * laneAPos.toDouble()).toFloat()
                                val env2 = env * env
                                val dopplerFreq = (if (laneAHeavy) 58f else 84f) * (1.12f - 0.24f * laneAPos)
                                enginePhaseA += (2.0 * PI * dopplerFreq * invSr).toFloat()
                                val eng = sin(enginePhaseA.toDouble()).toFloat() * (if (laneAHeavy) 0.14f else 0.07f)
                                val cutoff = (if (isWet) 0.08f else 0.035f) + (if (isWet) 0.30f else 0.15f) * env2
                                val tireSrcL = if (isWet) pinkL * 1.75f + wL * 0.16f + eng else pinkL * 1.15f + brownL * 0.72f + eng
                                val tireSrcR = if (isWet) pinkR * 1.75f + wR * 0.16f + eng else pinkR * 1.15f + brownR * 0.72f + eng
                                laneALpL += cutoff * (tireSrcL - laneALpL)
                                laneALpR += cutoff * (tireSrcR - laneALpR)
                                val pan = laneAPos
                                trafficL += laneALpL * (1f - pan * 0.78f) * env2 * 1.35f
                                trafficR += laneALpR * (0.22f + pan * 0.78f) * env2 * 1.35f
                            }
                        }

                        if (laneBActive) {
                            laneBPos += laneBSpeed
                            if (laneBPos >= 1f) {
                                laneBActive = false
                            } else {
                                val env = sin(PI * laneBPos.toDouble()).toFloat()
                                val env2 = env * env
                                val dopplerFreq = (if (laneBHeavy) 54f else 78f) * (1.10f - 0.22f * laneBPos)
                                enginePhaseB += (2.0 * PI * dopplerFreq * invSr).toFloat()
                                val eng = sin(enginePhaseB.toDouble()).toFloat() * (if (laneBHeavy) 0.13f else 0.06f)
                                val cutoff = (if (isWet) 0.07f else 0.030f) + (if (isWet) 0.26f else 0.13f) * env2
                                val tireSrcL = if (isWet) pinkL * 1.55f + wL * 0.13f + eng else pinkL * 1.05f + brownL * 0.68f + eng
                                val tireSrcR = if (isWet) pinkR * 1.55f + wR * 0.13f + eng else pinkR * 1.05f + brownR * 0.68f + eng
                                laneBLpL += cutoff * (tireSrcL - laneBLpL)
                                laneBLpR += cutoff * (tireSrcR - laneBLpR)
                                val pan = 1f - laneBPos
                                trafficL += laneBLpL * (1f - pan * 0.78f) * env2 * 1.20f
                                trafficR += laneBLpR * (0.22f + pan * 0.78f) * env2 * 1.20f
                            }
                        }

                        val wetSheenL = if (isWet) pinkL * 0.36f else 0f
                        val wetSheenR = if (isWet) pinkR * 0.36f else 0f
                        accL += (streetBedL * 1.40f * cityBreath + trafficL + wetSheenL) * streetGain
                        accR += (streetBedR * 1.40f * cityBreath + trafficR + wetSheenR) * streetGain
                    }
                    else -> {
                        val breezeL = 0.42f + 0.58f * (0.5f + 0.5f * sin(2.0 * PI * 0.075 * t).toFloat())
                        val breezeR = 0.42f + 0.58f * (0.5f + 0.5f * sin(2.0 * PI * 0.075 * t + 0.9).toFloat())
                        windLpL += (0.03f + 0.09f * breezeL) * (pinkL - windLpL)
                        windLpR += (0.03f + 0.09f * breezeR) * (pinkR - windLpR)
                        accL += (streetBedL * 1.35f * cityBreath + windLpL * breezeL * 0.92f) * streetGain
                        accR += (streetBedR * 1.35f * cityBreath + windLpR * breezeR * 0.92f) * streetGain
                    }
                }
            }

            if (cozyGain > 0.001f) {
                when (cozyVar) {
                    SleepSoundVariant.COZY_FIRE -> {
                        fireLpL += 0.03f * (brownL * 1.4f - fireLpL)
                        fireLpR += 0.03f * (brownR * 1.4f - fireLpR)
                        if (crackleEnv < 0.01f && nextUniform01() < 0.0009f) {
                            crackleEnv = 0.25f + nextUniform01() * 0.55f
                            cracklePan = 0.15f + nextUniform01() * 0.70f
                        }
                        var pop = 0f
                        if (crackleEnv > 0.005f) {
                            pop = wL * crackleEnv
                            crackleEnv *= 0.945f
                        }
                        accL += (fireLpL * 1.3f + pop * (1f - cracklePan)) * cozyGain
                        accR += (fireLpR * 1.3f + pop * cracklePan) * cozyGain
                    }
                    SleepSoundVariant.COZY_TRAIN -> {
                        val cycle = (t % 1.48).toFloat()
                        val clack = when {
                            cycle < 0.045f -> sin(PI * (cycle / 0.045f)).toFloat()
                            cycle in 0.16f..0.205f -> sin(PI * ((cycle - 0.16f) / 0.045f)).toFloat() * 0.82f
                            cycle in 0.62f..0.665f -> sin(PI * ((cycle - 0.62f) / 0.045f)).toFloat() * 0.90f
                            cycle in 0.78f..0.825f -> sin(PI * ((cycle - 0.78f) / 0.045f)).toFloat() * 0.72f
                            else -> 0f
                        }
                        trainLp += 0.05f * (brownL * 1.55f - trainLp)
                        val thump = clack * (0.45f * pinkL + 0.55f * brownL) * 2.2f
                        accL += (trainLp + thump) * cozyGain
                        accR += (trainLp * 0.96f + brownR * 0.18f + thump * 0.92f) * cozyGain
                    }
                    else -> {
                        accL += brownL * 1.55f * cozyGain
                        accR += brownR * 1.55f * cozyGain
                    }
                }
            }

            val finalL = tanh((accL * masterEnv).toDouble()).toFloat()
            val finalR = tanh((accR * masterEnv).toDouble()).toFloat()

            out[i * 2] = (finalL * 30500f).toInt().coerceIn(-32767, 32767).toShort()
            out[i * 2 + 1] = (finalR * 30500f).toInt().coerceIn(-32767, 32767).toShort()
        }
    }
}
