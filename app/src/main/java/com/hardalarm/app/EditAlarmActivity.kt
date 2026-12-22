package com.hardalarm.app

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.TimePicker
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat

class EditAlarmActivity : AppCompatActivity() {

    private lateinit var alarm: AlarmItem
    private lateinit var timePicker: TimePicker
    private lateinit var labelInput: EditText
    private lateinit var daysRow: LinearLayout
    private lateinit var missionTypesBox: LinearLayout
    private lateinit var missionOptionsBox: LinearLayout
    private lateinit var ringtoneBtn: Button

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
            alarm.ringtoneUri = uri?.toString().orEmpty()
            updateRingtoneButtonText()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val editId = intent.getIntExtra(AlarmScheduler.EXTRA_ALARM_ID, -1)
        alarm = if (editId != -1) {
            AlarmRepository.getById(this, editId)?.copy(
                repeatDays = AlarmRepository.getById(this, editId)!!.repeatDays.toMutableSet()
            ) ?: newAlarmTemplate()
        } else {
            newAlarmTemplate()
        }

        setContentView(buildUi())
        renderDays()
        renderMissionTypes()
        renderMissionOptions()
        updateRingtoneButtonText()
    }

    private fun newAlarmTemplate(): AlarmItem {
        return AlarmItem(
            id = AlarmRepository.allocateId(this),
            hour = 7,
            minute = 0,
            enabled = true
        )
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun roundedBg(fill: Int, radius: Int = 14, stroke: Int = 0): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radius).toFloat()
            setColor(fill)
            if (stroke != 0) setStroke(dp(1), stroke)
        }
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = roundedDrawable(Palette.surface, 24, Palette.stroke, 1)
        setPadding(dp(16), dp(16), dp(16), dp(16))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12) }
    }

    private fun sectionTitle(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(Color.WHITE)
        textSize = 15f
        setTypeface(null, Typeface.BOLD)
        setPadding(0, 0, 0, dp(8))
    }

    private fun switchRow(label: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit): View {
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
            text = label
            setTextColor(Color.WHITE)
            textSize = 14f
        })
        if (subtitle.isNotBlank()) {
            col.addView(TextView(this).apply {
                text = subtitle
                setTextColor(Palette.muted)
                textSize = 12f
            })
        }
        val sw = SwitchCompat(this).apply {
            isChecked = checked
            setOnCheckedChangeListener { _, isChecked -> onChange(isChecked) }
        }
        row.addView(col)
        row.addView(sw)
        return row
    }

    private fun buildUi(): View {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Palette.bg)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(32))
        }

        root.addView(labelCaps("НАСТРОЙКА БУДИЛЬНИКА", Palette.accent, 11f))
        root.addView(TextView(this).apply {
            text = alarm.timeFormatted()
            setTextColor(Palette.text)
            textSize = 30f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(4), 0, dp(16))
            includeFontPadding = false
        })

        // Time card
        val timeCard = card()
        timePicker = TimePicker(this).apply {
            setIs24HourView(true)
            hour = alarm.hour
            minute = alarm.minute
        }
        timeCard.addView(timePicker)

        labelInput = EditText(this).apply {
            hint = "Название (например: В школу)"
            setText(alarm.label)
            setTextColor(Color.WHITE)
            setHintTextColor(Palette.muted)
            background = roundedBg(Palette.surfaceHi, 12)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        timeCard.addView(labelInput)
        root.addView(timeCard)

        // Repeat days card
        val daysCard = card()
        daysCard.addView(sectionTitle("Дни повтора"))
        daysRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        daysCard.addView(daysRow)
        root.addView(daysCard)

        // Mission card
        val missionCard = card()
        missionCard.addView(sectionTitle("Задание для выключения"))
        missionTypesBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        missionCard.addView(missionTypesBox)

        missionOptionsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        missionCard.addView(missionOptionsBox)
        root.addView(missionCard)

        // Sound & Volume card
        val soundCard = card()
        soundCard.addView(sectionTitle("Звук и вибрация"))

        ringtoneBtn = Button(this).apply {
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = roundedBg(Palette.surfaceHi, 12)
            setOnClickListener {
                val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
                    putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
                    putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                    putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                    if (alarm.ringtoneUri.isNotBlank()) {
                        putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, Uri.parse(alarm.ringtoneUri))
                    }
                }
                ringtoneLauncher.launch(intent)
            }
        }
        soundCard.addView(ringtoneBtn)

        val volLabel = TextView(this).apply {
            text = "Громкость будильника: ${alarm.volumePercent}%"
            setTextColor(Palette.muted)
            textSize = 13f
            setPadding(0, dp(10), 0, dp(4))
        }
        soundCard.addView(volLabel)

        val seekBar = SeekBar(this).apply {
            max = 100
            progress = alarm.volumePercent
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    alarm.volumePercent = p.coerceAtLeast(20)
                    volLabel.text = "Громкость будильника: ${alarm.volumePercent}%"
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        soundCard.addView(seekBar)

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
                "Каждую секунду возвращает звук обратно на ${alarm.volumePercent}%",
                alarm.forceMaxVolume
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
                "Через 5 минут спросит, не уснул ли ты снова (как в Alarmy Pro)",
                alarm.wakeUpCheck
            ) { alarm.wakeUpCheck = it }
        )
        cheatCard.addView(TextView(this).apply {
            text = "🔌 Защита от выключения работает для всех будильников: пока идёт звонок, приложение перехватывает кнопку питания и закрывает меню выключения (если включено в «Настройки → Специальные возможности → HardAlarm»)."
            setTextColor(Palette.muted)
            textSize = 11.5f
            setPadding(0, dp(8), 0, 0)
        })
        root.addView(cheatCard)

        // Action buttons
        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        val testBtn = Button(this).apply {
            text = "Тест сейчас"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = roundedBg(Palette.surfaceHi, 16, Palette.stroke)
            layoutParams = LinearLayout.LayoutParams(0, dp(54), 1f).apply {
                marginEnd = dp(8)
            }
            setOnClickListener {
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

        val saveBtn = Button(this).apply {
            text = "Сохранить"
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            background = gradientDrawable(intArrayOf(Palette.accent, Palette.accentDeep), 16)
            layoutParams = LinearLayout.LayoutParams(0, dp(54), 1.4f)
            setOnClickListener {
                collectFields()
                alarm.enabled = true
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
        return scroll
    }

    private fun collectFields() {
        alarm.hour = timePicker.hour
        alarm.minute = timePicker.minute
        alarm.label = labelInput.text.toString().trim()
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
                setTextColor(if (selected) Color.WHITE else Palette.muted)
                setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
                background = roundedBg(if (selected) Palette.accent else Palette.surfaceHi, 10)
                setPadding(0, dp(9), 0, dp(9))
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
                }
            }
            daysRow.addView(tv)
        }
    }

    private fun renderMissionTypes() {
        missionTypesBox.removeAllViews()
        for (type in MissionType.entries) {
            val selected = alarm.missionType == type
            val row = TextView(this).apply {
                text = "${type.emoji}  ${type.title}"
                textSize = 14f
                setTextColor(if (selected) Color.WHITE else Palette.text)
                setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
                background = roundedBg(
                    fill = if (selected) Palette.surfaceHi else Palette.surfaceHi,
                    radius = 12,
                    stroke = if (selected) Palette.accent else 0
                )
                setPadding(dp(12), dp(11), dp(12), dp(11))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(6) }
                setOnClickListener {
                    alarm.missionType = type
                    // Set sensible default counts when switching type
                    alarm.missionCount = when (type) {
                        MissionType.MATH -> 3
                        MissionType.SHAKE -> 35
                        MissionType.MEMORY -> 3
                        MissionType.TYPING -> 2
                        MissionType.BARCODE -> 1
                    }
                    renderMissionTypes()
                    renderMissionOptions()
                }
            }
            missionTypesBox.addView(row)
        }
    }

    private fun renderMissionOptions() {
        missionOptionsBox.removeAllViews()

        when (alarm.missionType) {
            MissionType.MATH -> {
                missionOptionsBox.addView(TextView(this).apply {
                    text = "Сложность примеров:"
                    setTextColor(Palette.muted)
                    textSize = 13f
                    setPadding(0, 0, 0, dp(6))
                })

                val diffRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                MathDifficulty.entries.forEachIndexed { idx, d ->
                    val sel = alarm.mathDifficulty == d
                    val chip = TextView(this).apply {
                        text = d.title
                        gravity = Gravity.CENTER
                        textSize = 12f
                        setTextColor(if (sel) Color.WHITE else Palette.muted)
                        setTypeface(null, if (sel) Typeface.BOLD else Typeface.NORMAL)
                        background = roundedBg(if (sel) Palette.accent else Palette.surfaceHi, 10)
                        setPadding(dp(4), dp(8), dp(4), dp(8))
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
                    setTextColor(Palette.muted)
                    textSize = 12f
                    setPadding(0, dp(6), 0, dp(8))
                })

                missionOptionsBox.addView(counterControl("Количество примеров", 1, 10, 1))
                missionOptionsBox.addView(
                    switchRow("Штраф за ошибку", "+1 дополнительный пример за неверный ответ", alarm.mathPenalty) {
                        alarm.mathPenalty = it
                    }
                )
            }

            MissionType.BARCODE -> {
                val status = TextView(this).apply {
                    text = if (alarm.barcodeValue.isNotBlank()) {
                        "Привязанный код: ${alarm.barcodeValue}"
                    } else {
                        "Код ещё не привязан — сработает любой штрих-код или QR"
                    }
                    setTextColor(Palette.text)
                    textSize = 13f
                    setPadding(0, 0, 0, dp(8))
                }
                missionOptionsBox.addView(status)

                val scanBtn = Button(this).apply {
                    text = "📷 Отсканировать предмет (пасту, шампунь и т.д.)"
                    isAllCaps = false
                    setTextColor(Color.WHITE)
                    background = roundedBg(Palette.accent, 12)
                    setOnClickListener {
                        barcodeRegisterLauncher.launch(
                            Intent(this@EditAlarmActivity, BarcodeRegisterActivity::class.java)
                        )
                    }
                }
                missionOptionsBox.addView(scanBtn)
            }

            MissionType.MEMORY -> {
                val sizeRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, 0, 0, dp(8))
                }
                listOf(3 to "Поле 3×3", 4 to "Поле 4×4 (сложнее)").forEachIndexed { idx, (sz, label) ->
                    val sel = alarm.memoryGridSize == sz
                    val btn = TextView(this).apply {
                        text = label
                        gravity = Gravity.CENTER
                        textSize = 13f
                        setTextColor(if (sel) Color.WHITE else Palette.muted)
                        background = roundedBg(if (sel) Palette.accent else Palette.surfaceHi, 10)
                        setPadding(dp(8), dp(9), dp(8), dp(9))
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (idx == 0) marginEnd = dp(6)
                        }
                        setOnClickListener {
                            alarm.memoryGridSize = sz
                            renderMissionOptions()
                        }
                    }
                    sizeRow.addView(btn)
                }
                missionOptionsBox.addView(sizeRow)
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

    private fun counterControl(title: String, min: Int, max: Int, step: Int): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        val label = TextView(this).apply {
            text = title
            setTextColor(Color.WHITE)
            textSize = 14f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val minus = Button(this).apply {
            text = "−"
            setTextColor(Color.WHITE)
            background = roundedBg(Palette.surfaceHi, 10)
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(38))
            setOnClickListener {
                alarm.missionCount = (alarm.missionCount - step).coerceAtLeast(min)
                renderMissionOptions()
            }
        }
        val value = TextView(this).apply {
            text = "${alarm.missionCount}"
            setTextColor(Color.WHITE)
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(48), LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val plus = Button(this).apply {
            text = "+"
            setTextColor(Color.WHITE)
            background = roundedBg(Palette.surfaceHi, 10)
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(38))
            setOnClickListener {
                alarm.missionCount = (alarm.missionCount + step).coerceAtMost(max)
                renderMissionOptions()
            }
        }
        row.addView(label)
        row.addView(minus)
        row.addView(value)
        row.addView(plus)
        return row
    }

    private fun updateRingtoneButtonText() {
        val title = if (alarm.ringtoneUri.isNotBlank()) {
            try {
                RingtoneManager.getRingtone(this, Uri.parse(alarm.ringtoneUri))?.getTitle(this)
                    ?: "Выбранная мелодия"
            } catch (_: Exception) {
                "Выбранная мелодия"
            }
        } else {
            "Стандартный громкий сигнал"
        }
        ringtoneBtn.text = "🔔 Мелодия: $title"
    }
}
