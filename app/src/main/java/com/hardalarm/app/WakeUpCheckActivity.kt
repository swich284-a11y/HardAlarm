package com.hardalarm.app

import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.CountDownTimer
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.Gravity
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class WakeUpCheckActivity : AppCompatActivity() {

    private var timer: CountDownTimer? = null
    private var alarmId: Int = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val appTheme = ThemeManager.current(this)
        applyThemeSystemBars(appTheme)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
            val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            km.requestDismissKeyguard(this, null)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        alarmId = intent.getIntExtra(AlarmScheduler.EXTRA_ALARM_ID, -1)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                Toast.makeText(this@WakeUpCheckActivity, "Нажми кнопку, чтобы подтвердить пробуждение!", Toast.LENGTH_SHORT).show()
            }
        })

        val frame = FrameLayout(this)
        frame.addView(
            GlowBackground(this, appTheme),
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        root.applySystemBarInsets(dp(22), dp(24), dp(22), dp(24))

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = roundedDrawable(appTheme.surface, 28, appTheme.stroke, 1)
            setPadding(dp(24), dp(30), dp(24), dp(26))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        card.addView(TextView(this).apply {
            text = "☀️"
            textSize = 44f
            gravity = Gravity.CENTER
        })

        card.addView(TextView(this).apply {
            text = "Проверка пробуждения"
            setTextColor(appTheme.text)
            textSize = 24f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, 0)
        })

        card.addView(TextView(this).apply {
            text = "Подтверди, что не спишь — иначе через минуту будильник заорёт заново!"
            setTextColor(appTheme.muted)
            textSize = 14.5f
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(22))
        })

        val countdownView = TextView(this).apply {
            text = "60"
            setTextColor(appTheme.accent)
            textSize = 68f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(24))
        }
        card.addView(countdownView)

        card.addView(TextView(this).apply {
            text = "Я ТОЧНО НЕ СПЛЮ!"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            textSize = 16.5f
            setTypeface(null, Typeface.BOLD)
            background = roundedBg(appTheme.success, 18)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(58)
            )
            setOnClickListener {
                timer?.cancel()
                cancelCheckNotification()
                finishAndRemoveTask()
            }
        })

        root.addView(card)
        frame.addView(
            root,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        setContentView(frame)

        buzzOnce(700L)

        timer = object : CountDownTimer(60_000L, 1000L) {
            override fun onTick(millisUntilFinished: Long) {
                val secLeft = ((millisUntilFinished / 1000L) + 1).toInt()
                countdownView.text = "$secLeft"
                if (secLeft < 55 && secLeft % 10 == 0) {
                    buzzOnce(400L)
                }
            }

            override fun onFinish() {
                cancelCheckNotification()
                if (alarmId != -1) {
                    val serviceIntent = Intent(this@WakeUpCheckActivity, AlarmRingService::class.java).apply {
                        action = AlarmRingService.ACTION_START
                        putExtra(AlarmScheduler.EXTRA_ALARM_ID, alarmId)
                        putExtra(AlarmScheduler.EXTRA_IS_TEST, false)
                    }
                    ContextCompat.startForegroundService(this@WakeUpCheckActivity, serviceIntent)
                }
                finishAndRemoveTask()
            }
        }.start()
    }

    private fun cancelCheckNotification() {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(WakeUpCheckReceiver.NOTIFICATION_ID)
        } catch (_: Exception) {
        }
    }

    private fun buzzOnce(durationMs: Long) {
        try {
            val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
            vib.vibrate(VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (_: Exception) {
        }
    }

    override fun onDestroy() {
        timer?.cancel()
        super.onDestroy()
    }
}
