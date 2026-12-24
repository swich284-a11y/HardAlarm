package com.hardalarm.app

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.NumberPicker
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class EditAlarmActivity : AppCompatActivity() {

    private lateinit var appTheme: AppTheme
    private lateinit var alarm: AlarmItem
    private var isNewAlarm: Boolean = false

    private lateinit var headerTimeView: TextView
    private lateinit var liveCountdownView: TextView
    private lateinit var hourPicker: NumberPicker
    private lateinit var minutePicker: NumberPicker
    private lateinit var labelInput: EditText
    private lateinit var daysRow: LinearLayout
    private lateinit var missionTypesGrid: GridLayout
    private lateinit var missionOptionsBox: LinearLayout
    private lateinit var ringtoneTextView: TextView
    private lateinit var volLabel: TextView
    private var forceVolSubtitleView: TextView? = null

    private var previewPlayer: MediaPlayer? = null
    private var previewingId: String? = null
    private var speakerTestBtn: TextView? = null
    private val previewHandler = Handler(Looper.getMainLooper())
    private val stopSpeakerTestRunnable = Runnable { stopPreview() }

    private val barcodeRegisterLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == RESULT_OK) {
            val code = res.data?.getStringExtra(BarcodeRegisterActivity.EXTRA_SCANNED_CODE).orEmpty()
            if (code.isNotBlank()) {
                alarm.barcodeValue = code
                renderMissionOptions()
                Toast.makeText(this, "Код сохранён: $code", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val ringtoneLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == RESULT_OK) {
            val uri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                res.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                res.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
            }
            if (uri != null) {
                alarm.ringtoneUri = uri.toString()
                updateRingtoneButtonText()
            }
        }
    }

    private val customAlarmFileLauncher = registerForActivityResult(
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
            alarm.ringtoneUri = uri.toString()
            updateRingtoneButtonText()
            Toast.makeText(this, "Своя мелодия выбрана", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        appTheme = ThemeManager.current(this)
        applyThemeSystemBars(appTheme)

        val editId = intent.getIntExtra(AlarmScheduler.EXTRA_ALARM_ID, -1)
        val existing = if (editId != -1) AlarmRepository.getById(this, editId) else null
        if (existing != null) {
            isNewAlarm = false
            alarm = existing.copy(repeatDays = existing.repeatDays.toMutableSet())
        } else {
            isNewAlarm = true
            alarm = newAlarmTemplate()
        }

        setContentView(buildUi())
        renderDays()
        renderMissionTypes()
        renderMissionOptions()
        updateRingtoneButtonText()
        updateTimePreview()
    }

    override fun onDestroy() {
        stopPreview()
        super.onDestroy()
    }

    private fun newAlarmTemplate(): AlarmItem {
        return AlarmItem(
            id = AlarmRepository.allocateId(this),
            hour = 7,
            minute = 0,
            enabled = true,
            ringtoneUri = BuiltInRingtone.WARM_MARIMBA.toUriString(),
            forcePhoneSpeaker = true
        )
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = roundedDrawable(appTheme.surface, 24, appTheme.stroke, 1)
        setPadding(dp(18), dp(16), dp(18), dp(16))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12) }
    }

    private fun sectionTitle(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(appTheme.text)
        textSize = 15.5f
        setTypeface(null, Typeface.BOLD)
        setPadding(0, 0, 0, dp(10))
    }

    private fun switchRow(
        label: String,
        subtitle: String,
        checked: Boolean,
        subtitleCapture: ((TextView) -> Unit)? = null,
        onChange: (Boolean) -> Unit
    ): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(7), 0, dp(7))
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(TextView(this).apply {
            text = label
            setTextColor(appTheme.text)
            textSize = 14.5f
            setTypeface(null, Typeface.BOLD)
        })
        if (subtitle.isNotBlank()) {
            val subView = TextView(this).apply {
                text = subtitle
                setTextColor(appTheme.muted)
                textSize = 12f
                setPadding(0, dp(2), dp(10), 0)
            }
            subtitleCapture?.invoke(subView)
            col.addView(subView)
        }
        row.addView(col)
        row.addView(styledSwitch(appTheme, checked, onChange))
        return row
    }

    private fun createThemedWheel(minVal: Int, maxVal: Int, initialVal: Int): NumberPicker {
        val themedCtx = ContextThemeWrapper(
            this,
            if (appTheme.isDark) R.style.Theme_HardAlarm_Dark else R.style.Theme_HardAlarm
        )
        return NumberPicker(themedCtx).apply {
            minValue = minVal
            maxValue = maxVal
            displayedValues = Array(maxVal - minVal + 1) { String.format("%02d", minVal + it) }
            value = initialVal.coerceIn(minVal, maxVal)
            wrapSelectorWheel = true
            descendantFocusability = NumberPicker.FOCUS_BLOCK_DESCENDANTS
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                textColor = appTheme.text
                textSize = spToPx(32f)
                selectionDividerHeight = 0
            }
            layoutParams = LinearLayout.LayoutParams(dp(92), dp(156))
        }
    }

    private fun buildUi(): View {
        val frame = FrameLayout(this)
        frame.addView(
            GlowBackground(this, appTheme),
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            setBackgroundColor(Color.TRANSPARENT)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.applySystemBarInsets(
            baseLeft = dp(20),
            baseTop = dp(16),
            baseRight = dp(20),
            baseBottom = dp(32),
            includeIme = true
        )

        // Top bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(16) }
        }
        topBar.addView(TextView(this).apply {
            text = "←"
            setTextColor(appTheme.text)
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = roundedDrawable(appTheme.surface, 14, appTheme.stroke, 1)
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(12) }
            setOnClickListener { finish() }
        })
        val topTitleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        topTitleCol.addView(labelCaps("НАСТРОЙКА БУДИЛЬНИКА", appTheme.accent, 10.5f))
        topTitleCol.addView(TextView(this).apply {
            text = if (isNewAlarm) "Новый будильник" else "Редактирование"
            setTextColor(appTheme.text)
            textSize = 21f
            setTypeface(null, Typeface.BOLD)
            includeFontPadding = false
        })
        topBar.addView(topTitleCol)

        headerTimeView = TextView(this).apply {
            text = alarm.timeFormatted()
            setTextColor(appTheme.accent)
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            background = roundedBg(appTheme.accentSoft, 14)
            setPadding(dp(12), dp(7), dp(12), dp(7))
        }
        topBar.addView(headerTimeView)
        root.addView(topBar)

        // Time card
        val timeCard = card()

        liveCountdownView = TextView(this).apply {
            text = ""
            setTextColor(appTheme.accent)
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = roundedBg(appTheme.accentSoft, 12)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(12)
            }
        }
        timeCard.addView(liveCountdownView)

        val wheelBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = roundedBg(appTheme.surfaceHi, 20)
            setPadding(dp(16), dp(6), dp(16), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        hourPicker = createThemedWheel(0, 23, alarm.hour).apply {
            setOnValueChangedListener { _, _, newVal ->
                alarm.hour = newVal
                updateTimePreview()
            }
        }
        minutePicker = createThemedWheel(0, 59, alarm.minute).apply {
            setOnValueChangedListener { _, _, newVal ->
                alarm.minute = newVal
                updateTimePreview()
            }
        }
        wheelBox.addView(hourPicker)
        wheelBox.addView(TextView(this).apply {
            text = ":"
            setTextColor(appTheme.accent)
            textSize = 36f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(10), 0, dp(10), dp(4))
        })
        wheelBox.addView(minutePicker)
        timeCard.addView(wheelBox)

        // Sleep cycle presets
        timeCard.addView(TextView(this).apply {
            text = "Циклы сна от сейчас (+15 мин на засыпание):"
            setTextColor(appTheme.muted)
            textSize = 11.5f
            setPadding(0, 0, 0, dp(6))
        })
        val cycleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }
        val cycles = listOf(
            (4 * 90 + 15) to "6 ч · 4 цикла",
            (5 * 90 + 15) to "7.5 ч · 5 циклов",
            (6 * 90 + 15) to "9 ч · 6 циклов"
        )
        cycles.forEachIndexed { idx, (mins, caption) ->
            cycleRow.addView(TextView(this).apply {
                text = caption
                gravity = Gravity.CENTER
                setTextColor(appTheme.text)
                textSize = 11.5f
                setTypeface(null, Typeface.BOLD)
                background = roundedDrawable(appTheme.surfaceHi, 11, appTheme.stroke, 1)
                setPadding(dp(4), dp(8), dp(4), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < cycles.lastIndex) marginEnd = dp(6)
                }
                setOnClickListener {
                    val (h, m) = AlarmScheduler.computeTimeAfterMinutes(mins)
                    alarm.hour = h
                    alarm.minute = m
                    hourPicker.value = h
                    minutePicker.value = m
                    updateTimePreview()
                }
            })
        }
        timeCard.addView(cycleRow)

        labelInput = EditText(this).apply {
            hint = "Название (например: В школу, Тренировка)"
            setText(alarm.label)
            setTextColor(appTheme.text)
            setHintTextColor(appTheme.muted)
            textSize = 14.5f
            background = roundedDrawable(appTheme.surfaceHi, 14, appTheme.stroke, 1)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        timeCard.addView(labelInput)
        root.addView(timeCard)

        // Repeat days card
        val daysCard = card()
        val daysHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        daysHeader.addView(TextView(this).apply {
            text = "Дни повтора"
            setTextColor(appTheme.text)
            textSize = 15.5f
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        fun dayQuickChip(label: String, days: Set<Int>) {
            daysHeader.addView(TextView(this).apply {
                text = label
                setTextColor(appTheme.accent)
                textSize = 11.5f
                setTypeface(null, Typeface.BOLD)
                background = roundedBg(appTheme.accentSoft, 9)
                setPadding(dp(8), dp(4), dp(8), dp(4))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = dp(5) }
                setOnClickListener {
                    alarm.repeatDays = days.toMutableSet()
                    renderDays()
                    updateTimePreview()
                }
            })
        }
        dayQuickChip("Будни", setOf(1, 2, 3, 4, 5))
        dayQuickChip("Все", setOf(1, 2, 3, 4, 5, 6, 7))
        dayQuickChip("Раз", emptySet())
        daysCard.addView(daysHeader)

        daysRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        daysCard.addView(daysRow)
        root.addView(daysCard)

        // Mission card
        val missionCard = card()
        missionCard.addView(sectionTitle("Задание для выключения"))
        missionTypesGrid = GridLayout(this).apply {
            columnCount = 2
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        missionCard.addView(missionTypesGrid)

        missionOptionsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(12), 0, 0)
        }
        missionCard.addView(missionOptionsBox)
        root.addView(missionCard)

        // Sound & Volume card
        val soundCard = card()
        soundCard.addView(sectionTitle("Звук, динамик и вибрация"))

        val ringtoneRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedDrawable(appTheme.surfaceHi, 14, appTheme.stroke, 1)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setOnClickListener { showMelodyPickerDialog() }
        }
        ringtoneTextView = TextView(this).apply {
            setTextColor(appTheme.text)
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        ringtoneRow.addView(ringtoneTextView)
        ringtoneRow.addView(TextView(this).apply {
            text = "Выбрать ›"
            setTextColor(appTheme.accent)
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
        })
        soundCard.addView(ringtoneRow)

        volLabel = TextView(this).apply {
            text = "Громкость будильника: ${alarm.volumePercent}%"
            setTextColor(appTheme.muted)
            textSize = 13f
            setPadding(0, dp(12), 0, dp(4))
        }
        soundCard.addView(volLabel)

        soundCard.addView(styledSeekBar(appTheme, 100, alarm.volumePercent) { p ->
            alarm.volumePercent = p.coerceAtLeast(20)
            volLabel.text = "Громкость будильника: ${alarm.volumePercent}%"
            forceVolSubtitleView?.text = "Постоянно удерживает звук на уровне ${alarm.volumePercent}%"
        })

        soundCard.addView(
            switchRow(
                "Только динамик телефона",
                "Утром звук пойдёт из телефона, а не на Bluetooth-колонку или наушники",
                alarm.forcePhoneSpeaker
            ) { alarm.forcePhoneSpeaker = it }
        )

        speakerTestBtn = TextView(this).apply {
            text = "🔊  Проверить динамик телефона (3 сек)"
            gravity = Gravity.CENTER
            setTextColor(appTheme.accent)
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            background = roundedDrawable(appTheme.accentSoft, 13, appTheme.accent, 1)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4); bottomMargin = dp(6) }
            setOnClickListener {
                if (previewingId == "__speaker_test__") {
                    stopPreview()
                } else {
                    startPhoneSpeakerTest()
                }
            }
        }
        soundCard.addView(speakerTestBtn)

        soundCard.addView(
            switchRow(
                "Плавное нарастание",
                "Мягко поднимает громкость с тихого до максимума за 30 сек",
                alarm.gradualVolume
            ) { alarm.gradualVolume = it }
        )
        soundCard.addView(
            switchRow("Вибрация", "Вибрировать во время звонка", alarm.vibrate) {
                alarm.vibrate = it
            }
        )
        root.addView(soundCard)

        // Hardcore Anti-Cheat card
        val cheatCard = card()
        cheatCard.addView(sectionTitle("Жесть-режим (Античит)"))
        cheatCard.addView(
            switchRow(
                "Блокировать громкость",
                "Постоянно удерживает звук на уровне ${alarm.volumePercent}%",
                alarm.forceMaxVolume,
                subtitleCapture = { forceVolSubtitleView = it }
            ) { alarm.forceMaxVolume = it }
        )
        cheatCard.addView(
            switchRow(
                "Нельзя свернуть и закрыть",
                "Возвращает экран задания и переживает перезагрузку",
                alarm.antiCheat
            ) { alarm.antiCheat = it }
        )
        cheatCard.addView(
            switchRow(
                "Проверка пробуждения",
                "Через 5 минут спросит, не уснул ли ты снова",
                alarm.wakeUpCheck
            ) { alarm.wakeUpCheck = it }
        )
        cheatCard.addView(TextView(this).apply {
            text = "🔌 Защита от выключения работает для всех будильников, если сервис HardAlarm включён в «Специальные возможности»."
            setTextColor(appTheme.muted)
            textSize = 11.5f
            background = roundedBg(appTheme.surfaceHi, 12)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        })
        root.addView(cheatCard)

        // Bottom action buttons
        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        }

        val testBtn = TextView(this).apply {
            text = "Тест сейчас"
            gravity = Gravity.CENTER
            setTextColor(appTheme.text)
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            background = roundedDrawable(appTheme.surface, 18, appTheme.stroke, 1)
            layoutParams = LinearLayout.LayoutParams(0, dp(54), 1f).apply {
                marginEnd = dp(10)
            }
            setOnClickListener {
                stopPreview()
                collectFields()
                AlarmRepository.upsert(this@EditAlarmActivity, alarm)
                val svc = Intent(this@EditAlarmActivity, AlarmRingService::class.java).apply {
                    action = AlarmRingService.ACTION_START
                    putExtra(AlarmScheduler.EXTRA_ALARM_ID, alarm.id)
                    putExtra(AlarmScheduler.EXTRA_IS_TEST, true)
                }
                ContextCompat.startForegroundService(this@EditAlarmActivity, svc)
            }
        }

        val saveBtn = TextView(this).apply {
            text = "Сохранить"
            gravity = Gravity.CENTER
            setTextColor(appTheme.onAccent)
            textSize = 15.5f
            setTypeface(null, Typeface.BOLD)
            background = gradientDrawable(intArrayOf(appTheme.accent, appTheme.accentDeep), 18)
            layoutParams = LinearLayout.LayoutParams(0, dp(54), 1.4f)
            elevation = dp(4).toFloat()
            setOnClickListener {
                stopPreview()
                collectFields()
                alarm.enabled = true
                alarm.skipNextUntilMillis = 0L
                alarm.autoDeleteAfterRing = false
                AlarmRepository.upsert(this@EditAlarmActivity, alarm)
                val next = AlarmScheduler.schedule(this@EditAlarmActivity, alarm)
                if (next != null) {
                    Toast.makeText(
                        this@EditAlarmActivity,
                        "Сработает через ${AlarmScheduler.formatTimeUntil(next)}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                finish()
            }
        }

        btnRow.addView(testBtn)
        btnRow.addView(saveBtn)
        root.addView(btnRow)

        scroll.addView(root)
        frame.addView(
            scroll,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        return frame
    }

    // ==================== BUILT-IN MELODY PICKER WITH PREVIEW ====================
    private fun showMelodyPickerDialog() {
        val scroll = ScrollView(this)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        var dialogRef: android.app.Dialog? = null

        fun renderList() {
            box.removeAllViews()
            box.addView(labelCaps("МЕЛОДИЯ БУДИЛЬНИКА", appTheme.accent, 10.5f))
            box.addView(TextView(this).apply {
                text = "Встроенные и свои мелодии"
                setTextColor(appTheme.text)
                textSize = 19.5f
                setTypeface(null, Typeface.BOLD)
                setPadding(0, dp(3), 0, dp(12))
            })

            fun addGroup(groupTitle: String, items: List<BuiltInRingtone>) {
                box.addView(labelCaps(groupTitle, appTheme.muted, 10.5f).apply {
                    setPadding(0, dp(4), 0, dp(8))
                })
                for (r in items) {
                    val uriStr = r.toUriString()
                    val isSel = alarm.ringtoneUri == uriStr
                    val isPlaying = previewingId == r.id

                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = roundedDrawable(
                            fill = if (isSel) appTheme.accentSoft else appTheme.surfaceHi,
                            radiusDp = 14,
                            strokeColor = if (isSel) appTheme.accent else 0,
                            strokeDp = if (isSel) 2 else 0
                        )
                        setPadding(dp(12), dp(10), dp(10), dp(10))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dp(7) }
                        setOnClickListener {
                            alarm.ringtoneUri = uriStr
                            updateRingtoneButtonText()
                            renderList()
                        }
                    }

                    row.addView(TextView(this).apply {
                        text = "${r.emoji}  ${r.title}"
                        setTextColor(if (isSel) appTheme.accent else appTheme.text)
                        textSize = 14f
                        setTypeface(null, if (isSel) Typeface.BOLD else Typeface.NORMAL)
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    })

                    row.addView(TextView(this).apply {
                        text = if (isPlaying) "⏹" else "▶"
                        gravity = Gravity.CENTER
                        setTextColor(if (isPlaying) appTheme.onAccent else appTheme.text)
                        textSize = 13f
                        background = roundedBg(if (isPlaying) appTheme.accent else appTheme.surface, 11)
                        setPadding(dp(12), dp(6), dp(12), dp(6))
                        setOnClickListener {
                            if (previewingId == r.id) {
                                stopPreview()
                            } else {
                                startPreview(r)
                            }
                            renderList()
                        }
                    })
                    box.addView(row)
                }
            }

            addGroup("ПРИЯТНЫЕ УТРЕННИЕ", BuiltInRingtone.entries.filter { it.isGentle })
            addGroup("БОДРЫЕ И ЖЁСТКИЕ", BuiltInRingtone.entries.filter { !it.isGentle })

            box.addView(createDivider(appTheme, 8))

            // System ringtone picker
            box.addView(TextView(this).apply {
                text = "📱  Выбрать системную мелодию телефона"
                setTextColor(appTheme.text)
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                background = roundedBg(appTheme.surfaceHi, 14)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
                setOnClickListener {
                    stopPreview()
                    dialogRef?.dismiss()
                    val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
                        putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
                        putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                        putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                    }
                    ringtoneLauncher.launch(intent)
                }
            })

            // Custom audio file picker
            box.addView(TextView(this).apply {
                text = "📁  Загрузить свой файл (MP3 / WAV / OGG)"
                setTextColor(appTheme.text)
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                background = roundedBg(appTheme.surfaceHi, 14)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
                setOnClickListener {
                    stopPreview()
                    dialogRef?.dismiss()
                    customAlarmFileLauncher.launch(arrayOf("audio/*"))
                }
            })

            box.addView(TextView(this).apply {
                text = "Готово"
                gravity = Gravity.CENTER
                setTextColor(appTheme.onAccent)
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                background = gradientDrawable(intArrayOf(appTheme.accent, appTheme.accentDeep), 15)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(48)
                )
                setOnClickListener {
                    stopPreview()
                    dialogRef?.dismiss()
                }
            })
        }

        renderList()
        scroll.addView(box)
        dialogRef = createStyledDialog(appTheme, scroll).apply {
            setOnDismissListener { stopPreview() }
        }
        dialogRef.show()
    }

    private fun startPreview(ringtone: BuiltInRingtone) {
        stopPreview()
        try {
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            mp.setDataSource(this, ringtone.toAndroidResourceUri(this))
            mp.isLooping = true
            mp.prepare()
            mp.start()
            previewPlayer = mp
            previewingId = ringtone.id
        } catch (_: Exception) {
            stopPreview()
        }
    }

    private fun startPhoneSpeakerTest() {
        stopPreview()
        try {
            val raw = alarm.ringtoneUri.trim()
            val builtIn = BuiltInRingtone.fromUriString(raw)
            val uri = when {
                builtIn != null -> builtIn.toAndroidResourceUri(this)
                raw.isNotBlank() -> Uri.parse(raw)
                else -> BuiltInRingtone.WARM_MARIMBA.toAndroidResourceUri(this)
            }
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            mp.setDataSource(this, uri)
            mp.isLooping = true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val speaker = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                    .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                if (speaker != null) {
                    mp.setPreferredDevice(speaker)
                }
            }
            mp.prepare()
            mp.setVolume(0.75f, 0.75f)
            mp.start()
            previewPlayer = mp
            previewingId = "__speaker_test__"
            speakerTestBtn?.text = "⏹  Играет через динамик телефона..."
            previewHandler.postDelayed(stopSpeakerTestRunnable, 3200L)
        } catch (_: Exception) {
            stopPreview()
            Toast.makeText(this, "Не удалось запустить проверку динамика", Toast.LENGTH_SHORT).show()
        }
    }

    private fun stopPreview() {
        previewHandler.removeCallbacks(stopSpeakerTestRunnable)
        try {
            previewPlayer?.stop()
            previewPlayer?.release()
        } catch (_: Exception) {
        }
        previewPlayer = null
        previewingId = null
        speakerTestBtn?.text = "🔊  Проверить динамик телефона (3 сек)"
    }

    private fun collectFields() {
        alarm.hour = hourPicker.value
        alarm.minute = minutePicker.value
        alarm.label = labelInput.text.toString().trim()
    }

    private fun updateTimePreview() {
        headerTimeView.text = alarm.timeFormatted()
        val nextMs = AlarmScheduler.computeNextTriggerMillis(alarm, ignoreSkip = true)
        liveCountdownView.text = if (nextMs != null) {
            "Прозвонит через ${AlarmScheduler.formatTimeUntil(nextMs)}  ·  ${alarm.daysSummary()}"
        } else {
            alarm.daysSummary()
        }
    }

    private fun renderDays() {
        daysRow.removeAllViews()
        val labels = listOf(1 to "Пн", 2 to "Вт", 3 to "Ср", 4 to "Чт", 5 to "Пт", 6 to "Сб", 7 to "Вс")
        labels.forEachIndexed { idx, (day, name) ->
            val selected = alarm.repeatDays.contains(day)
            val tv = TextView(this).apply {
                text = name
                gravity = Gravity.CENTER
                textSize = 13f
                setTextColor(if (selected) appTheme.onAccent else appTheme.muted)
                setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
                background = roundedBg(if (selected) appTheme.accent else appTheme.surfaceHi, 11)
                setPadding(0, dp(10), 0, dp(10))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < labels.lastIndex) marginEnd = dp(5)
                }
                setOnClickListener {
                    if (alarm.repeatDays.contains(day)) {
                        alarm.repeatDays.remove(day)
                    } else {
                        alarm.repeatDays.add(day)
                    }
                    renderDays()
                    updateTimePreview()
                }
            }
            daysRow.addView(tv)
        }
    }

    private fun renderMissionTypes() {
        missionTypesGrid.removeAllViews()
        for (type in MissionType.entries) {
            val selected = alarm.missionType == type
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = roundedDrawable(
                    fill = if (selected) appTheme.accentSoft else appTheme.surfaceHi,
                    radiusDp = 14,
                    strokeColor = if (selected) appTheme.accent else 0,
                    strokeDp = if (selected) 2 else 0
                )
                setPadding(dp(11), dp(11), dp(10), dp(11))
                layoutParams = GridLayout.LayoutParams().apply {
                    width = 0
                    height = GridLayout.LayoutParams.WRAP_CONTENT
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                    setMargins(dp(4), dp(4), dp(4), dp(4))
                }
                setOnClickListener {
                    alarm.missionType = type
                    alarm.missionCount = when (type) {
                        MissionType.MATH -> 3
                        MissionType.ORDER -> 2
                        MissionType.SHAKE -> 35
                        MissionType.MEMORY -> 3
                        MissionType.TYPING -> 2
                        MissionType.BARCODE -> 1
                    }
                    renderMissionTypes()
                    renderMissionOptions()
                }
            }
            tile.addView(TextView(this).apply {
                text = type.emoji
                textSize = 17f
                setPadding(0, 0, dp(7), 0)
            })
            tile.addView(TextView(this).apply {
                text = type.title
                textSize = 12.5f
                setTextColor(if (selected) appTheme.accent else appTheme.text)
                setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
                maxLines = 2
            })
            missionTypesGrid.addView(tile)
        }
    }

    private fun renderMissionOptions() {
        missionOptionsBox.removeAllViews()

        when (alarm.missionType) {
            MissionType.MATH -> {
                missionOptionsBox.addView(TextView(this).apply {
                    text = "Сложность примеров:"
                    setTextColor(appTheme.muted)
                    textSize = 12.5f
                    setPadding(0, 0, 0, dp(7))
                })

                val diffRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                MathDifficulty.entries.forEachIndexed { idx, d ->
                    val sel = alarm.mathDifficulty == d
                    val chip = TextView(this).apply {
                        text = d.title
                        gravity = Gravity.CENTER
                        textSize = 12f
                        setTextColor(if (sel) appTheme.onAccent else appTheme.muted)
                        setTypeface(null, if (sel) Typeface.BOLD else Typeface.NORMAL)
                        background = roundedBg(if (sel) appTheme.accent else appTheme.surfaceHi, 11)
                        setPadding(dp(4), dp(9), dp(4), dp(9))
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (idx < MathDifficulty.entries.lastIndex) marginEnd = dp(5)
                        }
                        setOnClickListener {
                            alarm.mathDifficulty = d
                            renderMissionOptions()
                        }
                    }
                    diffRow.addView(chip)
                }
                missionOptionsBox.addView(diffRow)

                missionOptionsBox.addView(TextView(this).apply {
                    text = "Пример: ${alarm.mathDifficulty.example}"
                    setTextColor(appTheme.muted)
                    textSize = 12f
                    setPadding(0, dp(7), 0, dp(8))
                })

                missionOptionsBox.addView(counterControl("Количество примеров", 1, 10, 1))
                missionOptionsBox.addView(
                    switchRow("Штраф за ошибку", "+1 дополнительный пример за неверный ответ", alarm.mathPenalty) {
                        alarm.mathPenalty = it
                    }
                )
            }

            MissionType.ORDER -> {
                missionOptionsBox.addView(TextView(this).apply {
                    text = "Нажимай числа по порядку от 1 до конца (таблица Шульте):"
                    setTextColor(appTheme.muted)
                    textSize = 12.5f
                    setPadding(0, 0, 0, dp(8))
                })
                missionOptionsBox.addView(gridSizeSelector("3×3 (1–9)", "4×4 (1–16)"))
                missionOptionsBox.addView(counterControl("Количество раундов", 1, 5, 1))
            }

            MissionType.BARCODE -> {
                val status = TextView(this).apply {
                    text = if (alarm.barcodeValue.isNotBlank()) {
                        "Привязанный код: ${alarm.barcodeValue}"
                    } else {
                        "Код не привязан — подойдёт любой штрих-код или QR"
                    }
                    setTextColor(appTheme.text)
                    textSize = 13f
                    background = roundedBg(appTheme.surfaceHi, 12)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(8) }
                }
                missionOptionsBox.addView(status)

                val scanBtn = TextView(this).apply {
                    text = "📷  Отсканировать предмет (пасту, шампунь и т.д.)"
                    gravity = Gravity.CENTER
                    setTextColor(appTheme.onAccent)
                    textSize = 13.5f
                    setTypeface(null, Typeface.BOLD)
                    background = roundedBg(appTheme.accent, 14)
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                    setOnClickListener {
                        barcodeRegisterLauncher.launch(
                            Intent(this@EditAlarmActivity, BarcodeRegisterActivity::class.java)
                        )
                    }
                }
                missionOptionsBox.addView(scanBtn)

                if (alarm.barcodeValue.isNotBlank()) {
                    missionOptionsBox.addView(TextView(this).apply {
                        text = "Сбросить привязанный код"
                        gravity = Gravity.CENTER
                        setTextColor(appTheme.muted)
                        textSize = 12.5f
                        setPadding(0, dp(9), 0, dp(2))
                        setOnClickListener {
                            alarm.barcodeValue = ""
                            renderMissionOptions()
                        }
                    })
                }
            }

            MissionType.MEMORY -> {
                missionOptionsBox.addView(gridSizeSelector("Поле 3×3", "Поле 4×4 (сложнее)"))
                missionOptionsBox.addView(counterControl("Количество раундов", 1, 6, 1))
            }

            MissionType.SHAKE -> {
                missionOptionsBox.addView(counterControl("Количество встряхиваний", 15, 120, 5))
            }

            MissionType.TYPING -> {
                missionOptionsBox.addView(counterControl("Количество фраз", 1, 5, 1))
            }
        }
    }

    private fun gridSizeSelector(label3: String, label4: String): View {
        val sizeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(8))
        }
        listOf(3 to label3, 4 to label4).forEachIndexed { idx, (sz, label) ->
            val sel = alarm.memoryGridSize == sz
            sizeRow.addView(TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                textSize = 13f
                setTextColor(if (sel) appTheme.onAccent else appTheme.muted)
                setTypeface(null, if (sel) Typeface.BOLD else Typeface.NORMAL)
                background = roundedBg(if (sel) appTheme.accent else appTheme.surfaceHi, 11)
                setPadding(dp(8), dp(10), dp(8), dp(10))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx == 0) marginEnd = dp(6)
                }
                setOnClickListener {
                    alarm.memoryGridSize = sz
                    renderMissionOptions()
                }
            })
        }
        return sizeRow
    }

    private fun counterControl(title: String, min: Int, max: Int, step: Int): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        row.addView(TextView(this).apply {
            text = title
            setTextColor(appTheme.text)
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(TextView(this).apply {
            text = "−"
            gravity = Gravity.CENTER
            setTextColor(appTheme.text)
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            background = roundedDrawable(appTheme.surfaceHi, 11, appTheme.stroke, 1)
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(38))
            setOnClickListener {
                alarm.missionCount = (alarm.missionCount - step).coerceAtLeast(min)
                renderMissionOptions()
            }
        })
        row.addView(TextView(this).apply {
            text = "${alarm.missionCount}"
            setTextColor(appTheme.text)
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(48), LinearLayout.LayoutParams.WRAP_CONTENT)
        })
        row.addView(TextView(this).apply {
            text = "+"
            gravity = Gravity.CENTER
            setTextColor(appTheme.text)
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            background = roundedDrawable(appTheme.surfaceHi, 11, appTheme.stroke, 1)
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(38))
            setOnClickListener {
                alarm.missionCount = (alarm.missionCount + step).coerceAtMost(max)
                renderMissionOptions()
            }
        })
        return row
    }

    private fun resolveDisplayName(uri: Uri): String {
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) return c.getString(idx).substringBeforeLast('.')
                }
            }
        } catch (_: Exception) {
        }
        return try {
            RingtoneManager.getRingtone(this, uri)?.getTitle(this) ?: "Своя мелодия"
        } catch (_: Exception) {
            "Своя мелодия"
        }
    }

    private fun updateRingtoneButtonText() {
        val raw = alarm.ringtoneUri.trim()
        val builtIn = BuiltInRingtone.fromUriString(raw)
        val title = when {
            builtIn != null -> "${builtIn.emoji}  ${builtIn.title}"
            raw.isNotBlank() -> "🎵  ${resolveDisplayName(Uri.parse(raw))}"
            else -> "🪵  ${BuiltInRingtone.WARM_MARIMBA.title}"
        }
        ringtoneTextView.text = title
    }
}
