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

    private val handler = Handler(Looper.getMainLooper())
    private var currentAlarm: AlarmItem? = null
    private var currentIsTest: Boolean = false
    private var isActive = false

    private val watchdogRunnable = object : Runnable {
        override fun run() {
            if (!isActive) return
            val alarm = currentAlarm ?: return

            if (alarm.forceMaxVolume) {
                enforceVolume(alarm.volumePercent)
            }

            if (toneGenerator != null && mediaPlayer == null) {
                try {
                    toneGenerator?.startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, 900)
                } catch (_: Exception) {
                }
            }

            // Anti-cheat: if user minimized or left RingActivity, bring it right back
            if (alarm.antiCheat && !RingActivity.isRingScreenVisible && !RingActivity.isRequestingPermission) {
                launchRingActivity(alarm.id, currentIsTest)
            }

            handler.postDelayed(this, 800L)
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
                    stopSelf()
                    return START_NOT_STICKY
                }
                startRinging(alarm, isTest)
            }
        }
        return START_STICKY
    }

    private fun startRinging(alarm: AlarmItem, isTest: Boolean) {
        currentAlarm = alarm
        currentIsTest = isTest
        isActive = true
        isServiceRunning = true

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
        if (alarm.forceMaxVolume) {
            enforceVolume(alarm.volumePercent)
        }
        startAudio(alarm)
        if (alarm.vibrate) {
            startVibration()
        }

        handler.removeCallbacks(watchdogRunnable)
        handler.postDelayed(watchdogRunnable, 700L)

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
            if (alarm != null && alarm.wakeUpCheck && !wasTest) {
                AlarmScheduler.scheduleWakeUpCheck(this, alarm.id, delayMinutes = 5)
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

        try {
            vibrator?.cancel()
        } catch (_: Exception) {
        }
        vibrator = null

        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (_: Exception) {
        }
        wakeLock = null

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
        isServiceRunning = false
        super.onDestroy()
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

    private fun startAudio(alarm: AlarmItem) {
        try {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        } catch (_: Exception) {
        }
        mediaPlayer = null

        val urisToTry = listOfNotNull(
            alarm.ringtoneUri.takeIf { it.isNotBlank() }?.let { Uri.parse(it) },
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        )

        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        for (uri in urisToTry) {
            try {
                val mp = MediaPlayer()
                mp.setAudioAttributes(attrs)
                mp.setDataSource(this, uri)
                mp.isLooping = true
                mp.prepare()
                mp.start()
                mediaPlayer = mp
                return
            } catch (_: Exception) {
            }
        }

        // Fallback synthesized loud tone if device has no ringtones
        try {
            toneGenerator = ToneGenerator(AudioManager.STREAM_ALARM, 100)
            toneGenerator?.startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, 900)
        } catch (_: Exception) {
        }
    }

    private fun startVibration() {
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

    private fun acquireWakeLock() {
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

    companion object {
        const val ACTION_START = "com.hardalarm.app.ACTION_START"
        const val ACTION_STOP = "com.hardalarm.app.ACTION_STOP"
        private const val CHANNEL_ID = "hard_alarm_ring_channel"
        private const val NOTIFICATION_ID = 101

        @Volatile
        var isServiceRunning: Boolean = false
    }
}
