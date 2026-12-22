package com.hardalarm.app

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.CountDownTimer
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class WakeUpCheckActivity : AppCompatActivity() {

    private var timer: CountDownTimer? = null
    private var alarmId: Int = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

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

        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Palette.bg)
            setPadding(dp(24), dp(32), dp(24), dp(32))
        }

        val title = TextView(this).apply {
            text = "Проверка пробуждения"
            setTextColor(Color.WHITE)
            textSize = 26f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        root.addView(title)

        val sub = TextView(this).apply {
            text = "Нажми кнопку ниже, иначе через минуту будильник заорёт заново!"
            setTextColor(Palette.muted)
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, dp(24))
        }
        root.addView(sub)

        val countdownView = TextView(this).apply {
            text = "60"
            setTextColor(Palette.accent)
            textSize = 68f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(28))
        }
        root.addView(countdownView)

        val okBtn = Button(this).apply {
            text = "Я ТОЧНО НЕ СПЛЮ!"
            setTextColor(Color.WHITE)
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18).toFloat()
                setColor(Palette.success)
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(64)
            )
            setOnClickListener {
                timer?.cancel()
                finishAndRemoveTask()
            }
        }
        root.addView(okBtn)
        setContentView(root)

        buzzOnce()

        timer = object : CountDownTimer(60_000L, 1000L) {
            override fun onTick(millisUntilFinished: Long) {
                countdownView.text = "${(millisUntilFinished / 1000L) + 1}"
            }

            override fun onFinish() {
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

    private fun buzzOnce() {
        try {
            val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
            vib.vibrate(VibrationEffect.createOneShot(700L, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (_: Exception) {
        }
    }

    override fun onDestroy() {
        timer?.cancel()
        super.onDestroy()
    }
}
