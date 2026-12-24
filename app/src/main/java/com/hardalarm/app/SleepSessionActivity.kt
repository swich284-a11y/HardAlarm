package com.hardalarm.app

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SleepSessionActivity : AppCompatActivity() {

    private val bgNight = Color.parseColor("#110D0A")
    private val cardNight = Color.parseColor("#1B1511")
    private val strokeNight = Color.parseColor("#2E241D")
    private val textWarm = Color.parseColor("#F3E8DC")
    private val mutedWarm = Color.parseColor("#9B897A")
    private val amberAccent = Color.parseColor("#D49B6A")
    private val amberSoft = Color.parseColor("#2D2118")

    private lateinit var clockBlock: LinearLayout
    private lateinit var clockView: TextView
    private lateinit var dateView: TextView
    private lateinit var elapsedView: TextView
    private lateinit var nextAlarmBadge: TextView
    private lateinit var soundStatusView: TextView
    private lateinit var soundToggleBtn: TextView
    private lateinit var extendTimerBtn: TextView
    private lateinit var monitorStatusView: TextView
    private lateinit var levelFillView: View
    private lateinit var dimBtn: TextView
    private lateinit var wakeProgressFill: View
    private lateinit var wakeLabelView: TextView

    private var isDimmed = false
    private var isHoldingWake = false
    private var holdStartMs = 0L
    private var openedAtMs = 0L
    private var shiftStep = 0
    private var lastShiftMs = 0L

    private val handler = Handler(Looper.getMainLooper())

    private val uiTicker = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            if (!SleepTrackerService.isTracking &&
                !SleepTrackerService.isStarting &&
                now - openedAtMs > 2800L
            ) {
                finish()
                return
            }
            refreshLiveInfo()
            if (isDimmed && now - lastShiftMs > 45_000L) {
                lastShiftMs = now
                applyOledPixelShift()
            }
            handler.postDelayed(this, 600L)
        }
    }

    private val holdChecker = object : Runnable {
        override fun run() {
            if (!isHoldingWake) return
            val elapsed = System.currentTimeMillis() - holdStartMs
            val frac = (elapsed.toFloat() / HOLD_WAKE_MS.toFloat()).coerceIn(0f, 1f)
            setFillWeight(wakeProgressFill, frac)
            if (frac >= 1f) {
                isHoldingWake = false
                wakeLabelView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                finishSleepAndOpenReport()
            } else {
                handler.postDelayed(this, 30L)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        openedAtMs = System.currentTimeMillis()
        lastShiftMs = openedAtMs
        applyDarkNightSystemBars(bgNight)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        if (!SleepTrackerService.isTracking && !SleepTrackerService.isStarting) {
            SleepTrackerService.isStarting = true
            ContextCompat.startForegroundService(
                this,
                Intent(this, SleepTrackerService::class.java).apply {
                    action = SleepTrackerService.ACTION_START
                }
            )
            val mix = SleepRepository.loadMix(this)
            if (mix.hasAnySound() && !SleepSoundService.isPlaying) {
                ContextCompat.startForegroundService(
                    this,
                    Intent(this, SleepSoundService::class.java).apply {
                        action = SleepSoundService.ACTION_START
                    }
                )
            }
        }

        setContentView(buildUi())
        refreshLiveInfo()
    }

    override fun onResume() {
        super.onResume()
        handler.removeCallbacks(uiTicker)
        handler.post(uiTicker)
    }

    override fun onPause() {
        handler.removeCallbacks(uiTicker)
        handler.removeCallbacks(holdChecker)
        isHoldingWake = false
        super.onPause()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(bgNight)
        }
        root.applySystemBarInsets(dp(22), dp(18), dp(22), dp(26))

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        topRow.addView(TextView(this).apply {
            text = "←"
            setTextColor(textWarm)
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = roundedDrawable(cardNight, 13, strokeNight, 1)
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(10) }
            setOnClickListener { finish() }
        })
        topRow.addView(TextView(this).apply {
            text = "🌙  СОН"
            setTextColor(amberAccent)
            textSize = 11.5f
            letterSpacing = 0.14f
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        topRow.addView(TextView(this).apply {
            text = "🌬️ 4-7-8"
            setTextColor(amberAccent)
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            background = roundedBg(amberSoft, 13)
            setPadding(dp(11), dp(8), dp(11), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(7) }
            setOnClickListener {
                showBreathing478Dialog(ThemeManager.current(this@SleepSessionActivity), darkNightStyle = true)
            }
        })
        dimBtn = TextView(this).apply {
            text = "☀ Тише"
            setTextColor(textWarm)
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            background = roundedDrawable(cardNight, 13, strokeNight, 1)
            setPadding(dp(11), dp(8), dp(11), dp(8))
            setOnClickListener { toggleDim() }
        }
        topRow.addView(dimBtn)
        root.addView(topRow)

        root.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(1, 0, 1f)
        })

        clockBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        clockView = TextView(this).apply {
            text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
            setTextColor(textWarm)
            textSize = 76f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            includeFontPadding = false
        }
        clockBlock.addView(clockView)

        dateView = TextView(this).apply {
            text = SimpleDateFormat("EEEE, d MMMM", Locale("ru")).format(Date())
                .replaceFirstChar { it.uppercase() }
            setTextColor(mutedWarm)
            textSize = 14.5f
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(4))
        }
        clockBlock.addView(dateView)

        elapsedView = TextView(this).apply {
            text = "Сессия сна запущена"
            setTextColor(mutedWarm)
            textSize = 12.5f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(14))
        }
        clockBlock.addView(elapsedView)

        nextAlarmBadge = TextView(this).apply {
            setTextColor(amberAccent)
            textSize = 13.5f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = roundedBg(amberSoft, 16)
            setPadding(dp(16), dp(9), dp(16), dp(9))
        }
        clockBlock.addView(nextAlarmBadge)
        root.addView(clockBlock)

        root.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(1, 0, 1f)
        })

        val infoCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedDrawable(cardNight, 24, strokeNight, 1)
            setPadding(dp(18), dp(16), dp(18), dp(16))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(16) }
        }

        val soundRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        soundStatusView = TextView(this).apply {
            setTextColor(textWarm)
            textSize = 13.5f
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        soundRow.addView(soundStatusView)

        extendTimerBtn = TextView(this).apply {
            text = "+15м"
            setTextColor(amberAccent)
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            background = roundedBg(amberSoft, 11)
            setPadding(dp(10), dp(7), dp(10), dp(7))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(6) }
            setOnClickListener {
                startService(Intent(this@SleepSessionActivity, SleepSoundService::class.java).apply {
                    action = SleepSoundService.ACTION_EXTEND_TIMER
                    putExtra(SleepSoundService.EXTRA_MINUTES, 15)
                })
                refreshLiveInfo()
            }
        }
        soundRow.addView(extendTimerBtn)

        soundToggleBtn = TextView(this).apply {
            text = "Стоп"
            setTextColor(textWarm)
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            background = roundedDrawable(bgNight, 11, strokeNight, 1)
            setPadding(dp(11), dp(7), dp(11), dp(7))
            setOnClickListener {
                if (SleepSoundService.isPlaying) {
                    startService(Intent(this@SleepSessionActivity, SleepSoundService::class.java).apply {
                        action = SleepSoundService.ACTION_STOP
                    })
                } else {
                    val mix = SleepRepository.loadMix(this@SleepSessionActivity)
                    if (mix.hasAnySound()) {
                        ContextCompat.startForegroundService(
                            this@SleepSessionActivity,
                            Intent(this@SleepSessionActivity, SleepSoundService::class.java).apply {
                                action = SleepSoundService.ACTION_START
                            }
                        )
                    }
                }
                handler.postDelayed({ refreshLiveInfo() }, 220L)
            }
        }
        soundRow.addView(soundToggleBtn)
        infoCard.addView(soundRow)

        infoCard.addView(View(this).apply {
            setBackgroundColor(strokeNight)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(1).coerceAtLeast(1)
            ).apply { topMargin = dp(12); bottomMargin = dp(12) }
        })

        monitorStatusView = TextView(this).apply {
            setTextColor(mutedWarm)
            textSize = 12.5f
        }
        infoCard.addView(monitorStatusView)

        val levelTrack = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = roundedBg(bgNight, 5)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(6)
            ).apply { topMargin = dp(8) }
        }
        levelFillView = View(this).apply {
            background = roundedBg(amberAccent, 5)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.04f)
        }
        val levelSpacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.96f)
        }
        levelTrack.addView(levelFillView)
        levelTrack.addView(levelSpacer)
        infoCard.addView(levelTrack)
        root.addView(infoCard)

        val wakeBox = FrameLayout(this).apply {
            background = roundedDrawable(cardNight, 20, strokeNight, 1)
            clipRoundedCorners(20)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(60)
            )
        }
        val wakeFillRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        wakeProgressFill = View(this).apply {
            setBackgroundColor(amberAccent)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0f)
        }
        val wakeFillSpacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
        }
        wakeFillRow.addView(wakeProgressFill)
        wakeFillRow.addView(wakeFillSpacer)
        wakeBox.addView(wakeFillRow)

        wakeLabelView = TextView(this).apply {
            text = "Удерживайте, чтобы проснуться"
            setTextColor(textWarm)
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        wakeBox.addView(wakeLabelView)

        wakeBox.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    isHoldingWake = true
                    holdStartMs = System.currentTimeMillis()
                    wakeLabelView.text = "Просыпаемся..."
                    handler.removeCallbacks(holdChecker)
                    handler.post(holdChecker)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (isHoldingWake) {
                        isHoldingWake = false
                        handler.removeCallbacks(holdChecker)
                        setFillWeight(wakeProgressFill, 0f)
                        wakeLabelView.text = "Удерживайте, чтобы проснуться"
                    }
                    true
                }
                else -> false
            }
        }
        root.addView(wakeBox)

        return root
    }

    private fun applyOledPixelShift() {
        val offsets = listOf(0 to 0, 5 to 4, -5 to 6, 4 to -5, -4 to -4)
        shiftStep = (shiftStep + 1) % offsets.size
        val (dx, dy) = offsets[shiftStep]
        clockBlock.animate()
            .translationX(dp(dx).toFloat())
            .translationY(dp(dy).toFloat())
            .setDuration(800L)
            .start()
    }

    private fun setFillWeight(fillView: View, frac: Float) {
        val clamped = frac.coerceIn(0f, 1f)
        val lp = fillView.layoutParams as LinearLayout.LayoutParams
        lp.weight = clamped
        fillView.layoutParams = lp
        val parent = fillView.parent as? LinearLayout
        val spacer = parent?.getChildAt(1)
        if (spacer != null) {
            val slp = spacer.layoutParams as LinearLayout.LayoutParams
            slp.weight = (1f - clamped).coerceAtLeast(0.0001f)
            spacer.layoutParams = slp
        }
        parent?.requestLayout()
    }

    private fun toggleDim() {
        isDimmed = !isDimmed
        val attrs = window.attributes
        attrs.screenBrightness = if (isDimmed) 0.02f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        window.attributes = attrs
        clockBlock.alpha = if (isDimmed) 0.55f else 1f
        if (!isDimmed) {
            clockBlock.animate().translationX(0f).translationY(0f).setDuration(300L).start()
        }
        dimBtn.text = if (isDimmed) "☀ Ярче" else "☀ Тише"
    }

    private fun refreshLiveInfo() {
        val now = System.currentTimeMillis()
        clockView.text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(now))
        dateView.text = SimpleDateFormat("EEEE, d MMMM", Locale("ru")).format(Date(now))
            .replaceFirstChar { it.uppercase() }

        val startMs = SleepTrackerService.trackingStartMillis
        if (startMs > 0L) {
            val mins = ((now - startMs) / 60_000L).coerceAtLeast(0L)
            val h = mins / 60
            val m = mins % 60
            elapsedView.text = if (h > 0) "В режиме сна: ${h} ч ${m} мин" else "В режиме сна: ${m} мин"
        }

        val next = AlarmScheduler.findNextUpcomingAlarm(this)
        nextAlarmBadge.text = if (next != null) {
            "⏰  Будильник в ${next.first.timeFormatted()}  ·  через ${AlarmScheduler.formatTimeUntil(next.second)}"
        } else {
            "⏰  Нет активного будильника"
        }

        val mix = SleepRepository.loadMix(this)
        if (SleepSoundService.isPlaying) {
            val end = SleepSoundService.timerEndMillis
            val timerStr = if (end > now) {
                val m = (((end - now) + 59_999L) / 60_000L).coerceAtLeast(1L)
                "ещё $m мин"
            } else {
                "всю ночь"
            }
            soundStatusView.text = "🎵  ${mix.activeSummary()} ($timerStr)"
            soundToggleBtn.text = "Стоп"
            extendTimerBtn.visibility = View.VISIBLE
        } else {
            soundStatusView.text = "🔇  Звуки сна выключены"
            soundToggleBtn.text = if (mix.hasAnySound()) "Вкл" else "—"
            extendTimerBtn.visibility = View.GONE
        }

        monitorStatusView.text = "🎙️  ${SleepTrackerService.liveStatusText.ifBlank { "Отслеживание сна активно" }}"
        val lvl = (SleepTrackerService.liveLevelPercent / 100f).coerceIn(0.03f, 1f)
        setFillWeight(levelFillView, lvl)
    }

    private fun finishSleepAndOpenReport() {
        startService(Intent(this, SleepTrackerService::class.java).apply {
            action = SleepTrackerService.ACTION_STOP_AND_SAVE
        })
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(MainActivity.EXTRA_OPEN_TAB, MainActivity.TAB_REPORTS)
        }
        startActivity(intent)
        finish()
    }

    companion object {
        private const val HOLD_WAKE_MS = 1400L
    }
}
