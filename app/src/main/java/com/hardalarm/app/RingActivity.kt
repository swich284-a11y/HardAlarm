package com.hardalarm.app

import android.Manifest
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.sqrt

class RingActivity : AppCompatActivity(), SensorEventListener {

    private lateinit var alarm: AlarmItem
    private var isTest: Boolean = false
    private var solved: Boolean = false

    private lateinit var missionContainer: LinearLayout
    private lateinit var progressText: TextView
    private lateinit var clockText: TextView

    private val handler = Handler(Looper.getMainLooper())
    private val clockUpdater = object : Runnable {
        override fun run() {
            clockText.text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
            handler.postDelayed(this, 1000L)
        }
    }

    // Math state
    private var mathTarget = 3
    private var mathSolved = 0
    private var currentProblem: MathProblem? = null
    private var mathInputStr = ""
    private var mathExprView: TextView? = null
    private var mathInputView: TextView? = null

    // Shake state
    private var sensorManager: SensorManager? = null
    private var shakeCount = 0
    private var shakeTarget = 30
    private var lastShakeTime = 0L
    private var shakeBigView: TextView? = null

    // Memory state
    private var memGridSize = 3
    private var memRound = 0
    private var memTargetRounds = 3
    private var memPattern: Set<Int> = emptySet()
    private var memTapped: MutableSet<Int> = mutableSetOf()
    private var memCanTap = false
    private var memButtons = mutableListOf<View>()
    private var memHintView: TextView? = null

    // Typing state
    private var typingTarget = 2
    private var typingDone = 0
    private var currentPhrase = ""

