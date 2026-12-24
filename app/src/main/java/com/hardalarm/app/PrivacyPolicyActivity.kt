package com.hardalarm.app

import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class PrivacyPolicyActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val appTheme = ThemeManager.current(this)
        applyThemeSystemBars(appTheme)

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
            gravity = Gravity.CENTER_VERTICAL
        }
        root.applySystemBarInsets(dp(22), dp(24), dp(22), dp(24))

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedDrawable(appTheme.surface, 26, appTheme.stroke, 1)
            setPadding(dp(22), dp(24), dp(22), dp(22))
        }
        card.addView(labelCaps("HEALTH CONNECT · ПРИВАТНОСТЬ", appTheme.accent, 10.5f))
        card.addView(TextView(this).apply {
            text = "Как HardAlarm использует пульс"
            setTextColor(appTheme.text)
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(4), 0, dp(10))
        })
        card.addView(TextView(this).apply {
            text = "HardAlarm читает данные пульса из Health Connect (например, синхронизированные со смарт-часов через Samsung Health) исключительно для отображения ночного графика пульса и утреннего отчёта сна.\n\nВсе данные хранятся локально на вашем устройстве и никогда не передаются на сторонние серверы."
            setTextColor(appTheme.muted)
            textSize = 14f
            setPadding(0, 0, 0, dp(18))
        })
        card.addView(TextView(this).apply {
            text = "Понятно"
            gravity = Gravity.CENTER
            setTextColor(appTheme.onAccent)
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            background = gradientDrawable(intArrayOf(appTheme.accent, appTheme.accentDeep), 16)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(48)
            )
            setOnClickListener { finish() }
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
    }
}
