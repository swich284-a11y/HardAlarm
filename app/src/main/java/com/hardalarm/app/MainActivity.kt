package com.hardalarm.app

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var appTheme: AppTheme
    private var appliedThemeId: String = ""

    private var currentTab: Int = TAB_ALARMS
    private var reportsSubTab: Int = 0 // 0 = Sleep, 1 = WakeUps
    private var expandedSessionId: String? = null
    private var lastRenderedSleepRevision: Int = -1

    private lateinit var contentContainer: LinearLayout
    private lateinit var mainScroll: ScrollView
    private lateinit var headerSubtitleView: TextView
    private lateinit var streakPill: TextView
    private lateinit var bottomNavBar: LinearLayout

    // Live UI references for Alarm tab
    private var heroTime: TextView? = null
    private var heroLabel: TextView? = null
    private var heroChip: TextView? = null
    private var heroMeta: TextView? = null

    // Live UI references for Sleep tab
    private var sleepMixStatusView: TextView? = null
    private var sleepPlayBtn: TextView? = null
    private var healthStatus: HealthConnectStatus = HealthConnectStatus.UNAVAILABLE

    // Inline snore clip player
    private var clipPlayer: MediaPlayer? = null
    private var playingClipId: String? = null

    private val tickerHandler = Handler(Looper.getMainLooper())
    private val periodicTicker = object : Runnable {
        override fun run() {
            when (currentTab) {
                TAB_ALARMS -> refreshHeroOnly()
                TAB_SLEEP -> refreshSleepSoundBarOnly()
                TAB_REPORTS -> {
                    if (SleepRepository.dataRevision != lastRenderedSleepRevision) {
                        expandedSessionId = SleepTrackerService.lastCompletedSessionId ?: expandedSessionId
                        renderActiveTab()
                    }
                }
            }
            val delay = if (currentTab == TAB_REPORTS) 1200L else 10_000L
            tickerHandler.postDelayed(this, delay)
        }
    }

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        if (currentTab == TAB_ALARMS) renderActiveTab()
    }

    private val micPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            SleepRepository.setSnoreRecordingEnabled(this, true)
            Toast.makeText(this, "Запись храпа включена", Toast.LENGTH_SHORT).show()
        } else {
            SleepRepository.setSnoreRecordingEnabled(this, false)
            Toast.makeText(this, "Без доступа к микрофону запись храпа не работает", Toast.LENGTH_LONG).show()
        }
        if (currentTab == TAB_SLEEP) renderActiveTab()
    }

    private val healthPermLauncher = registerForActivityResult(
        HealthConnectManager.createPermissionContract()
    ) { granted ->
        lifecycleScope.launch {
            healthStatus = HealthConnectManager.getStatus(this@MainActivity)
            if (granted.containsAll(HealthConnectManager.requiredPermissions)) {
                Toast.makeText(this@MainActivity, "Пульс часов подключён!", Toast.LENGTH_SHORT).show()
            }
            if (currentTab == TAB_SLEEP || currentTab == TAB_REPORTS) {
                renderActiveTab()
            }
        }
    }

    private val customStreetAudioLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {
            }
            val name = resolveFileName(uri)
            val mix = SleepRepository.loadMix(this)
            mix.customAudioUri = uri.toString()
            mix.customAudioName = name
            if (mix.customVolume <= 0) mix.customVolume = 60
            SleepRepository.saveMix(this, mix)
            notifySleepSoundMixUpdated()
            Toast.makeText(this, "Загружен звук: $name", Toast.LENGTH_SHORT).show()
            if (currentTab == TAB_SLEEP) renderActiveTab()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        appTheme = ThemeManager.current(this)
        appliedThemeId = appTheme.id
        applyThemeSystemBars(appTheme)

        currentTab = intent.getIntExtra(EXTRA_OPEN_TAB, TAB_ALARMS).coerceIn(0, 2)
        setContentView(buildShellUi())
        refreshHealthStatus()
        renderActiveTab()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val requested = intent.getIntExtra(EXTRA_OPEN_TAB, -1)
        if (requested in 0..2) {
            currentTab = requested
            if (requested == TAB_REPORTS) {
                reportsSubTab = 0
                expandedSessionId = SleepTrackerService.lastCompletedSessionId
            }
            renderBottomNav()
            renderActiveTab()
        }
    }

    override fun onResume() {
        super.onResume()
        val nowTheme = ThemeManager.current(this)
        if (nowTheme.id != appliedThemeId) {
            recreate()
            return
        }
        refreshHealthStatus()
        renderStatsPill()
        renderActiveTab()
        tickerHandler.removeCallbacks(periodicTicker)
        tickerHandler.postDelayed(periodicTicker, 1200L)
    }

    override fun onPause() {
        tickerHandler.removeCallbacks(periodicTicker)
        stopClipPlayback()
        super.onPause()
    }

    override fun onDestroy() {
        stopClipPlayback()
        super.onDestroy()
    }

    private fun refreshHealthStatus() {
        lifecycleScope.launch {
            val st = withContext(Dispatchers.IO) {
                HealthConnectManager.getStatus(this@MainActivity)
            }
            if (st != healthStatus) {
                healthStatus = st
                if (currentTab == TAB_SLEEP) renderActiveTab()
            }
        }
    }

    private fun buildShellUi(): View {
        val frame = FrameLayout(this)
        frame.addView(
            GlowBackground(this, appTheme),
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        // Persistent top header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.applyTopSystemBarInset(dp(20), dp(14), dp(20), dp(10))

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        headerSubtitleView = labelCaps("УМНЫЙ БУДИЛЬНИК", appTheme.accent, 10.5f)
        titleCol.addView(headerSubtitleView)
        titleCol.addView(TextView(this).apply {
            text = "HardAlarm"
            setTextColor(appTheme.text)
            textSize = 27f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(2), 0, 0)
            includeFontPadding = false
        })
        header.addView(titleCol)

        streakPill = TextView(this).apply {
            text = "🔥 0"
            setTextColor(appTheme.text)
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = roundedDrawable(appTheme.surface, 15, appTheme.stroke, 1)
            setPadding(dp(11), dp(8), dp(11), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(8) }
            setOnClickListener {
                currentTab = TAB_REPORTS
                reportsSubTab = 1
                renderBottomNav()
                renderActiveTab()
            }
        }
        header.addView(streakPill)

        val themeBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedDrawable(appTheme.surface, 15, appTheme.stroke, 1)
            setPadding(dp(10), dp(8), dp(12), dp(8))
            setOnClickListener { showThemePickerDialog() }
        }
        themeBtn.addView(View(this).apply {
            background = circleDrawable(appTheme.accent, appTheme.stroke, 1)
            layoutParams = LinearLayout.LayoutParams(dp(13), dp(13)).apply { marginEnd = dp(7) }
        })
        themeBtn.addView(TextView(this).apply {
            text = "Темы"
            setTextColor(appTheme.text)
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
        })
        header.addView(themeBtn)
        shell.addView(header)

        // Main scrollable content area
        mainScroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            setBackgroundColor(Color.TRANSPARENT)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        contentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(6), dp(20), dp(22))
        }
        mainScroll.addView(contentContainer)
        shell.addView(mainScroll)

        // Bottom Navigation Bar
        bottomNavBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedDrawable(appTheme.surface, 0, appTheme.stroke, 1)
            elevation = dp(8).toFloat()
        }
        bottomNavBar.applyBottomSystemBarInset(dp(12), dp(8), dp(12), dp(10))
        renderBottomNav()
        shell.addView(bottomNavBar)

        frame.addView(shell)
        return frame
    }

    private fun renderBottomNav() {
        bottomNavBar.removeAllViews()
        val tabs = listOf(
            Triple(TAB_ALARMS, "⏰", "Будильники"),
            Triple(TAB_SLEEP, "🌙", "Сон"),
            Triple(TAB_REPORTS, "📊", "Отчёты")
        )
        for ((idx, emoji, title) in tabs) {
            val active = idx == currentTab
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = if (active) roundedBg(appTheme.accentSoft, 16) else null
                setPadding(dp(8), dp(7), dp(8), dp(7))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(4)
                    marginEnd = dp(4)
                }
                setOnClickListener {
                    if (currentTab != idx) {
                        stopClipPlayback()
                        currentTab = idx
                        renderBottomNav()
                        renderActiveTab()
                        mainScroll.scrollTo(0, 0)
                    }
                }
            }
            item.addView(TextView(this).apply {
                text = emoji
                textSize = 18f
                gravity = Gravity.CENTER
            })
            item.addView(TextView(this).apply {
                text = title
                textSize = 11.5f
                setTextColor(if (active) appTheme.accent else appTheme.muted)
                setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
                gravity = Gravity.CENTER
                setPadding(0, dp(2), 0, 0)
            })
            bottomNavBar.addView(item)
        }
    }

    private fun renderStatsPill() {
        val stats = AlarmRepository.loadWakeUpStats(this)
        streakPill.text = if (stats.currentStreak > 0) "🔥 ${stats.currentStreak}" else "📊 ${stats.totalWakeUps}"
    }

    private fun renderActiveTab() {
        contentContainer.removeAllViews()
        heroTime = null; heroLabel = null; heroChip = null; heroMeta = null
        sleepMixStatusView = null; sleepPlayBtn = null

        when (currentTab) {
            TAB_ALARMS -> {
                headerSubtitleView.text = "УМНЫЙ БУДИЛЬНИК"
                renderAlarmsTab()
            }
            TAB_SLEEP -> {
                headerSubtitleView.text = "РЕЖИМ СНА И МИКШЕР"
                renderSleepTab()
            }
            TAB_REPORTS -> {
                headerSubtitleView.text = "СОН И ДИСЦИПЛИНА"
                lastRenderedSleepRevision = SleepRepository.dataRevision
                renderReportsTab()
            }
        }
    }

    // ==========================================================================
    // TAB 0: ALARMS
    // ==========================================================================
    private fun renderAlarmsTab() {
        // Hero card
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = gradientDrawable(intArrayOf(appTheme.heroStart, appTheme.heroEnd), 28)
            setPadding(dp(22), dp(20), dp(22), dp(20))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
            elevation = dp(6).toFloat()
        }
        val heroTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        heroTop.addView(labelCaps("СЛЕДУЮЩИЙ ПОДЪЁМ", appTheme.heroSub, 10.5f).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        heroMeta = TextView(this).apply {
            setTextColor(appTheme.heroSub)
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
        }
        heroTop.addView(heroMeta)
        hero.addView(heroTop)

        heroTime = TextView(this).apply {
            text = "--:--"
            setTextColor(appTheme.heroText)
            textSize = 52f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(6), 0, 0)
            includeFontPadding = false
        }
        hero.addView(heroTime)

        heroLabel = TextView(this).apply {
            text = "Свободный день"
            setTextColor(appTheme.heroSub)
            textSize = 14f
            setPadding(0, dp(4), 0, 0)
        }
        hero.addView(heroLabel)

        heroChip = TextView(this).apply {
            text = "Нет активных будильников"
            setTextColor(appTheme.heroText)
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            background = roundedBg(appTheme.heroChipBg, 14)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(14) }
        }
        hero.addView(heroChip)
        contentContainer.addView(hero)
        refreshHeroOnly()

        // Active sleep session banner if running
        if (SleepTrackerService.isTracking) {
            val sleepBanner = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = roundedDrawable(appTheme.accentSoft, 18, appTheme.accent, 1)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(14) }
                setOnClickListener {
                    startActivity(Intent(this@MainActivity, SleepSessionActivity::class.java))
                }
            }
            sleepBanner.addView(TextView(this).apply {
                text = "🌙  Режим сна активен · открыть ночной экран"
                setTextColor(appTheme.accent)
                textSize = 13.5f
                setTypeface(null, Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            sleepBanner.addView(TextView(this).apply {
                text = "›"
                setTextColor(appTheme.accent)
                textSize = 18f
                setTypeface(null, Typeface.BOLD)
            })
            contentContainer.addView(sleepBanner)
        }

        // Quick actions row
        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(18) }
        }
        actionsRow.addView(TextView(this).apply {
            text = "＋  Будильник"
            gravity = Gravity.CENTER
            setTextColor(appTheme.onAccent)
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            background = gradientDrawable(intArrayOf(appTheme.accent, appTheme.accentDeep), 18)
            layoutParams = LinearLayout.LayoutParams(0, dp(52), 1.3f).apply { marginEnd = dp(10) }
            elevation = dp(3).toFloat()
            setOnClickListener {
                startActivity(Intent(this@MainActivity, EditAlarmActivity::class.java))
            }
        })
        actionsRow.addView(TextView(this).apply {
            text = "☕  Дневной сон"
            gravity = Gravity.CENTER
            setTextColor(appTheme.text)
            textSize = 14.5f
            setTypeface(null, Typeface.BOLD)
            background = roundedDrawable(appTheme.surface, 18, appTheme.stroke, 1)
            layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f)
            setOnClickListener { showQuickNapDialog() }
        })
        contentContainer.addView(actionsRow)

        // Permissions card if anything missing
        buildPermissionsCard()?.let { contentContainer.addView(it) }

        val alarms = AlarmRepository.loadAll(this)

        val sectionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        sectionRow.addView(labelCaps("МОИ БУДИЛЬНИКИ", appTheme.muted, 11f).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        sectionRow.addView(TextView(this).apply {
            text = alarms.size.toString()
            setTextColor(appTheme.muted)
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            background = roundedBg(appTheme.surfaceHi, 10)
            setPadding(dp(9), dp(3), dp(9), dp(3))
        })
        contentContainer.addView(sectionRow)

        if (alarms.isEmpty()) {
            val empty = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = roundedDrawable(appTheme.surface, 24, appTheme.stroke, 1)
                setPadding(dp(22), dp(32), dp(22), dp(32))
            }
            empty.addView(TextView(this).apply { text = "🌤️"; textSize = 38f; gravity = Gravity.CENTER })
            empty.addView(TextView(this).apply {
                text = "Пока ни одного будильника"
                setTextColor(appTheme.text)
                textSize = 15.5f
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(0, dp(8), 0, 0)
            })
            empty.addView(TextView(this).apply {
                text = "Нажми «＋ Будильник» выше или поставь быстрый дневной сон."
                setTextColor(appTheme.muted)
                textSize = 13f
                gravity = Gravity.CENTER
                setPadding(0, dp(4), 0, 0)
            })
            contentContainer.addView(empty)
            return
        }

        val nowMs = System.currentTimeMillis()
        for (item in alarms) {
            contentContainer.addView(buildAlarmCard(item, nowMs))
        }
    }

    private fun refreshHeroOnly() {
        val hTime = heroTime ?: return
        val alarms = AlarmRepository.loadAll(this)
        val upcoming = AlarmScheduler.findNextUpcomingAlarm(this)
        val activeCount = alarms.count { it.enabled }
        heroMeta?.text = when {
            activeCount == 0 -> "Выкл"
            activeCount == 1 -> "1 активен"
            else -> "$activeCount активны"
        }
        if (upcoming != null) {
            val (alarm, millis) = upcoming
            hTime.text = alarm.timeFormatted()
            heroLabel?.text = listOf(alarm.label, alarm.daysSummary())
                .filter { it.isNotBlank() }
                .joinToString("  •  ")
            val dayTag = AlarmScheduler.formatShortDayAndTime(millis)
            heroChip?.text = "Через ${AlarmScheduler.formatTimeUntil(millis)}  ·  $dayTag"
        } else {
            hTime.text = "--:--"
            heroLabel?.text = "Свободный день"
            heroChip?.text = "Нет активных будильников"
        }
    }

    private fun buildAlarmCard(item: AlarmItem, nowMs: Long): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedDrawable(
                fill = appTheme.surface,
                radiusDp = 24,
                strokeColor = if (item.enabled) appTheme.stroke else appTheme.surfaceHi,
                strokeDp = 1
            )
            setPadding(dp(18), dp(15), dp(14), dp(15))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
            setOnClickListener {
                startActivity(Intent(this@MainActivity, EditAlarmActivity::class.java).apply {
                    putExtra(AlarmScheduler.EXTRA_ALARM_ID, item.id)
                })
            }
        }

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val timeCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        timeCol.addView(TextView(this).apply {
            text = item.timeFormatted()
            setTextColor(if (item.enabled) appTheme.text else appTheme.muted)
            textSize = 38f
            setTypeface(null, Typeface.BOLD)
            includeFontPadding = false
        })
        val metaLine = buildString {
            if (item.label.isNotBlank()) append("${item.label}  •  ")
            append(item.daysSummary())
            if (item.autoDeleteAfterRing) append("  •  автоудаление")
        }
        timeCol.addView(TextView(this).apply {
            text = metaLine
            setTextColor(appTheme.muted)
            textSize = 12.5f
            setPadding(0, dp(3), dp(8), 0)
        })
        topRow.addView(timeCol)

        topRow.addView(styledSwitch(appTheme, item.enabled) { checked ->
            item.enabled = checked
            if (!checked) item.skipNextUntilMillis = 0L
            AlarmRepository.upsert(this@MainActivity, item)
            if (checked) {
                val next = AlarmScheduler.schedule(this@MainActivity, item)
                if (next != null) {
                    Toast.makeText(
                        this@MainActivity,
                        "Сработает через ${AlarmScheduler.formatTimeUntil(next)}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } else {
                AlarmScheduler.cancel(this@MainActivity, item.id)
            }
            renderActiveTab()
        })

        topRow.addView(TextView(this).apply {
            text = "•••"
            setTextColor(appTheme.muted)
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = roundedBg(appTheme.surfaceHi, 12)
            setPadding(dp(10), dp(7), dp(10), dp(7))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(8) }
            setOnClickListener { showAlarmActionsDialog(item) }
        })
        card.addView(topRow)

        if (item.isSkipActive(nowMs)) {
            val nextAfterSkip = AlarmScheduler.computeNextTriggerMillis(item)
            val skipText = if (nextAfterSkip != null) {
                "⏭ Ближайший пропущен · след. ${AlarmScheduler.formatShortDayAndTime(nextAfterSkip)}"
            } else {
                "⏭ Ближайшее срабатывание пропущено"
            }
            card.addView(TextView(this).apply {
                text = skipText
                setTextColor(appTheme.warning)
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                background = roundedBg(appTheme.surfaceHi, 11)
                setPadding(dp(10), dp(5), dp(10), dp(5))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
                setOnClickListener {
                    item.skipNextUntilMillis = 0L
                    AlarmRepository.upsert(this@MainActivity, item)
                    AlarmScheduler.schedule(this@MainActivity, item)
                    Toast.makeText(this@MainActivity, "Пропуск отменён", Toast.LENGTH_SHORT).show()
                    renderActiveTab()
                }
            })
        }

        val badgeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(11) }
        }
        badgeRow.addView(TextView(this).apply {
            text = item.missionSummary()
            setTextColor(if (item.enabled) appTheme.accent else appTheme.muted)
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            background = roundedBg(if (item.enabled) appTheme.accentSoft else appTheme.surfaceHi, 12)
            setPadding(dp(10), dp(5), dp(10), dp(5))
        })

        val flagsText = buildString {
            if (item.forcePhoneSpeaker) append("🔊")
            if (item.antiCheat) append(if (isNotEmpty()) "  🔒" else "🔒")
            if (item.gradualVolume) append(if (isNotEmpty()) "  📈" else "📈")
            if (item.wakeUpCheck) append(if (isNotEmpty()) "  ⏰" else "⏰")
        }
        if (flagsText.isNotEmpty()) {
            badgeRow.addView(TextView(this).apply {
                text = flagsText
                textSize = 12f
                setTextColor(appTheme.muted)
                setPadding(dp(10), 0, 0, 0)
            })
        }
        card.addView(badgeRow)

        return card
    }

    private fun buildPermissionsCard(): View? {
        val needNotif = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val needExact = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val needBattery = !pm.isIgnoringBatteryOptimizations(packageName)
        val needOverlay = !Settings.canDrawOverlays(this)
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val needFullScreen = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            !nm.canUseFullScreenIntent()
        val needGuard = !PowerGuardService.isEnabled(this)

        val missingCount = listOf(needNotif, needExact, needBattery, needOverlay, needFullScreen, needGuard).count { it }
        if (missingCount == 0) return null

        val collapsed = AlarmRepository.isPermissionsCollapsed(this)

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedDrawable(appTheme.surface, 24, appTheme.stroke, 1)
            setPadding(dp(18), dp(15), dp(18), dp(15))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(18) }
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setOnClickListener {
                AlarmRepository.setPermissionsCollapsed(this@MainActivity, !collapsed)
                renderActiveTab()
            }
        }
        val headerCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        headerCol.addView(TextView(this).apply {
            text = "Настройка защиты · осталось $missingCount"
            setTextColor(appTheme.text)
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
        })
        headerCol.addView(TextView(this).apply {
            text = if (collapsed) "Нажми, чтобы раскрыть нужные разрешения" else "Выдай права — и будильник нельзя будет заглушить."
            setTextColor(appTheme.muted)
            textSize = 12f
            setPadding(0, dp(3), dp(8), 0)
        })
        headerRow.addView(headerCol)
        headerRow.addView(TextView(this).apply {
            text = if (collapsed) "▾" else "▴"
            setTextColor(appTheme.muted)
            textSize = 16f
            gravity = Gravity.CENTER
            background = roundedBg(appTheme.surfaceHi, 12)
            setPadding(dp(11), dp(5), dp(11), dp(5))
        })
        card.addView(headerRow)

        if (!collapsed) {
            card.addView(createDivider(appTheme, 10))
            fun addPermRow(title: String, subtitle: String, highlight: Boolean = false, onClick: () -> Unit) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(6), 0, dp(6))
                }
                val col = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                col.addView(TextView(this).apply {
                    text = title
                    setTextColor(if (highlight) appTheme.accent else appTheme.text)
                    textSize = 14f
                    setTypeface(null, Typeface.BOLD)
                })
                col.addView(TextView(this).apply {
                    text = subtitle
                    setTextColor(appTheme.muted)
                    textSize = 11.5f
                    setPadding(0, dp(2), dp(10), 0)
                })
                row.addView(col)
                row.addView(TextView(this).apply {
                    text = "Дать"
                    setTextColor(if (highlight) appTheme.onAccent else appTheme.text)
                    textSize = 13f
                    setTypeface(null, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    background = roundedBg(if (highlight) appTheme.accent else appTheme.surfaceHi, 13)
                    setPadding(dp(15), dp(8), dp(15), dp(8))
                    setOnClickListener { onClick() }
                })
                card.addView(row)
            }

            if (needGuard) {
                addPermRow("Защита от выключения", "Блокирует кнопку питания во время звонка", highlight = true) {
                    try {
                        startActivity(PowerGuardService.settingsIntent(this))
                    } catch (_: Exception) {
                        Toast.makeText(this, "Настройки → Специальные возможности → HardAlarm", Toast.LENGTH_LONG).show()
                    }
                }
            }
            if (needNotif && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                addPermRow("Уведомления", "Полноэкранный сигнал и статус сна") {
                    notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            if (needExact && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                addPermRow("Точные будильники", "Звонок секунда в секунду") {
                    runCatching {
                        startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                            data = Uri.parse("package:$packageName")
                        })
                    }
                }
            }
            if (needBattery) {
                addPermRow("Без ограничений батареи", "Чтобы система не усыпляла трекер сна и будильник") {
                    try {
                        startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                            data = Uri.parse("package:$packageName")
                        })
                    } catch (_: Exception) {
                        runCatching { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                    }
                }
            }
            if (needOverlay) {
                addPermRow("Поверх других окон", "Античит: возврат экрана задания") {
                    runCatching {
                        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
                            data = Uri.parse("package:$packageName")
                        })
                    }
                }
            }
            if (needFullScreen && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                addPermRow("Полноэкранный сигнал", "Показ задания поверх экрана блокировки") {
                    runCatching {
                        startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
                            data = Uri.parse("package:$packageName")
                        })
                    }
                }
            }
        }
        return card
    }

    // ==========================================================================
    // TAB 1: SLEEP (Bedtime + Mixer + Snore & Smartwatch Setup)
    // ==========================================================================
    private fun renderSleepTab() {
        val mix = SleepRepository.loadMix(this)
        val upcoming = AlarmScheduler.findNextUpcomingAlarm(this)

        // 1. Bedtime Hero Card
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = gradientDrawable(intArrayOf(appTheme.heroStart, appTheme.heroEnd), 28)
            setPadding(dp(22), dp(20), dp(22), dp(20))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(16) }
            elevation = dp(6).toFloat()
        }
        hero.addView(labelCaps("ПОДГОТОВКА КО СНУ", appTheme.heroSub, 10.5f))
        hero.addView(TextView(this).apply {
            text = if (SleepTrackerService.isTracking) "Сон отслеживается" else "Спокойной ночи"
            setTextColor(appTheme.heroText)
            textSize = 27f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(4), 0, 0)
        })
        val sleepSub = if (upcoming != null) {
            "Будильник в ${upcoming.first.timeFormatted()} · если лечь сейчас, поспишь ${AlarmScheduler.formatTimeUntil(upcoming.second)}"
        } else {
            "Активный будильник не выбран — трекер просто запишет сон и звуки"
        }
        hero.addView(TextView(this).apply {
            text = sleepSub
            setTextColor(appTheme.heroSub)
            textSize = 13.5f
            setPadding(0, dp(5), 0, dp(16))
        })

        val heroBtns = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        heroBtns.addView(TextView(this).apply {
            text = if (SleepTrackerService.isTracking) "🌙  Ночной экран" else "🌙  Лечь спать"
            gravity = Gravity.CENTER
            setTextColor(appTheme.accent)
            textSize = 15.5f
            setTypeface(null, Typeface.BOLD)
            background = roundedBg(appTheme.heroText, 18)
            layoutParams = LinearLayout.LayoutParams(0, dp(52), 1.45f).apply { marginEnd = dp(8) }
            setOnClickListener {
                startActivity(Intent(this@MainActivity, SleepSessionActivity::class.java))
            }
        })
        heroBtns.addView(TextView(this).apply {
            text = "🌬️ 4-7-8"
            gravity = Gravity.CENTER
            setTextColor(appTheme.heroText)
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            background = roundedBg(appTheme.heroChipBg, 18)
            layoutParams = LinearLayout.LayoutParams(0, dp(52), 0.9f)
            setOnClickListener {
                showBreathing478Dialog(appTheme, darkNightStyle = false)
            }
        })
        hero.addView(heroBtns)
        contentContainer.addView(hero)

        // 2. Sleep Sound Mixer Card
        val mixerCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedDrawable(appTheme.surface, 24, appTheme.stroke, 1)
            setPadding(dp(18), dp(16), dp(18), dp(16))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }

        val mixerTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        val mixerTitleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        mixerTitleCol.addView(TextView(this).apply {
            text = "Микшер звуков для сна"
            setTextColor(appTheme.text)
            textSize = 16.5f
            setTypeface(null, Typeface.BOLD)
        })
        sleepMixStatusView = TextView(this).apply {
            setTextColor(appTheme.muted)
            textSize = 12f
            setPadding(0, dp(2), dp(8), 0)
        }
        mixerTitleCol.addView(sleepMixStatusView)
        mixerTop.addView(mixerTitleCol)

        sleepPlayBtn = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 13.5f
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            setOnClickListener {
                val cur = SleepRepository.loadMix(this@MainActivity)
                if (SleepSoundService.isPlaying) {
                    startService(Intent(this@MainActivity, SleepSoundService::class.java).apply {
                        action = SleepSoundService.ACTION_STOP
                    })
                    tickerHandler.postDelayed({ refreshSleepSoundBarOnly() }, 180L)
                } else {
                    if (!cur.hasAnySound()) {
                        Toast.makeText(this@MainActivity, "Прибавь громкость хотя бы одного звука ниже", Toast.LENGTH_SHORT).show()
                    } else {
                        ContextCompat.startForegroundService(
                            this@MainActivity,
                            Intent(this@MainActivity, SleepSoundService::class.java).apply {
                                action = SleepSoundService.ACTION_START
                            }
                        )
                        tickerHandler.postDelayed({ refreshSleepSoundBarOnly() }, 220L)
                    }
                }
            }
        }
        mixerTop.addView(sleepPlayBtn)
        mixerCard.addView(mixerTop)
        refreshSleepSoundBarOnly()

        // Presets horizontal strip
        val presetsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }
        val presetsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val presets = listOf(
            "🌧️ Дождливая улица" to { m: SleepSoundMix ->
                m.rainVariant = SleepSoundVariant.RAIN_WINDOW; m.rainVolume = 55
                m.streetVariant = SleepSoundVariant.STREET_WET; m.streetVolume = 50
                m.seaVolume = 0; m.cozyVolume = 0
            },
            "🌃 Ночной проспект" to { m: SleepSoundMix ->
                m.streetVariant = SleepSoundVariant.STREET_AVENUE; m.streetVolume = 70
                m.rainVolume = 0; m.seaVolume = 0; m.cozyVolume = 0
            },
            "🌊 Ночной океан" to { m: SleepSoundMix ->
                m.seaVariant = SleepSoundVariant.SEA_OCEAN; m.seaVolume = 68
                m.rainVolume = 0; m.streetVolume = 0; m.cozyVolume = 0
            },
            "🚂 Поезд в дождь" to { m: SleepSoundMix ->
                m.cozyVariant = SleepSoundVariant.COZY_TRAIN; m.cozyVolume = 58
                m.rainVariant = SleepSoundVariant.RAIN_HEAVY; m.rainVolume = 42
                m.seaVolume = 0; m.streetVolume = 0
            },
            "🔥 Камин и гроза" to { m: SleepSoundMix ->
                m.cozyVariant = SleepSoundVariant.COZY_FIRE; m.cozyVolume = 55
                m.rainVariant = SleepSoundVariant.RAIN_THUNDER; m.rainVolume = 45
                m.seaVolume = 0; m.streetVolume = 0
            },
            "🔇 Тишина" to { m: SleepSoundMix ->
                m.rainVolume = 0; m.seaVolume = 0; m.streetVolume = 0; m.cozyVolume = 0; m.customVolume = 0
            }
        )
        for ((label, applier) in presets) {
            presetsRow.addView(TextView(this).apply {
                text = label
                setTextColor(appTheme.text)
                textSize = 12.5f
                setTypeface(null, Typeface.BOLD)
                background = roundedDrawable(appTheme.surfaceHi, 14, appTheme.stroke, 1)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(7) }
                setOnClickListener {
                    val m = SleepRepository.loadMix(this@MainActivity)
                    applier(m)
                    SleepRepository.saveMix(this@MainActivity, m)
                    notifySleepSoundMixUpdated()
                    renderActiveTab()
                }
            })
        }
        presetsScroll.addView(presetsRow)
        mixerCard.addView(presetsScroll)

        // 4 Category blocks (each with 3 selectable variants + volume slider)
        for (cat in SleepSoundCategory.entries) {
            mixerCard.addView(buildSoundCategoryBlock(cat, mix))
        }

        // Sleep Timer pills
        mixerCard.addView(labelCaps("ТАЙМЕР ЗАТУХАНИЯ", appTheme.muted, 10.5f).apply {
            setPadding(0, dp(6), 0, dp(8))
        })
        val timerGrid = GridLayout(this).apply {
            columnCount = 3
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val timers = listOf(15 to "15 мин", 30 to "30 мин", 45 to "45 мин", 60 to "60 мин", 90 to "90 мин", 0 to "Всю ночь")
        for ((mins, caption) in timers) {
            val sel = mix.timerMinutes == mins
            timerGrid.addView(TextView(this).apply {
                text = caption
                gravity = Gravity.CENTER
                textSize = 12.5f
                setTextColor(if (sel) appTheme.onAccent else appTheme.muted)
                setTypeface(null, if (sel) Typeface.BOLD else Typeface.NORMAL)
                background = roundedBg(if (sel) appTheme.accent else appTheme.surfaceHi, 12)
                setPadding(dp(6), dp(9), dp(6), dp(9))
                layoutParams = GridLayout.LayoutParams().apply {
                    width = 0
                    height = GridLayout.LayoutParams.WRAP_CONTENT
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                    setMargins(dp(3), dp(3), dp(3), dp(3))
                }
                setOnClickListener {
                    val m = SleepRepository.loadMix(this@MainActivity)
                    m.timerMinutes = mins
                    SleepRepository.saveMix(this@MainActivity, m)
                    if (SleepSoundService.isPlaying) {
                        SleepSoundService.timerEndMillis =
                            if (mins > 0) System.currentTimeMillis() + mins * 60_000L else 0L
                        notifySleepSoundMixUpdated()
                    }
                    renderActiveTab()
                }
            })
        }
        mixerCard.addView(timerGrid)
        contentContainer.addView(mixerCard)

        // 3. Nightstand Snore Recorder + Smartwatch Health Connect Card
        val trackCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedDrawable(appTheme.surface, 24, appTheme.stroke, 1)
            setPadding(dp(18), dp(16), dp(18), dp(16))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        trackCard.addView(TextView(this).apply {
            text = "Трекер сна, храп и часы"
            setTextColor(appTheme.text)
            textSize = 16.5f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, 0, dp(8))
        })

        val snoreEnabled = SleepRepository.isSnoreRecordingEnabled(this) &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        val snoreRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(6))
        }
        val snoreCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        snoreCol.addView(TextView(this).apply {
            text = "Запись храпа и ночных звуков"
            setTextColor(appTheme.text)
            textSize = 14.5f
            setTypeface(null, Typeface.BOLD)
        })
        snoreCol.addView(TextView(this).apply {
            text = "Клади телефон на тумбочку — утром покажет клипы и график"
            setTextColor(appTheme.muted)
            textSize = 12f
            setPadding(0, dp(2), dp(10), 0)
        })
        snoreRow.addView(snoreCol)
        snoreRow.addView(styledSwitch(appTheme, snoreEnabled) { checked ->
            if (checked) {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    SleepRepository.setSnoreRecordingEnabled(this, true)
                    renderActiveTab()
                } else {
                    micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
            } else {
                SleepRepository.setSnoreRecordingEnabled(this, false)
                renderActiveTab()
            }
        })
        trackCard.addView(snoreRow)

        if (snoreEnabled) {
            trackCard.addView(TextView(this).apply {
                text = "Чувствительность микрофона:"
                setTextColor(appTheme.muted)
                textSize = 12f
                setPadding(0, dp(6), 0, dp(6))
            })
            val curSens = SleepRepository.getSnoreSensitivity(this)
            val sensRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }
            SnoreSensitivity.entries.forEachIndexed { idx, sens ->
                val sel = sens == curSens
                sensRow.addView(TextView(this).apply {
                    text = sens.title
                    gravity = Gravity.CENTER
                    textSize = 11.5f
                    setTextColor(if (sel) appTheme.onAccent else appTheme.muted)
                    setTypeface(null, if (sel) Typeface.BOLD else Typeface.NORMAL)
                    background = roundedBg(if (sel) appTheme.accent else appTheme.surfaceHi, 11)
                    setPadding(dp(4), dp(8), dp(4), dp(8))
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (idx < SnoreSensitivity.entries.lastIndex) marginEnd = dp(5)
                    }
                    setOnClickListener {
                        SleepRepository.setSnoreSensitivity(this@MainActivity, sens)
                        renderActiveTab()
                    }
                })
            }
            trackCard.addView(sensRow)

            // Wait for sound timer toggle
            val waitRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(4), 0, dp(4))
            }
            val waitCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            waitCol.addView(TextView(this).apply {
                text = "Старт записи после таймера звуков"
                setTextColor(appTheme.text)
                textSize = 13.5f
                setTypeface(null, Typeface.BOLD)
            })
            waitCol.addView(TextView(this).apply {
                text = "Чтобы колонка рядом не давала ложные записи пока засыпаешь"
                setTextColor(appTheme.muted)
                textSize = 11.5f
                setPadding(0, dp(2), dp(8), 0)
            })
            waitRow.addView(waitCol)
            waitRow.addView(styledSwitch(appTheme, SleepRepository.isWaitForSoundTimerEnabled(this)) {
                SleepRepository.setWaitForSoundTimerEnabled(this, it)
            })
            trackCard.addView(waitRow)
        }

        trackCard.addView(createDivider(appTheme, 10))

        // Smartwatch Heart Rate (Health Connect) row
        val hrRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val hrCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        hrCol.addView(TextView(this).apply {
            text = "⌚  Пульс со смарт-часов"
            setTextColor(appTheme.text)
            textSize = 14.5f
            setTypeface(null, Typeface.BOLD)
        })
        val hrDesc = when (healthStatus) {
            HealthConnectStatus.AVAILABLE_GRANTED ->
                "Подключено через Health Connect · пульс подтянется в отчёт утром"
            HealthConnectStatus.AVAILABLE_NEED_PERMISSION ->
                "Подключи Health Connect (Samsung Health / часы) для графика пульса"
            HealthConnectStatus.UPDATE_REQUIRED ->
                "Нужно обновить Health Connect в Google Play"
            HealthConnectStatus.UNAVAILABLE ->
                "Health Connect недоступен на этом устройстве"
        }
        hrCol.addView(TextView(this).apply {
            text = hrDesc
            setTextColor(if (healthStatus == HealthConnectStatus.AVAILABLE_GRANTED) appTheme.success else appTheme.muted)
            textSize = 12f
            setPadding(0, dp(2), dp(10), 0)
        })
        hrRow.addView(hrCol)

        when (healthStatus) {
            HealthConnectStatus.AVAILABLE_GRANTED -> {
                hrRow.addView(TextView(this).apply {
                    text = "Готово ✓"
                    setTextColor(appTheme.success)
                    textSize = 12.5f
                    setTypeface(null, Typeface.BOLD)
                    background = roundedBg(appTheme.successSoft, 12)
                    setPadding(dp(11), dp(7), dp(11), dp(7))
                })
            }
            HealthConnectStatus.AVAILABLE_NEED_PERMISSION -> {
                hrRow.addView(TextView(this).apply {
                    text = "Подключить"
                    setTextColor(appTheme.onAccent)
                    textSize = 12.5f
                    setTypeface(null, Typeface.BOLD)
                    background = roundedBg(appTheme.accent, 12)
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                    setOnClickListener {
                        try {
                            healthPermLauncher.launch(HealthConnectManager.requiredPermissions)
                        } catch (_: Exception) {
                            Toast.makeText(this@MainActivity, "Открой Health Connect в настройках телефона", Toast.LENGTH_LONG).show()
                        }
                    }
                })
            }
            HealthConnectStatus.UPDATE_REQUIRED -> {
                hrRow.addView(TextView(this).apply {
                    text = "Обновить"
                    setTextColor(appTheme.text)
                    textSize = 12.5f
                    setTypeface(null, Typeface.BOLD)
                    background = roundedBg(appTheme.surfaceHi, 12)
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                    setOnClickListener {
                        runCatching { startActivity(HealthConnectManager.openInstallOrSettingsIntent()) }
                    }
                })
            }
            HealthConnectStatus.UNAVAILABLE -> {
                hrRow.addView(TextView(this).apply {
                    text = "Нет"
                    setTextColor(appTheme.muted)
                    textSize = 12f
                    background = roundedBg(appTheme.surfaceHi, 12)
                    setPadding(dp(11), dp(7), dp(11), dp(7))
                })
            }
        }
        trackCard.addView(hrRow)
        trackCard.addView(TextView(this).apply {
            text = "❓ Как синхронизировать пульс с Galaxy Watch / Samsung Health"
            setTextColor(appTheme.accent)
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(10), 0, dp(2))
            setOnClickListener { showWatchSetupHelpDialog() }
        })
        contentContainer.addView(trackCard)
    }

    private fun buildSoundCategoryBlock(cat: SleepSoundCategory, mix: SleepSoundMix): View {
        val vol = mix.volumeFor(cat)
        val active = vol > 0
        val selectedVariant = mix.variantFor(cat)

        val block = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedDrawable(
                fill = if (active) appTheme.accentSoft else appTheme.surfaceHi,
                radiusDp = 18,
                strokeColor = if (active) appTheme.accent else appTheme.stroke,
                strokeDp = 1
            )
            setPadding(dp(13), dp(12), dp(13), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleView = TextView(this).apply {
            text = "${cat.emoji}  ${cat.title}"
            setTextColor(if (active) appTheme.accent else appTheme.text)
            textSize = 14.5f
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                val m = SleepRepository.loadMix(this@MainActivity)
                m.setVolumeFor(cat, if (m.volumeFor(cat) > 0) 0 else 55)
                SleepRepository.saveMix(this@MainActivity, m)
                notifySleepSoundMixUpdated()
                renderActiveTab()
            }
        }
        val pctView = TextView(this).apply {
            text = if (active) "$vol%" else "Выкл"
            setTextColor(if (active) appTheme.accent else appTheme.muted)
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
        }
        header.addView(titleView)
        header.addView(pctView)
        block.addView(header)

        // 3 variant chips for this category
        val variantsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8); bottomMargin = dp(6) }
        }
        val variants = SleepSoundVariant.forCategory(cat)
        variants.forEachIndexed { idx, variant ->
            val vSel = variant == selectedVariant
            variantsRow.addView(TextView(this).apply {
                text = variant.title
                gravity = Gravity.CENTER
                textSize = 11.5f
                setTextColor(if (vSel) appTheme.onAccent else appTheme.text)
                setTypeface(null, if (vSel) Typeface.BOLD else Typeface.NORMAL)
                background = roundedBg(if (vSel) appTheme.accent else appTheme.surface, 10)
                setPadding(dp(4), dp(7), dp(4), dp(7))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < variants.lastIndex) marginEnd = dp(5)
                }
                setOnClickListener {
                    val m = SleepRepository.loadMix(this@MainActivity)
                    m.setVariantFor(cat, variant)
                    if (m.volumeFor(cat) == 0) m.setVolumeFor(cat, 55)
                    SleepRepository.saveMix(this@MainActivity, m)
                    notifySleepSoundMixUpdated()
                    renderActiveTab()
                }
            })
        }
        block.addView(variantsRow)

        // Volume SeekBar
        block.addView(styledSeekBar(appTheme, 100, vol) { newVol ->
            val m = SleepRepository.loadMix(this@MainActivity)
            m.setVolumeFor(cat, newVol)
            SleepRepository.saveMix(this@MainActivity, m)
            val nowOn = newVol > 0
            pctView.text = if (nowOn) "$newVol%" else "Выкл"
            pctView.setTextColor(if (nowOn) appTheme.accent else appTheme.muted)
            titleView.setTextColor(if (nowOn) appTheme.accent else appTheme.text)
            block.background = roundedDrawable(
                fill = if (nowOn) appTheme.accentSoft else appTheme.surfaceHi,
                radiusDp = 18,
                strokeColor = if (nowOn) appTheme.accent else appTheme.stroke,
                strokeDp = 1
            )
            notifySleepSoundMixUpdated()
            refreshSleepSoundBarOnly()
        })

        // Extra custom audio slot inside STREET card for real downloaded street recordings
        if (cat == SleepSoundCategory.STREET) {
            block.addView(createDivider(appTheme, 6))
            val hasCustom = mix.customAudioUri.isNotBlank()
            val customRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val customInfo = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            customInfo.addView(TextView(this).apply {
                text = if (hasCustom) "🎧  ${mix.customAudioName.ifBlank { "Своя запись улицы" }}" else "📁  Добавить реальную запись улицы"
                setTextColor(appTheme.text)
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
            })
            customInfo.addView(TextView(this).apply {
                text = if (hasCustom) "Микшируется вместе с остальными звуками" else "Загрузи MP3/WAV с телефона — будет играть в микшере"
                setTextColor(appTheme.muted)
                textSize = 11f
            })
            customRow.addView(customInfo)

            customRow.addView(TextView(this).apply {
                text = if (hasCustom) "Заменить" else "Выбрать"
                setTextColor(appTheme.accent)
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                background = roundedBg(appTheme.surface, 10)
                setPadding(dp(10), dp(7), dp(10), dp(7))
                setOnClickListener { customStreetAudioLauncher.launch(arrayOf("audio/*")) }
            })
            if (hasCustom) {
                customRow.addView(TextView(this).apply {
                    text = "✕"
                    setTextColor(appTheme.danger)
                    textSize = 13f
                    setTypeface(null, Typeface.BOLD)
                    background = roundedBg(appTheme.surface, 10)
                    setPadding(dp(9), dp(7), dp(9), dp(7))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginStart = dp(6) }
                    setOnClickListener {
                        val m = SleepRepository.loadMix(this@MainActivity)
                        m.customAudioUri = ""
                        m.customAudioName = ""
                        m.customVolume = 0
                        SleepRepository.saveMix(this@MainActivity, m)
                        notifySleepSoundMixUpdated()
                        renderActiveTab()
                    }
                })
            }
            block.addView(customRow)

            if (hasCustom) {
                if (SleepSoundService.customAudioError) {
                    block.addView(TextView(this).apply {
                        text = "⚠️ Файл недоступен (возможно, удалён с телефона). Нажми «Заменить»."
                        setTextColor(appTheme.danger)
                        textSize = 11.5f
                        setPadding(0, dp(6), 0, dp(2))
                    })
                }
                val cPct = TextView(this).apply {
                    text = "Громкость своей записи: ${mix.customVolume}%"
                    setTextColor(appTheme.muted)
                    textSize = 11.5f
                    setPadding(0, dp(6), 0, dp(2))
                }
                block.addView(cPct)
                block.addView(styledSeekBar(appTheme, 100, mix.customVolume) { newVol ->
                    val m = SleepRepository.loadMix(this@MainActivity)
                    m.customVolume = newVol
                    SleepRepository.saveMix(this@MainActivity, m)
                    cPct.text = "Громкость своей записи: $newVol%"
                    notifySleepSoundMixUpdated()
                    refreshSleepSoundBarOnly()
                })
            }
        }

        return block
    }

    private fun refreshSleepSoundBarOnly() {
        val statusV = sleepMixStatusView ?: return
        val playV = sleepPlayBtn ?: return
        val mix = SleepRepository.loadMix(this)
        if (SleepSoundService.isPlaying) {
            val end = SleepSoundService.timerEndMillis
            val tStr = if (end > System.currentTimeMillis()) {
                val mins = (((end - System.currentTimeMillis()) + 59_999L) / 60_000L).coerceAtLeast(1L)
                " · ещё $mins мин"
            } else {
                " · без таймера"
            }
            statusV.text = "Играет: ${mix.activeSummary()}$tStr"
            playV.text = "⏹ Стоп"
            playV.setTextColor(appTheme.onAccent)
            playV.background = roundedBg(appTheme.accent, 14)
        } else {
            statusV.text = mix.activeSummary()
            playV.text = "▶ Слушать"
            playV.setTextColor(appTheme.accent)
            playV.background = roundedBg(appTheme.accentSoft, 14)
        }
    }

    private fun notifySleepSoundMixUpdated() {
        if (SleepSoundService.isPlaying) {
            startService(Intent(this, SleepSoundService::class.java).apply {
                action = SleepSoundService.ACTION_UPDATE_MIX
            })
        }
    }

    // ==========================================================================
    // TAB 2: REPORTS (Sleep History + Snore Player + Smartwatch HR + Wake-Up Stats)
    // ==========================================================================
    private fun renderReportsTab() {
        // Sub-tab segmented switcher
        val segRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = roundedDrawable(appTheme.surface, 16, appTheme.stroke, 1)
            setPadding(dp(4), dp(4), dp(4), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(16) }
        }
        listOf(0 to "🌙  Отчёты сна", 1 to "⏰  Подъёмы").forEach { (idx, label) ->
            val sel = reportsSubTab == idx
            segRow.addView(TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                textSize = 13.5f
                setTextColor(if (sel) appTheme.onAccent else appTheme.muted)
                setTypeface(null, Typeface.BOLD)
                background = if (sel) roundedBg(appTheme.accent, 13) else null
                setPadding(dp(8), dp(10), dp(8), dp(10))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    if (reportsSubTab != idx) {
                        stopClipPlayback()
                        reportsSubTab = idx
                        renderActiveTab()
                    }
                }
            })
        }
        contentContainer.addView(segRow)

        if (reportsSubTab == 0) {
            renderSleepReportsSection()
        } else {
            renderWakeUpStatsSection()
        }
    }

    private fun renderSleepReportsSection() {
        val sessions = SleepRepository.loadSessions(this)
        if (sessions.isEmpty()) {
            val empty = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = roundedDrawable(appTheme.surface, 24, appTheme.stroke, 1)
                setPadding(dp(24), dp(36), dp(24), dp(36))
            }
            empty.addView(TextView(this).apply { text = "🌙"; textSize = 42f; gravity = Gravity.CENTER })
            empty.addView(TextView(this).apply {
                text = "Отчётов сна пока нет"
                setTextColor(appTheme.text)
                textSize = 16f
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(0, dp(10), 0, 0)
            })
            empty.addView(TextView(this).apply {
                text = "Открой вкладку «Сон» и нажми «Лечь спать». Утром здесь появятся оценка сна, записи храпа и график пульса с часов."
                setTextColor(appTheme.muted)
                textSize = 13f
                gravity = Gravity.CENTER
                setPadding(0, dp(6), 0, dp(16))
            })
            empty.addView(TextView(this).apply {
                text = "Перейти во вкладку «Сон»"
                gravity = Gravity.CENTER
                setTextColor(appTheme.onAccent)
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                background = roundedBg(appTheme.accent, 14)
                setPadding(dp(18), dp(11), dp(18), dp(11))
                setOnClickListener {
                    currentTab = TAB_SLEEP
                    renderBottomNav()
                    renderActiveTab()
                }
            })
            contentContainer.addView(empty)
            return
        }

        if (expandedSessionId == null || sessions.none { it.id == expandedSessionId }) {
            expandedSessionId = sessions.first().id
        }

        // Weekly summary strip (last 7 nights)
        val recent7 = sessions.take(7)
        val avgMin = recent7.map { it.durationMinutes() }.average().toLong()
        val avgScore = recent7.map { it.sleepScore }.average().toInt()
        val hrSessions = recent7.filter { it.hrAvg > 0 }
        val avgHr = if (hrSessions.isNotEmpty()) "${hrSessions.map { it.hrAvg }.average().toInt()}" else "—"

        val strip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }
        fun summaryBox(v: String, cap: String, addMargin: Boolean): View {
            return LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = roundedDrawable(appTheme.surface, 18, appTheme.stroke, 1)
                setPadding(dp(8), dp(12), dp(8), dp(12))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (addMargin) marginEnd = dp(8)
                }
                addView(TextView(this@MainActivity).apply {
                    text = v
                    setTextColor(appTheme.accent)
                    textSize = 17f
                    setTypeface(null, Typeface.BOLD)
                    gravity = Gravity.CENTER
                })
                addView(TextView(this@MainActivity).apply {
                    text = cap
                    setTextColor(appTheme.muted)
                    textSize = 11f
                    gravity = Gravity.CENTER
                    setPadding(0, dp(2), 0, 0)
                })
            }
        }
        strip.addView(summaryBox("${avgMin / 60}ч ${avgMin % 60}м", "Средний сон", true))
        strip.addView(summaryBox("$avgScore / 100", "Оценка", true))
        strip.addView(summaryBox("♥ $avgHr", "Средн. пульс", false))
        contentContainer.addView(strip)

        // 7-night sleep duration bar chart
        if (sessions.size >= 2) {
            val weekCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = roundedDrawable(appTheme.surface, 22, appTheme.stroke, 1)
                setPadding(dp(16), dp(14), dp(16), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(14) }
            }
            val wTop = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(6) }
            }
            wTop.addView(labelCaps("РЕЖИМ СНА · ПОСЛЕДНИЕ НОЧИ", appTheme.muted, 10f).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            wTop.addView(TextView(this).apply {
                text = "— цель 8ч"
                setTextColor(appTheme.success)
                textSize = 11f
                setTypeface(null, Typeface.BOLD)
            })
            weekCard.addView(wTop)
            weekCard.addView(WeeklySleepChartView(this, appTheme, sessions).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(120)
                )
            })
            contentContainer.addView(weekCard)
        }

        // Session cards
        for (session in sessions) {
            contentContainer.addView(buildSleepSessionCard(session, session.id == expandedSessionId))
        }
    }

    private fun buildSleepSessionCard(session: SleepSession, expanded: Boolean): View {
        val dateFmt = SimpleDateFormat("d MMMM, EE", Locale("ru"))
        val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedDrawable(
                appTheme.surface,
                24,
                if (expanded) appTheme.accent else appTheme.stroke,
                1
            )
            setPadding(dp(18), dp(16), dp(18), dp(16))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }

        // Header row (tap to expand/collapse)
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setOnClickListener {
                expandedSessionId = if (expanded) null else session.id
                renderActiveTab()
            }
        }
        val infoCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        infoCol.addView(TextView(this).apply {
            text = dateFmt.format(Date(session.startMillis)).replaceFirstChar { it.uppercase() }
            setTextColor(appTheme.text)
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
        })
        infoCol.addView(TextView(this).apply {
            text = "${timeFmt.format(Date(session.startMillis))} → ${timeFmt.format(Date(session.endMillis))}  ·  ${session.durationFormatted()}"
            setTextColor(appTheme.muted)
            textSize = 12.5f
            setPadding(0, dp(3), 0, 0)
        })
        topRow.addView(infoCol)

        val scoreColor = when {
            session.sleepScore >= 80 -> appTheme.success
            session.sleepScore >= 60 -> appTheme.warning
            else -> appTheme.danger
        }
        val scoreBg = when {
            session.sleepScore >= 80 -> appTheme.successSoft
            else -> appTheme.surfaceHi
        }
        topRow.addView(TextView(this).apply {
            text = "${session.sleepScore}"
            setTextColor(scoreColor)
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = roundedBg(scoreBg, 14)
            setPadding(dp(13), dp(7), dp(13), dp(7))
        })
        card.addView(topRow)

        if (!expanded) {
            val miniMeta = buildString {
                if (session.snoreCount > 0) append("Храп: ${session.snoreCount} фрагм.  ·  ")
                if (session.hrAvg > 0) append("Пульс: ${session.hrAvg} уд/мин  ·  ")
                append(session.soundMixSummary)
            }
            card.addView(TextView(this).apply {
                text = miniMeta
                setTextColor(appTheme.muted)
                textSize = 12f
                setPadding(0, dp(8), 0, 0)
            })
            return card
        }

        // Expanded details
        card.addView(createDivider(appTheme, 12))

        // Sound mix used + Snore summary
        card.addView(TextView(this).apply {
            text = "Звук на засыпание: ${session.soundMixSummary}"
            setTextColor(appTheme.muted)
            textSize = 12.5f
            setPadding(0, 0, 0, dp(10))
        })

        // Mood selector
        val moodRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }
        moodRow.addView(TextView(this).apply {
            text = "Самочувствие:"
            setTextColor(appTheme.muted)
            textSize = 12.5f
            setPadding(0, 0, dp(8), 0)
        })
        listOf(SleepMood.GREAT, SleepMood.OK, SleepMood.TIRED).forEachIndexed { idx, mood ->
            val sel = session.mood == mood
            moodRow.addView(TextView(this).apply {
                text = "${mood.emoji} ${mood.label}"
                gravity = Gravity.CENTER
                textSize = 11.5f
                setTextColor(if (sel) appTheme.onAccent else appTheme.text)
                setTypeface(null, if (sel) Typeface.BOLD else Typeface.NORMAL)
                background = roundedBg(if (sel) appTheme.accent else appTheme.surfaceHi, 11)
                setPadding(dp(8), dp(6), dp(8), dp(6))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < 2) marginEnd = dp(5)
                }
                setOnClickListener {
                    SleepRepository.updateSessionMood(this@MainActivity, session.id, mood)
                    renderActiveTab()
                }
            })
        }
        card.addView(moodRow)

        // Acoustic Night Chart
        card.addView(labelCaps("ШУМ И СПОКОЙСТВИЕ НОЧЬЮ", appTheme.muted, 10f).apply {
            setPadding(0, 0, 0, dp(6))
        })
        card.addView(NightActivityChartView(this, appTheme, session.buckets).apply {
            background = roundedBg(appTheme.surfaceHi, 16)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(86)
            ).apply { bottomMargin = dp(6) }
        })
        val calmPct = if (session.buckets.isNotEmpty()) {
            val quietCount = session.buckets.count { it.snoreSeconds == 0 && it.noiseLevel < 45 }
            ((quietCount * 100) / session.buckets.size).coerceIn(0, 100)
        } else {
            100
        }
        card.addView(TextView(this).apply {
            text = "Спокойный сон: $calmPct%  ·  Храп: ${session.snoreCount} фрагм. (${session.snoreTotalSeconds} сек)"
            setTextColor(appTheme.muted)
            textSize = 12f
            setPadding(0, 0, 0, dp(14))
        })

        // Smartwatch Heart Rate Block
        val hrHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        }
        hrHeader.addView(labelCaps("ПУЛЬС СО СМАРТ-ЧАСОВ", appTheme.muted, 10f).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        hrHeader.addView(TextView(this).apply {
            text = "↻ Обновить"
            setTextColor(appTheme.accent)
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            background = roundedBg(appTheme.accentSoft, 10)
            setPadding(dp(9), dp(4), dp(9), dp(4))
            setOnClickListener { syncHeartRateForSession(session) }
        })
        card.addView(hrHeader)

        if (session.heartRatePoints.isNotEmpty() && session.hrAvg > 0) {
            val hrStatsRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }
            listOf(
                "Мин ${session.hrMin}" to appTheme.success,
                "Средн ${session.hrAvg} уд/м" to appTheme.danger,
                "Макс ${session.hrMax}" to appTheme.warning
            ).forEachIndexed { idx, (txt, col) ->
                hrStatsRow.addView(TextView(this).apply {
                    text = txt
                    gravity = Gravity.CENTER
                    setTextColor(col)
                    textSize = 12f
                    setTypeface(null, Typeface.BOLD)
                    background = roundedBg(appTheme.surfaceHi, 10)
                    setPadding(dp(6), dp(6), dp(6), dp(6))
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (idx < 2) marginEnd = dp(6)
                    }
                })
            }
            card.addView(hrStatsRow)

            card.addView(HeartRateChartView(this, appTheme, session.heartRatePoints).apply {
                background = roundedBg(appTheme.surfaceHi, 16)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(98)
                ).apply { bottomMargin = dp(14) }
            })
        } else {
            card.addView(TextView(this).apply {
                text = "Нет данных пульса за эту ночь. Нажми «↻ Обновить» после того, как часы синхронизируются с Health Connect."
                setTextColor(appTheme.muted)
                textSize = 12f
                background = roundedBg(appTheme.surfaceHi, 13)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(14) }
            })
        }

        // Recorded Snore & Night Sound Clips
        if (session.clips.isNotEmpty()) {
            card.addView(labelCaps("ЗАПИСИ ХРАПА И ЗВУКОВ (${session.clips.size})", appTheme.muted, 10f).apply {
                setPadding(0, 0, 0, dp(8))
            })
            for (clip in session.clips) {
                val isPlaying = playingClipId == clip.id
                val clipRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = roundedBg(if (isPlaying) appTheme.accentSoft else appTheme.surfaceHi, 14)
                    setPadding(dp(10), dp(9), dp(10), dp(9))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(6) }
                }
                clipRow.addView(TextView(this).apply {
                    text = if (isPlaying) "⏹" else "▶"
                    gravity = Gravity.CENTER
                    setTextColor(if (isPlaying) appTheme.onAccent else appTheme.accent)
                    textSize = 13f
                    background = roundedBg(if (isPlaying) appTheme.accent else appTheme.surface, 11)
                    setPadding(dp(11), dp(7), dp(11), dp(7))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = dp(10) }
                    setOnClickListener {
                        if (isPlaying) {
                            stopClipPlayback()
                        } else {
                            playSleepClip(clip)
                        }
                        renderActiveTab()
                    }
                })

                val cInfo = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                val kind = if (clip.isSnore) "😴 Храп" else "🔊 Ночной звук"
                cInfo.addView(TextView(this).apply {
                    text = "${timeFmt.format(Date(clip.timestampMillis))}  ·  $kind"
                    setTextColor(appTheme.text)
                    textSize = 13.5f
                    setTypeface(null, Typeface.BOLD)
                })
                cInfo.addView(TextView(this).apply {
                    text = "${clip.durationSeconds} сек · громкость ${clip.peakLevel}%"
                    setTextColor(appTheme.muted)
                    textSize = 11.5f
                })
                clipRow.addView(cInfo)

                clipRow.addView(TextView(this).apply {
                    text = "✕"
                    setTextColor(appTheme.muted)
                    textSize = 13f
                    setPadding(dp(10), dp(6), dp(6), dp(6))
                    setOnClickListener {
                        if (playingClipId == clip.id) stopClipPlayback()
                        SleepRepository.deleteClip(this@MainActivity, session.id, clip.id)
                        renderActiveTab()
                    }
                })
                card.addView(clipRow)
            }
        }

        // Delete session button
        card.addView(TextView(this).apply {
            text = "Удалить отчёт за эту ночь"
            gravity = Gravity.CENTER
            setTextColor(appTheme.danger)
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(10), 0, dp(2))
            setOnClickListener {
                showDeleteSessionConfirmDialog(session)
            }
        })

        return card
    }

    private fun syncHeartRateForSession(session: SleepSession) {
        lifecycleScope.launch {
            val st = withContext(Dispatchers.IO) { HealthConnectManager.getStatus(this@MainActivity) }
            healthStatus = st
            if (st == HealthConnectStatus.AVAILABLE_NEED_PERMISSION) {
                runCatching { healthPermLauncher.launch(HealthConnectManager.requiredPermissions) }
                return@launch
            }
            if (st != HealthConnectStatus.AVAILABLE_GRANTED) {
                Toast.makeText(this@MainActivity, "Подключи Health Connect во вкладке «Сон»", Toast.LENGTH_LONG).show()
                return@launch
            }
            val pts = withContext(Dispatchers.IO) {
                HealthConnectManager.readHeartRate(this@MainActivity, session.startMillis, session.endMillis)
            }
            if (pts.isNotEmpty()) {
                SleepRepository.updateSessionHeartRate(this@MainActivity, session.id, pts)
                Toast.makeText(this@MainActivity, "Загружено ${pts.size} замеров пульса с часов", Toast.LENGTH_SHORT).show()
                renderActiveTab()
            } else {
                Toast.makeText(
                    this@MainActivity,
                    "За это время в Health Connect пульс не найден. Убедись, что Samsung Health синхронизирован.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun playSleepClip(clip: SleepClip) {
        stopClipPlayback()
        val f = File(clip.filePath)
        if (!f.exists()) {
            Toast.makeText(this, "Файл записи уже удалён", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            mp.setDataSource(f.absolutePath)
            mp.setOnCompletionListener {
                stopClipPlayback()
                runOnUiThread { if (currentTab == TAB_REPORTS) renderActiveTab() }
            }
            mp.prepare()
            mp.start()
            clipPlayer = mp
            playingClipId = clip.id
        } catch (_: Exception) {
            stopClipPlayback()
            Toast.makeText(this, "Не удалось воспроизвести запись", Toast.LENGTH_SHORT).show()
        }
    }

    private fun stopClipPlayback() {
        try {
            clipPlayer?.stop()
            clipPlayer?.release()
        } catch (_: Exception) {
        }
        clipPlayer = null
        playingClipId = null
    }

    private fun renderWakeUpStatsSection() {
        val stats = AlarmRepository.loadWakeUpStats(this)

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedDrawable(appTheme.surface, 24, appTheme.stroke, 1)
            setPadding(dp(18), dp(18), dp(18), dp(18))
        }
        card.addView(labelCaps("ДИСЦИПЛИНА ПОДЪЁМОВ", appTheme.accent, 10.5f))
        card.addView(TextView(this).apply {
            text = "Статистика будильника"
            setTextColor(appTheme.text)
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(3), 0, dp(14))
        })

        val metricsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        fun metricTile(value: String, caption: String, addMargin: Boolean): View {
            return LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = roundedBg(appTheme.surfaceHi, 16)
                setPadding(dp(8), dp(12), dp(8), dp(12))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (addMargin) marginEnd = dp(8)
                }
                addView(TextView(this@MainActivity).apply {
                    text = value
                    setTextColor(appTheme.accent)
                    textSize = 19f
                    setTypeface(null, Typeface.BOLD)
                    gravity = Gravity.CENTER
                })
                addView(TextView(this@MainActivity).apply {
                    text = caption
                    setTextColor(appTheme.muted)
                    textSize = 11f
                    gravity = Gravity.CENTER
                    setPadding(0, dp(3), 0, 0)
                })
            }
        }
        metricsRow.addView(metricTile("🔥 ${stats.currentStreak}", "Серия дней", true))
        metricsRow.addView(metricTile("🏆 ${stats.bestStreak}", "Рекорд", true))
        val avgTxt = if (stats.averageSolveSeconds > 0) "${stats.averageSolveSeconds}с" else "—"
        metricsRow.addView(metricTile("⚡ $avgTxt", "Средн. время", false))
        card.addView(metricsRow)

        card.addView(TextView(this).apply {
            text = "Всего побед над будильником: ${stats.totalWakeUps}"
            setTextColor(appTheme.muted)
            textSize = 13f
            setPadding(0, 0, 0, dp(10))
        })

        if (stats.recentRecords.isEmpty()) {
            card.addView(TextView(this).apply {
                text = "Здесь появятся твои реальные подъёмы (тестовые запуски не считаются)."
                setTextColor(appTheme.muted)
                textSize = 13f
                background = roundedBg(appTheme.surfaceHi, 14)
                setPadding(dp(14), dp(14), dp(14), dp(14))
            })
        } else {
            val fmt = SimpleDateFormat("dd MMM, HH:mm", Locale("ru"))
            for (rec in stats.recentRecords) {
                val rRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = roundedBg(appTheme.surfaceHi, 13)
                    setPadding(dp(12), dp(9), dp(12), dp(9))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(6) }
                }
                val left = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                left.addView(TextView(this).apply {
                    text = "${rec.missionType.emoji}  ${rec.label}"
                    setTextColor(appTheme.text)
                    textSize = 13.5f
                    setTypeface(null, Typeface.BOLD)
                })
                left.addView(TextView(this).apply {
                    text = fmt.format(Date(rec.timestampMillis))
                    setTextColor(appTheme.muted)
                    textSize = 11.5f
                })
                rRow.addView(left)
                rRow.addView(TextView(this).apply {
                    text = "${rec.solveSeconds} сек"
                    setTextColor(appTheme.accent)
                    textSize = 12.5f
                    setTypeface(null, Typeface.BOLD)
                })
                card.addView(rRow)
            }
        }
        contentContainer.addView(card)
    }

    // ==========================================================================
    // DIALOGS (Actions, Delete, Themes, Quick Nap)
    // ==========================================================================
    private fun showAlarmActionsDialog(item: AlarmItem) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        var dialogRef: android.app.Dialog? = null

        box.addView(labelCaps("ДЕЙСТВИЯ С БУДИЛЬНИКОМ", appTheme.accent, 10.5f))
        box.addView(TextView(this).apply {
            text = "${item.timeFormatted()}  ·  ${item.label.ifBlank { "Без названия" }}"
            setTextColor(appTheme.text)
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(4), 0, dp(12))
        })

        fun addAction(label: String, textColor: Int = appTheme.text, bgColor: Int = appTheme.surfaceHi, onClick: () -> Unit) {
            box.addView(TextView(this).apply {
                text = label
                setTextColor(textColor)
                textSize = 14.5f
                setTypeface(null, Typeface.BOLD)
                background = roundedBg(bgColor, 14)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
                setOnClickListener {
                    dialogRef?.dismiss()
                    onClick()
                }
            })
        }

        addAction("✏️  Редактировать") {
            startActivity(Intent(this, EditAlarmActivity::class.java).apply {
                putExtra(AlarmScheduler.EXTRA_ALARM_ID, item.id)
            })
        }
        addAction("🔔  Протестировать сейчас") {
            val svc = Intent(this, AlarmRingService::class.java).apply {
                action = AlarmRingService.ACTION_START
                putExtra(AlarmScheduler.EXTRA_ALARM_ID, item.id)
                putExtra(AlarmScheduler.EXTRA_IS_TEST, true)
            }
            ContextCompat.startForegroundService(this, svc)
        }
        if (item.enabled && item.repeatDays.isNotEmpty()) {
            if (item.isSkipActive()) {
                addAction("↩️  Отменить пропуск ближайшего", appTheme.accent, appTheme.accentSoft) {
                    item.skipNextUntilMillis = 0L
                    AlarmRepository.upsert(this, item)
                    AlarmScheduler.schedule(this, item)
                    Toast.makeText(this, "Пропуск отменён", Toast.LENGTH_SHORT).show()
                    renderActiveTab()
                }
            } else {
                addAction("⏭  Пропустить ближайший раз") {
                    val nextTrigger = AlarmScheduler.computeNextTriggerMillis(item, ignoreSkip = true)
                    if (nextTrigger != null) {
                        item.skipNextUntilMillis = nextTrigger + 60_000L
                        AlarmRepository.upsert(this, item)
                        val following = AlarmScheduler.schedule(this, item)
                        val msg = if (following != null) {
                            "Пропущен! Следующий: ${AlarmScheduler.formatShortDayAndTime(following)}"
                        } else {
                            "Ближайший звонок пропущен"
                        }
                        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                        renderActiveTab()
                    }
                }
            }
        }
        addAction("📋  Дублировать") {
            val copy = item.copy(
                id = AlarmRepository.allocateId(this),
                repeatDays = item.repeatDays.toMutableSet(),
                enabled = false,
                skipNextUntilMillis = 0L,
                autoDeleteAfterRing = false
            )
            AlarmRepository.upsert(this, copy)
            Toast.makeText(this, "Копия создана", Toast.LENGTH_SHORT).show()
            renderActiveTab()
        }
        addAction("🗑  Удалить будильник", appTheme.danger, appTheme.dangerSoft) {
            showDeleteConfirmDialog(item)
        }

        dialogRef = createStyledDialog(appTheme, box)
        dialogRef.show()
    }



    private fun showWatchSetupHelpDialog() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        var dialogRef: android.app.Dialog? = null

        box.addView(labelCaps("ИНСТРУКЦИЯ · СМАРТ-ЧАСЫ", appTheme.accent, 10.5f))
        box.addView(TextView(this).apply {
            text = "Как подтянуть пульс с часов"
            setTextColor(appTheme.text)
            textSize = 19f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(4), 0, dp(10))
        })
        box.addView(TextView(this).apply {
            text = "1. В приложении часов (например, Samsung Health) включи непрерывное измерение пульса или измерение во время сна.\n\n2. Там же открой Настройки → Health Connect → разреши запись данных «Пульс».\n\n3. В HardAlarm во вкладке «Сон» нажми «Подключить» и разреши чтение пульса. Утром после синхронизации часов с телефоном график появится в отчёте (или по кнопке «↻ Обновить»)."
            setTextColor(appTheme.muted)
            textSize = 13.5f
            setPadding(0, 0, 0, dp(16))
        })
        box.addView(TextView(this).apply {
            text = "Понятно"
            gravity = Gravity.CENTER
            setTextColor(appTheme.onAccent)
            textSize = 14.5f
            setTypeface(null, Typeface.BOLD)
            background = gradientDrawable(intArrayOf(appTheme.accent, appTheme.accentDeep), 14)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(46)
            )
            setOnClickListener { dialogRef?.dismiss() }
        })

        dialogRef = createStyledDialog(appTheme, box)
        dialogRef.show()
    }

    private fun showDeleteSessionConfirmDialog(session: SleepSession) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        var dialogRef: android.app.Dialog? = null

        box.addView(TextView(this).apply {
            text = "Удалить отчёт сна?"
            setTextColor(appTheme.text)
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
        })
        box.addView(TextView(this).apply {
            text = "Графики и все аудиозаписи храпа за эту ночь будут удалены безвозвратно."
            setTextColor(appTheme.muted)
            textSize = 13.5f
            setPadding(0, dp(6), 0, dp(16))
        })

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(TextView(this).apply {
            text = "Отмена"
            gravity = Gravity.CENTER
            setTextColor(appTheme.text)
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            background = roundedBg(appTheme.surfaceHi, 14)
            layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginEnd = dp(8) }
            setOnClickListener { dialogRef?.dismiss() }
        })
        row.addView(TextView(this).apply {
            text = "Удалить"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            background = roundedBg(appTheme.danger, 14)
            layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f)
            setOnClickListener {
                dialogRef?.dismiss()
                stopClipPlayback()
                SleepRepository.deleteSession(this@MainActivity, session.id)
                renderActiveTab()
            }
        })
        box.addView(row)

        dialogRef = createStyledDialog(appTheme, box)
        dialogRef.show()
    }

    private fun showDeleteConfirmDialog(item: AlarmItem) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        var dialogRef: android.app.Dialog? = null

        box.addView(TextView(this).apply {
            text = "Удалить будильник ${item.timeFormatted()}?"
            setTextColor(appTheme.text)
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
        })
        box.addView(TextView(this).apply {
            text = "Настройки задания и расписание для него будут удалены."
            setTextColor(appTheme.muted)
            textSize = 13.5f
            setPadding(0, dp(6), 0, dp(16))
        })

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(TextView(this).apply {
            text = "Отмена"
            gravity = Gravity.CENTER
            setTextColor(appTheme.text)
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            background = roundedBg(appTheme.surfaceHi, 14)
            layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginEnd = dp(8) }
            setOnClickListener { dialogRef?.dismiss() }
        })
        row.addView(TextView(this).apply {
            text = "Удалить"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            background = roundedBg(appTheme.danger, 14)
            layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f)
            setOnClickListener {
                dialogRef?.dismiss()
                AlarmScheduler.cancel(this@MainActivity, item.id)
                AlarmRepository.delete(this@MainActivity, item.id)
                renderActiveTab()
            }
        })
        box.addView(row)

        dialogRef = createStyledDialog(appTheme, box)
        dialogRef.show()
    }

    private fun showThemePickerDialog() {
        val scroll = ScrollView(this)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        var dialogRef: android.app.Dialog? = null

        box.addView(labelCaps("ОФОРМЛЕНИЕ", appTheme.accent, 10.5f))
        box.addView(TextView(this).apply {
            text = "Выбери тему"
            setTextColor(appTheme.text)
            textSize = 21f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(3), 0, dp(4))
        })
        box.addView(TextView(this).apply {
            text = "Палитра применится ко всем экранам, включая экран звонка."
            setTextColor(appTheme.muted)
            textSize = 12.5f
            setPadding(0, 0, 0, dp(14))
        })

        for (candidate in ThemeManager.themes) {
            val isSelected = candidate.id == appTheme.id
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = roundedDrawable(
                    fill = if (isSelected) appTheme.accentSoft else appTheme.surfaceHi,
                    radiusDp = 16,
                    strokeColor = if (isSelected) appTheme.accent else 0,
                    strokeDp = if (isSelected) 2 else 0
                )
                setPadding(dp(12), dp(11), dp(14), dp(11))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
                setOnClickListener {
                    dialogRef?.dismiss()
                    if (candidate.id != appTheme.id) {
                        ThemeManager.setTheme(this@MainActivity, candidate)
                        recreate()
                    }
                }
            }

            val swatchBox = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = roundedDrawable(candidate.bg, 12, candidate.stroke, 1)
                setPadding(dp(7), dp(7), dp(7), dp(7))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(12) }
            }
            swatchBox.addView(View(this).apply {
                background = circleDrawable(candidate.surface, candidate.stroke, 1)
                layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(4) }
            })
            swatchBox.addView(View(this).apply {
                background = circleDrawable(candidate.accent)
                layoutParams = LinearLayout.LayoutParams(dp(16), dp(16))
            })
            row.addView(swatchBox)

            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            info.addView(TextView(this).apply {
                text = candidate.name
                setTextColor(appTheme.text)
                textSize = 14.5f
                setTypeface(null, Typeface.BOLD)
            })
            info.addView(TextView(this).apply {
                val modeTag = if (candidate.isDark) "Тёмная" else "Светлая"
                text = "${candidate.subtitle} · $modeTag"
                setTextColor(appTheme.muted)
                textSize = 11.5f
            })
            row.addView(info)

            if (isSelected) {
                row.addView(TextView(this).apply {
                    text = "✓"
                    setTextColor(appTheme.accent)
                    textSize = 18f
                    setTypeface(null, Typeface.BOLD)
                })
            }
            box.addView(row)
        }

        scroll.addView(box)
        dialogRef = createStyledDialog(appTheme, scroll)
        dialogRef.show()
    }

    private fun showQuickNapDialog() {
        var selectedMinutes = 25
        var selectedMission = MissionType.SHAKE
        var dialogRef: android.app.Dialog? = null

        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(labelCaps("БЫСТРЫЙ ТАЙМЕР СНА", appTheme.accent, 10.5f))
        box.addView(TextView(this).apply {
            text = "Дневной сон"
            setTextColor(appTheme.text)
            textSize = 21f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(3), 0, dp(4))
        })

        val previewView = TextView(this).apply {
            setTextColor(appTheme.muted)
            textSize = 13f
            setPadding(0, 0, 0, dp(14))
        }
        box.addView(previewView)

        val durations = listOf(15 to "15 мин", 25 to "25 мин", 30 to "30 мин", 45 to "45 мин", 60 to "1 час", 90 to "1.5 ч")
        val durationGrid = GridLayout(this).apply {
            columnCount = 3
            rowCount = 2
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }
        val missionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(16) }
        }

        fun updatePreview() {
            val (h, m) = AlarmScheduler.computeTimeAfterMinutes(selectedMinutes)
            previewView.text = String.format(
                "Прозвонит в %02d:%02d и автоматически удалится после подъёма.",
                h, m
            )
        }

        fun renderNapChoices() {
            updatePreview()
            durationGrid.removeAllViews()
            for ((mins, label) in durations) {
                val sel = mins == selectedMinutes
                durationGrid.addView(TextView(this).apply {
                    text = label
                    gravity = Gravity.CENTER
                    textSize = 13.5f
                    setTextColor(if (sel) appTheme.onAccent else appTheme.text)
                    setTypeface(null, if (sel) Typeface.BOLD else Typeface.NORMAL)
                    background = roundedBg(if (sel) appTheme.accent else appTheme.surfaceHi, 13)
                    setPadding(dp(6), dp(11), dp(6), dp(11))
                    layoutParams = GridLayout.LayoutParams().apply {
                        width = 0
                        height = GridLayout.LayoutParams.WRAP_CONTENT
                        columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                        setMargins(dp(4), dp(4), dp(4), dp(4))
                    }
                    setOnClickListener {
                        selectedMinutes = mins
                        renderNapChoices()
                    }
                })
            }

            missionRow.removeAllViews()
            val napMissions = listOf(
                MissionType.SHAKE to "📱 Тряска",
                MissionType.ORDER to "🔢 Порядок",
                MissionType.MATH to "🧮 Матем."
            )
            napMissions.forEachIndexed { idx, (type, title) ->
                val sel = type == selectedMission
                missionRow.addView(TextView(this).apply {
                    text = title
                    gravity = Gravity.CENTER
                    textSize = 12.5f
                    setTextColor(if (sel) appTheme.accent else appTheme.muted)
                    setTypeface(null, if (sel) Typeface.BOLD else Typeface.NORMAL)
                    background = roundedDrawable(
                        fill = if (sel) appTheme.accentSoft else appTheme.surfaceHi,
                        radiusDp = 12,
                        strokeColor = if (sel) appTheme.accent else 0,
                        strokeDp = 1
                    )
                    setPadding(dp(6), dp(9), dp(6), dp(9))
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (idx < napMissions.lastIndex) marginEnd = dp(6)
                    }
                    setOnClickListener {
                        selectedMission = type
                        renderNapChoices()
                    }
                })
            }
        }

        box.addView(durationGrid)
        box.addView(TextView(this).apply {
            text = "Задание для пробуждения:"
            setTextColor(appTheme.muted)
            textSize = 12.5f
            setPadding(0, 0, 0, dp(8))
        })
        box.addView(missionRow)

        box.addView(TextView(this).apply {
            text = "Поставить дневной сон"
            gravity = Gravity.CENTER
            setTextColor(appTheme.onAccent)
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            background = gradientDrawable(intArrayOf(appTheme.accent, appTheme.accentDeep), 16)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(50)
            )
            setOnClickListener {
                val (h, m) = AlarmScheduler.computeTimeAfterMinutes(selectedMinutes)
                val count = when (selectedMission) {
                    MissionType.SHAKE -> 20
                    MissionType.ORDER -> 1
                    else -> 2
                }
                val napAlarm = AlarmItem(
                    id = AlarmRepository.allocateId(this@MainActivity),
                    hour = h,
                    minute = m,
                    enabled = true,
                    label = "Дневной сон ($selectedMinutes мин)",
                    repeatDays = mutableSetOf(),
                    missionType = selectedMission,
                    mathDifficulty = MathDifficulty.EASY,
                    missionCount = count,
                    memoryGridSize = 3,
                    ringtoneUri = BuiltInRingtone.MORNING_PIANO.toUriString(),
                    gradualVolume = true,
                    forcePhoneSpeaker = true,
                    autoDeleteAfterRing = true
                )
                AlarmRepository.upsert(this@MainActivity, napAlarm)
                val next = AlarmScheduler.schedule(this@MainActivity, napAlarm)
                dialogRef?.dismiss()
                if (next != null) {
                    Toast.makeText(
                        this@MainActivity,
                        "Дневной сон: звонок через ${AlarmScheduler.formatTimeUntil(next)}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                renderActiveTab()
            }
        })

        renderNapChoices()
        dialogRef = createStyledDialog(appTheme, box)
        dialogRef.show()
    }

    private fun resolveFileName(uri: Uri): String {
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) return c.getString(idx).substringBeforeLast('.')
                }
            }
        } catch (_: Exception) {
        }
        return "Своя запись улицы"
    }

    companion object {
        const val EXTRA_OPEN_TAB = "extra_open_tab"
        const val TAB_ALARMS = 0
        const val TAB_SLEEP = 1
        const val TAB_REPORTS = 2
    }
}