    // Barcode state
    private val cameraExecutor = Executors.newSingleThreadExecutor()
    private var barcodeMatched = false
    private var barcodeStatusView: TextView? = null

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        isRequestingPermission = false
        if (granted) {
            setupBarcodeMission()
        } else {
            Toast.makeText(this, "Нет доступа к камере — переключение на математику", Toast.LENGTH_LONG).show()
            setupMathMission(fallbackCount = 4)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Show over lockscreen and turn screen on
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
            val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            km.requestDismissKeyguard(this, null)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val alarmId = intent.getIntExtra(AlarmScheduler.EXTRA_ALARM_ID, -1)
        isTest = intent.getBooleanExtra(AlarmScheduler.EXTRA_IS_TEST, false)
        val loaded = AlarmRepository.getById(this, alarmId)
        if (loaded == null) {
            finish()
            return
        }
        alarm = loaded

        // Block Back button completely during active alarm
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isTest) {
                    completeAlarm()
                } else {
                    Toast.makeText(this@RingActivity, "Сначала реши задание!", Toast.LENGTH_SHORT).show()
                }
            }
        })

        setContentView(buildUi())
        startMission()
        handler.post(clockUpdater)
    }

    override fun onResume() {
        super.onResume()
        isRingScreenVisible = true
    }

    override fun onPause() {
        super.onPause()
        isRingScreenVisible = false
    }

    override fun onDestroy() {
        isRingScreenVisible = false
        handler.removeCallbacksAndMessages(null)
        sensorManager?.unregisterListener(this)
        cameraExecutor.shutdown()
        super.onDestroy()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (alarm.forceMaxVolume && (
                keyCode == KeyEvent.KEYCODE_VOLUME_DOWN ||
                keyCode == KeyEvent.KEYCODE_VOLUME_UP ||
                keyCode == KeyEvent.KEYCODE_VOLUME_MUTE
            )
        ) {
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun roundedBg(fill: Int, radius: Int = 16, stroke: Int = 0): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radius).toFloat()
            setColor(fill)
            if (stroke != 0) setStroke(dp(2), stroke)
        }
    }

    private fun buildUi(): View {
        val frame = FrameLayout(this)
        frame.addView(
            GlowBackground(this),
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
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(32), dp(20), dp(28))
        }

        root.addView(labelCaps("БУДИЛЬНИК", Palette.accent, 11f).apply {
            gravity = Gravity.CENTER
        })

        clockText = TextView(this).apply {
            text = alarm.timeFormatted()
            setTextColor(Palette.text)
            textSize = 68f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            includeFontPadding = false
            setPadding(0, dp(8), 0, 0)
        }
        root.addView(clockText)

        val labelText = TextView(this).apply {
            text = alarm.label.ifBlank { "ПОДЪЁМ!" }
            setTextColor(Color.parseColor("#FFDCE6"))
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(8))
        }
        root.addView(labelText)

        root.addView(labelCaps("РЕШИ ЗАДАНИЕ, ЧТОБЫ ВЫКЛЮЧИТЬ", Palette.muted, 10f).apply {
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(12))
        })

        progressText = TextView(this).apply {
            setTextColor(Palette.muted)
            textSize = 13.5f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(14))
        }
        root.addView(progressText)

        missionContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        root.addView(missionContainer)

        if (isTest) {
            val abortBtn = Button(this).apply {
                text = "Прервать тест"
                isAllCaps = false
                setTextColor(Palette.warning)
                background = roundedBg(Palette.surfaceHi, 18, Palette.stroke)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(16) }
                setOnClickListener { completeAlarm() }
            }
            root.addView(abortBtn)
        }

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

    private fun startMission() {
        missionContainer.removeAllViews()
        when (alarm.missionType) {
            MissionType.MATH -> setupMathMission()
            MissionType.SHAKE -> setupShakeMission()
            MissionType.MEMORY -> setupMemoryMission()
            MissionType.TYPING -> setupTypingMission()
            MissionType.BARCODE -> {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
                    PackageManager.PERMISSION_GRANTED
                ) {
                    setupBarcodeMission()
                } else {
                    isRequestingPermission = true
                    cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                }
            }
        }
    }

    // ==================== 1. MATH MISSION ====================
    private fun setupMathMission(fallbackCount: Int? = null) {
        missionContainer.removeAllViews()
        mathTarget = (fallbackCount ?: alarm.missionCount).coerceIn(1, 15)
        mathSolved = 0
        mathInputStr = ""

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = roundedDrawable(Palette.surface, 24, Palette.stroke, 1)
            setPadding(dp(16), dp(20), dp(16), dp(20))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(16) }
        }

        mathExprView = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 34f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        card.addView(mathExprView)

        mathInputView = TextView(this).apply {
            setTextColor(Palette.accent)
            textSize = 36f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = roundedBg(Palette.surfaceHi, 16, Palette.stroke)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(14) }
        }
        card.addView(mathInputView)
        missionContainer.addView(card)

        // Custom dark numpad (fast & impossible to dismiss keyboard)
        val grid = GridLayout(this).apply {
            columnCount = 3
            rowCount = 4
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "⌫", "0", "OK")
        for (k in keys) {
            val isOk = k == "OK"
            val isDel = k == "⌫"
            val bgCol = when {
                isOk -> Palette.accent
                isDel -> Palette.surfaceHi
                else -> Palette.surfaceHi
            }
            val btn = Button(this).apply {
                text = k
                textSize = 22f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                background = if (isOk) {
                    gradientDrawable(intArrayOf(Palette.accent, Palette.accentDeep), 18)
                } else {
                    roundedBg(bgCol, 18, Palette.stroke)
                }
                val lp = GridLayout.LayoutParams().apply {
                    width = 0
                    height = dp(64)
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                    setMargins(dp(5), dp(5), dp(5), dp(5))
                }
                layoutParams = lp
                setOnClickListener { onMathKey(k) }
            }
            grid.addView(btn)
        }
        missionContainer.addView(grid)

        // Minus toggle button for rare negative answers
        val minusBtn = TextView(this).apply {
            text = "± Поставить минус"
            setTextColor(Palette.muted)
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setOnClickListener {
                mathInputStr = if (mathInputStr.startsWith("-")) {
                    mathInputStr.drop(1)
                } else {
                    "-$mathInputStr"
                }
                updateMathDisplay()
            }
        }
        missionContainer.addView(minusBtn)

        nextMathProblem()
    }

    private fun nextMathProblem() {
        currentProblem = MissionGenerator.generateMath(alarm.mathDifficulty)
        mathInputStr = ""
        updateMathDisplay()
    }

    private fun updateMathDisplay() {
        progressText.text = "Решено примеров: $mathSolved из $mathTarget"
        mathExprView?.text = "${currentProblem?.expression ?: ""} ="
        mathInputView?.text = if (mathInputStr.isEmpty()) "?" else mathInputStr
    }

    private fun onMathKey(key: String) {
        when (key) {
            "⌫" -> {
                if (mathInputStr.isNotEmpty()) {
                    mathInputStr = mathInputStr.dropLast(1)
                    updateMathDisplay()
                }
            }
            "OK" -> {
                val entered = mathInputStr.toIntOrNull()
                val expected = currentProblem?.answer
                if (entered != null && entered == expected) {
                    mathSolved++
                    if (mathSolved >= mathTarget) {
                        completeAlarm()
                    } else {
                        nextMathProblem()
                    }
                } else {
                    if (alarm.mathPenalty) {
                        mathTarget++
                        Toast.makeText(this, "Неверно! Штраф: +1 пример", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, "Неверно, пробуй ещё", Toast.LENGTH_SHORT).show()
                    }
                    mathInputStr = ""
                    updateMathDisplay()
                }
            }
            else -> {
                if (mathInputStr.length < 6) {
                    mathInputStr += key
                    updateMathDisplay()
                }
            }
        }
    }

    // ==================== 2. SHAKE MISSION ====================
    private fun setupShakeMission() {
        shakeTarget = alarm.missionCount.coerceIn(10, 200)
        shakeCount = 0
        progressText.text = "Энергично потряси телефон!"

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = roundedDrawable(Palette.surface, 26, Palette.stroke, 1)
            setPadding(dp(24), dp(36), dp(24), dp(36))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val emoji = TextView(this).apply {
            text = "📳"
            textSize = 52f
            gravity = Gravity.CENTER
        }
        box.addView(emoji)

        shakeBigView = TextView(this).apply {
            text = "$shakeTarget"
            setTextColor(Palette.accent)
            textSize = 72f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(8))
        }
        box.addView(shakeBigView)

        val hint = TextView(this).apply {
            text = "Осталось встряхиваний"
            setTextColor(Palette.muted)
            textSize = 15f
            gravity = Gravity.CENTER
        }
        box.addView(hint)
        missionContainer.addView(box)

        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val accel = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (accel != null) {
            sensorManager?.registerListener(this, accel, SensorManager.SENSOR_DELAY_GAME)
        } else {
            setupMathMission(fallbackCount = 3)
        }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event == null || solved || alarm.missionType != MissionType.SHAKE) return
        val x = event.values[0] / SensorManager.GRAVITY_EARTH
        val y = event.values[1] / SensorManager.GRAVITY_EARTH
        val z = event.values[2] / SensorManager.GRAVITY_EARTH
        val gForce = sqrt((x * x + y * y + z * z).toDouble())

        val now = System.currentTimeMillis()
        if (gForce > 2.15 && now - lastShakeTime > 170L) {
            lastShakeTime = now
            shakeCount++
            val left = (shakeTarget - shakeCount).coerceAtLeast(0)
            shakeBigView?.text = "$left"
            if (left <= 0) {
                sensorManager?.unregisterListener(this)
                completeAlarm()
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    // ==================== 3. MEMORY MISSION ====================
    private fun setupMemoryMission() {
        memGridSize = alarm.memoryGridSize.coerceIn(3, 4)
        memTargetRounds = alarm.missionCount.coerceIn(1, 8)
        memRound = 0
        memButtons.clear()

        memHintView = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(14))
        }
        missionContainer.addView(memHintView)

        val grid = GridLayout(this).apply {
            columnCount = memGridSize
            rowCount = memGridSize
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val tileHeight = if (memGridSize == 3) dp(92) else dp(72)
        for (i in 0 until memGridSize * memGridSize) {
            val tile = View(this).apply {
                background = roundedBg(Palette.surfaceHi, 18, Palette.stroke)
                val lp = GridLayout.LayoutParams().apply {
                    width = 0
                    height = tileHeight
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                    setMargins(dp(6), dp(6), dp(6), dp(6))
                }
                layoutParams = lp
                setOnClickListener { onMemoryTileTap(i) }
            }
            memButtons.add(tile)
            grid.addView(tile)
        }
        missionContainer.addView(grid)
        startMemoryRound()
    }

    private fun startMemoryRound() {
        memCanTap = false
        memTapped.clear()
        memPattern = MissionGenerator.generateMemoryPattern(memGridSize, memRound)
        progressText.text = "Раунд ${memRound + 1} из $memTargetRounds"
        memHintView?.text = "Запоминай подсвеченные плитки..."

        memButtons.forEachIndexed { idx, v ->
            val col = if (memPattern.contains(idx)) Palette.accent else Palette.surfaceHi
            v.background = if (memPattern.contains(idx)) {
                gradientDrawable(intArrayOf(Palette.accent, Palette.violet), 18)
            } else {
                roundedBg(col, 18, Palette.stroke)
            }
        }

        handler.postDelayed({
            if (solved) return@postDelayed
            memButtons.forEach { it.background = roundedBg(Palette.surfaceHi, 18, Palette.stroke) }
            memCanTap = true
            memHintView?.text = "Повтори расположение!"
        }, 1600L)
    }

    private fun onMemoryTileTap(idx: Int) {
        if (!memCanTap || memTapped.contains(idx)) return
        if (memPattern.contains(idx)) {
            memTapped.add(idx)
            memButtons[idx].background = roundedBg(Palette.success, 18)
            if (memTapped.size == memPattern.size) {
                memCanTap = false
                memRound++
                if (memRound >= memTargetRounds) {
                    completeAlarm()
                } else {
                    memHintView?.text = "Отлично! Следующий раунд..."
                    handler.postDelayed({ startMemoryRound() }, 700L)
                }
            }
        } else {
            memCanTap = false
            memButtons[idx].background = roundedBg(Palette.danger, 18)
            memHintView?.text = "Мимо! Смотри заново..."
            handler.postDelayed({ startMemoryRound() }, 850L)
        }
    }

    // ==================== 4. TYPING MISSION ====================
    private fun setupTypingMission() {
        typingTarget = alarm.missionCount.coerceIn(1, 8)
        typingDone = 0
        renderTypingRound()
    }

    private fun renderTypingRound() {
        missionContainer.removeAllViews()
        currentPhrase = MissionGenerator.generateTypingPhrase()
        progressText.text = "Фраза ${typingDone + 1} из $typingTarget"

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedDrawable(Palette.surface, 24, Palette.stroke, 1)
            setPadding(dp(16), dp(18), dp(16), dp(18))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val prompt = TextView(this).apply {
            text = "Перепиши точно без ошибок:"
            setTextColor(Palette.muted)
            textSize = 13f
        }
        card.addView(prompt)

        val phraseView = TextView(this).apply {
            text = currentPhrase
            setTextColor(Color.WHITE)
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(8), 0, dp(14))
        }
        card.addView(phraseView)

        val input = EditText(this).apply {
            hint = "Вводи текст сюда..."
            setTextColor(Color.WHITE)
            setHintTextColor(Palette.muted)
            textSize = 17f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            isLongClickable = false
            background = roundedBg(Palette.surfaceHi, 16, Palette.stroke)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        card.addView(input)

        val checkBtn = Button(this).apply {
            text = "Проверить"
            isAllCaps = false
            setTextColor(Color.WHITE)
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            background = gradientDrawable(intArrayOf(Palette.accent, Palette.accentDeep), 16)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
            setOnClickListener {
                val entered = input.text.toString().trim().lowercase().replace("ё", "е")
                val target = currentPhrase.trim().lowercase().replace("ё", "е")
                if (entered == target) {
                    typingDone++
                    if (typingDone >= typingTarget) {
                        completeAlarm()
                    } else {
                        renderTypingRound()
                    }
                } else {
                    Toast.makeText(this@RingActivity, "Есть опечатка, проверь буквы!", Toast.LENGTH_SHORT).show()
                }
            }
        }
        card.addView(checkBtn)
        missionContainer.addView(card)
    }

    // ==================== 5. BARCODE / QR MISSION ====================
    @OptIn(ExperimentalGetImage::class)
    private fun setupBarcodeMission() {
        missionContainer.removeAllViews()
        barcodeMatched = false

        val expected = alarm.barcodeValue.trim()
        progressText.text = if (expected.isNotBlank()) {
            "Отсканируй нужный штрих-код / QR"
        } else {
            "Отсканируй любой штрих-код или QR"
        }

        val previewView = PreviewView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(320)
            )
        }
        missionContainer.addView(previewView)

        barcodeStatusView = TextView(this).apply {
            text = if (expected.isNotBlank()) {
                "Жду код: $expected"
            } else {
                "Наведи камеру на любой штрих-код..."
            }
            setTextColor(Palette.muted)
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(8))
        }
        missionContainer.addView(barcodeStatusView)

        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            try {
                val cameraProvider = cameraProviderFuture.get()
                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }

                val scanner = BarcodeScanning.getClient()
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()

                analysis.setAnalyzer(cameraExecutor) { imageProxy: ImageProxy ->
                    val mediaImage = imageProxy.image
                    if (mediaImage != null && !barcodeMatched) {
                        val image = InputImage.fromMediaImage(
                            mediaImage,
                            imageProxy.imageInfo.rotationDegrees
                        )
                        scanner.process(image)
                            .addOnSuccessListener { barcodes ->
                                for (bc in barcodes) {
                                    val raw = bc.rawValue?.trim().orEmpty()
                                    if (raw.isEmpty()) continue
                                    if (expected.isEmpty() || raw == expected) {
                                        barcodeMatched = true
                                        runOnUiThread { completeAlarm() }
                                        break
                                    } else {
                                        runOnUiThread {
                                            barcodeStatusView?.text = "Не тот код ($raw). Нужен: $expected"
                                            barcodeStatusView?.setTextColor(Palette.danger)
                                        }
                                    }
                                }
                            }
                            .addOnCompleteListener {
                                imageProxy.close()
                            }
                    } else {
                        imageProxy.close()
                    }
                }

                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(
                    this,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    analysis
                )
            } catch (_: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Ошибка камеры — переключение на математику", Toast.LENGTH_LONG).show()
                    setupMathMission(fallbackCount = 3)
                }
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun completeAlarm() {
        if (solved) return
        solved = true
        val stopIntent = Intent(this, AlarmRingService::class.java).apply {
            action = AlarmRingService.ACTION_STOP
        }
        startService(stopIntent)
        finishAndRemoveTask()
    }

    companion object {
        @Volatile
        var isRingScreenVisible: Boolean = false

        @Volatile
        var isRequestingPermission: Boolean = false
    }
}
