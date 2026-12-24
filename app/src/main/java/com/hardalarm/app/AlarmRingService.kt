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
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat

class AlarmRingService : Service() {

    private var mediaPlayer: MediaPlayer? = null
    private var toneGenerator: ToneGenerator? = null
    private var vibrator: Vibrator? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var audioFocusRequest: AudioFocusRequest? = null

    private val handler = Handler(Looper.getMainLooper())
    private var currentAlarm: AlarmItem? = null
    private var currentIsTest: Boolean = false
    private var isActive = false
    private var ringStartMillis: Long = 0L

    private val watchdogRunnable = object : Runnable {
        override fun run() {
            if (!isActive) return
            val alarm = currentAlarm ?: return

            if (alarm.forceMaxVolume) {
                enforceVolume(alarm.volumePercent)
            }

            if (alarm.forcePhoneSpeaker) {
                enforcePhoneSpeakerRouting(mediaPlayer)
            }

            if (alarm.gradualVolume && mediaPlayer != null) {
                val elapsed = (System.currentTimeMillis() - ringStartMillis).coerceAtLeast(0L)
                val t = (elapsed.toFloat() / GRADUAL_DURATION_MS.toFloat()).coerceIn(0f, 1f)
                val level = 0.14f + 0.86f * t * t
                try {
                    mediaPlayer?.setVolume(level, level)
                } catch (_: Exception) {
                }
            }

            if (toneGenerator != null && mediaPlayer == null) {
                try {
                    toneGenerator?.startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, 900)
                } catch (_: Exception) {
                }
            }

            if (alarm.antiCheat && !RingActivity.isRingScreenVisible && !RingActivity.isRequestingPermission) {
                launchRingActivity(alarm.id, currentIsTest)
            }

            handler.postDelayed(this, 600L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopRinging(completed = true)
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val alarmId = intent.getIntExtra(AlarmScheduler.EXTRA_ALARM_ID, -1)
                val isTest = intent.getBooleanExtra(AlarmScheduler.EXTRA_IS_TEST, false)
                val alarm = AlarmRepository.getById(this, alarmId)
                if (alarm == null) {
                    startMinimalForegroundAndStop()
                    return START_NOT_STICKY
                }
                startRinging(alarm, isTest)
            }
        }
        return START_STICKY
    }

    private fun startMinimalForegroundAndStop() {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Активный будильник", NotificationManager.IMPORTANCE_HIGH)
            )
            val notif = NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("HardAlarm")
                .build()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(NOTIFICATION_ID, notif)
            }
        } catch (_: Exception) {
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startRinging(alarm: AlarmItem, isTest: Boolean) {
        if (SleepSoundService.isPlaying) {
            try {
                startService(Intent(this, SleepSoundService::class.java).apply {
                    action = SleepSoundService.ACTION_STOP
                })
            } catch (_: Exception) {
            }
        }

        currentAlarm = alarm
        currentIsTest = isTest
        isActive = true
        isServiceRunning = true
        ringStartMillis = System.currentTimeMillis()

        if (!isTest) {
            AlarmRepository.setActiveRinging(this, alarm.id, false)
        }

        val notif = buildNotification(alarm, isTest)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(NOTIFICATION_ID, notif)
        }

        acquireWakeLock()
        requestAlarmAudioFocus()
        enforceVolume(alarm.volumePercent)
        startAudio(alarm)
        if (alarm.vibrate) {
            startVibration()
        } else {
            stopVibration()
        }

        handler.removeCallbacks(watchdogRunnable)
        handler.postDelayed(watchdogRunnable, 600L)

        launchRingActivity(alarm.id, isTest)
    }

    private fun stopRinging(completed: Boolean) {
        isActive = false
        isServiceRunning = false
        handler.removeCallbacks(watchdogRunnable)

        val alarm = currentAlarm
        val wasTest = currentIsTest

        if (completed) {
            AlarmRepository.clearActiveRinging(this)
            if (alarm != null && !wasTest) {
                if (alarm.wakeUpCheck) {
                    AlarmScheduler.scheduleWakeUpCheck(this, alarm.id, delayMinutes = 5)
                } else if (alarm.autoDeleteAfterRing && alarm.repeatDays.isEmpty()) {
                    AlarmRepository.delete(this, alarm.id)
                }
            }
        }

        try {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        } catch (_: Exception) {
        }
        mediaPlayer = null

        try {
            toneGenerator?.stopTone()
            toneGenerator?.release()
        } catch (_: Exception) {
        }
        toneGenerator = null

        abandonAlarmAudioFocus()
        stopVibration()
        releaseWakeLock()

        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        val alarm = currentAlarm
        if (isActive && alarm != null && alarm.antiCheat && !currentIsTest) {
            AlarmScheduler.scheduleResurrect(this, alarm.id)
        }
    }

    override fun onDestroy() {
        val alarm = currentAlarm
        if (isActive && alarm != null && alarm.antiCheat && !currentIsTest) {
            AlarmScheduler.scheduleResurrect(this, alarm.id)
        }
        handler.removeCallbacks(watchdogRunnable)
        abandonAlarmAudioFocus()
        releaseWakeLock()
        isServiceRunning = false
        super.onDestroy()
    }

    private fun requestAlarmAudioFocus() {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(attrs)
                .setAcceptsDelayedFocusGain(false)
                .build()
            audioFocusRequest = req
            am.requestAudioFocus(req)
        } catch (_: Exception) {
        }
    }

    private fun abandonAlarmAudioFocus() {
        try {
            val req = audioFocusRequest ?: return
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.abandonAudioFocusRequest(req)
        } catch (_: Exception) {
        }
        audioFocusRequest = null
    }

    private fun launchRingActivity(alarmId: Int, isTest: Boolean) {
        val intent = Intent(this, RingActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(AlarmScheduler.EXTRA_ALARM_ID, alarmId)
            putExtra(AlarmScheduler.EXTRA_IS_TEST, isTest)
        }
        try {
            startActivity(intent)
        } catch (_: Exception) {
        }
    }

    private fun buildNotification(alarm: AlarmItem, isTest: Boolean): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Активный будильник",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Звонок будильника и экран задания"
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(channel)

        val fullScreenIntent = Intent(this, RingActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(AlarmScheduler.EXTRA_ALARM_ID, alarm.id)
            putExtra(AlarmScheduler.EXTRA_IS_TEST, isTest)
        }
        val pi = PendingIntent.getActivity(
            this,
            alarm.id + 20_000,
            fullScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = if (alarm.label.isNotBlank()) {
            "${alarm.timeFormatted()} — ${alarm.label}"
        } else {
            "Будильник ${alarm.timeFormatted()}"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(title)
            .setContentText("Реши задание, чтобы выключить: ${alarm.missionType.title}")
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setFullScreenIntent(pi, true)
            .setContentIntent(pi)
            .build()
    }

    private fun enforceVolume(volumePercent: Int) {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_ALARM)
            val target = ((maxVol * volumePercent) / 100f).toInt().coerceIn(1, maxVol)
            val current = am.getStreamVolume(AudioManager.STREAM_ALARM)
            if (current != target) {
                am.setStreamVolume(AudioManager.STREAM_ALARM, target, 0)
            }
        } catch (_: Exception) {
        }
    }

    private fun enforcePhoneSpeakerRouting(mp: MediaPlayer?) {
        if (mp == null) return
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                val speaker = outputs.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                }
                if (speaker != null && mp.preferredDevice?.id != speaker.id) {
                    mp.setPreferredDevice(speaker)
                }
            }
            @Suppress("DEPRECATION")
            if (am.isBluetoothScoOn) {
                am.isBluetoothScoOn = false
            }
        } catch (_: Exception) {
        }
    }

    private fun resolveAlarmUris(alarm: AlarmItem): List<Uri> {
        val list = mutableListOf<Uri>()
        val rawUri = alarm.ringtoneUri.trim()
        if (rawUri.isNotEmpty()) {
            val builtIn = BuiltInRingtone.fromUriString(rawUri)
            if (builtIn != null) {
                list.add(builtIn.toAndroidResourceUri(this))
            } else {
                runCatching { Uri.parse(rawUri) }.getOrNull()?.let { list.add(it) }
            }
        }
        list.add(BuiltInRingtone.WARM_MARIMBA.toAndroidResourceUri(this))
        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)?.let { list.add(it) }
        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)?.let { list.add(it) }
        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)?.let { list.add(it) }
        return list
    }

    private fun startAudio(alarm: AlarmItem) {
        try {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        } catch (_: Exception) {
        }
        mediaPlayer = null

        try {
            toneGenerator?.stopTone()
            toneGenerator?.release()
        } catch (_: Exception) {
        }
        toneGenerator = null

        val urisToTry = resolveAlarmUris(alarm)

        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        val initialGain = if (alarm.gradualVolume) 0.14f else 1.0f

        for (uri in urisToTry) {
            try {
                val mp = MediaPlayer()
                mp.setAudioAttributes(attrs)
                mp.setDataSource(this, uri)
                mp.isLooping = true
                if (alarm.forcePhoneSpeaker) {
                    enforcePhoneSpeakerRouting(mp)
                }
                mp.prepare()
                if (alarm.forcePhoneSpeaker) {
                    enforcePhoneSpeakerRouting(mp)
                }
                mp.setVolume(initialGain, initialGain)
                mp.start()
                mediaPlayer = mp
                return
            } catch (_: Exception) {
            }
        }

        try {
            toneGenerator = ToneGenerator(AudioManager.STREAM_ALARM, 100)
            toneGenerator?.startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, 900)
        } catch (_: Exception) {
        }
    }

    private fun startVibration() {
        stopVibration()
        try {
            vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
            val pattern = longArrayOf(0, 600, 300, 600, 300)
            vibrator?.vibrate(VibrationEffect.createWaveform(pattern, 0))
        } catch (_: Exception) {
        }
    }

    private fun stopVibration() {
        try {
            vibrator?.cancel()
        } catch (_: Exception) {
        }
        vibrator = null
    }

    private fun acquireWakeLock() {
        releaseWakeLock()
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "HardAlarm::RingWakeLock"
            ).apply {
                acquire(30 * 60 * 1000L)
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (_: Exception) {
        }
        wakeLock = null
    }

    companion object {
        const val ACTION_START = "com.hardalarm.app.ACTION_START"
        const val ACTION_STOP = "com.hardalarm.app.ACTION_STOP"
        private const val CHANNEL_ID = "hard_alarm_ring_channel"
        private const val NOTIFICATION_ID = 101
        private const val GRADUAL_DURATION_MS = 30_000L

        @Volatile
        var isServiceRunning: Boolean = false
    }
}
