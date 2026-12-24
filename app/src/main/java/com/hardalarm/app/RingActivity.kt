package com.hardalarm.app

import android.Manifest
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.ActionMode
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.WindowManager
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
import androidx.camera.core.Camera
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

    private lateinit var appTheme: AppTheme
    private lateinit var alarm: AlarmItem
    private var isTest: Boolean = false
    private var solved: Boolean = false
    private var ringStartTimeMs: Long = 0L

    private lateinit var missionContainer: LinearLayout
    private lateinit var progressText: TextView
    private lateinit var progressBarFill: View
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

    // Order (Schulte) state
    private var orderGridSize = 3
    private var orderRound = 0
    private var orderTargetRounds = 2
    private var orderNextExpected = 1
    private var orderHintView: TextView? = null
    private var orderRoundStartMs = 0L

    // Typing state
    private var typingTarget = 2
    private var typingDone = 0
    private var currentPhrase = ""

    // Barcode state
    private val cameraExecutor = Executors.newSingleThreadExecutor()
    private var barcodeMatched = false
    private var barcodeStatusView: TextView? = null
    private var boundCamera: Camera? = null
    private var barcodeTorchOn = false
    private var barcodeTorchBtn: TextView? = null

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
        appTheme = ThemeManager.current(this)
        applyThemeSystemBars(appTheme)
        ringStartTimeMs = System.currentTimeMillis()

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

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val newAlarmId = intent.getIntExtra(AlarmScheduler.EXTRA_ALARM_ID, -1)
        val newTest = intent.getBooleanExtra(AlarmScheduler.EXTRA_IS_TEST, false)
        if (newAlarmId != -1 && (newAlarmId != alarm.id || solved)) {
            val loaded = AlarmRepository.getById(this, newAlarmId) ?: return
            alarm = loaded
            isTest = newTest
            solved = false
            ringStartTimeMs = System.currentTimeMillis()
            sensorManager?.unregisterListener(this)
            startMission()
        }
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

    private fun updateProgress(fraction: Float) {
        val clamped = fraction.coerceIn(0f, 1f)
        val lp = progressBarFill.layoutParams as LinearLayout.LayoutParams
        lp.weight = clamped
        progressBarFill.layoutParams = lp
        val parent = progressBarFill.parent as? LinearLayout
        val spacer = parent?.getChildAt(1)
        if (spacer != null) {
            val slp = spacer.layoutParams as LinearLayout.LayoutParams
            slp.weight = (1f - clamped).coerceAtLeast(0.0001f)
            spacer.layoutParams = slp
        }
        parent?.requestLayout()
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
            gravity = Gravity.CENTER_HORIZONTAL
        }
        root.applySystemBarInsets(
            baseLeft = dp(20),
            baseTop = dp(22),
            baseRight = dp(20),
            baseBottom = dp(28),
            includeIme = true
        )

        root.addView(TextView(this).apply {
            text = if (isTest) "●  ТЕСТОВЫЙ РЕЖИМ" else "●  БУДИЛЬНИК ЗВОНИТ"
            setTextColor(appTheme.accent)
            textSize = 11f
            letterSpacing = 0.12f
            setTypeface(null, Typeface.BOLD)
            background = roundedBg(appTheme.accentSoft, 14)
            setPadding(dp(14), dp(6), dp(14), dp(6))
        })

        clockText = TextView(this).apply {
            text = alarm.timeFormatted()
            setTextColor(appTheme.text)
            textSize = 64f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            includeFontPadding = false
            setPadding(0, dp(10), 0, 0)
        }
        root.addView(clockText)

        root.addView(TextView(this).apply {
            text = alarm.label.ifBlank { "ПОДЪЁМ!" }
            setTextColor(appTheme.muted)
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(0, dp(2), 0, dp(14))
        })

        val progressTrack = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = roundedBg(appTheme.surfaceHi, 6)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(8)
            ).apply { bottomMargin = dp(8) }
        }
        progressBarFill = View(this).apply {
            background = roundedBg(appTheme.accent, 6)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0f)
        }
        val progressSpacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
        }
        progressTrack.addView(progressBarFill)
        progressTrack.addView(progressSpacer)
        root.addView(progressTrack)

        progressText = TextView(this).apply {
            setTextColor(appTheme.muted)
            textSize = 13.5f
            setTypeface(null, Typeface.BOLD)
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
            root.addView(TextView(this).apply {
                text = "Прервать тест"
                gravity = Gravity.CENTER
                setTextColor(appTheme.warning)
                textSize = 14.5f
                setTypeface(null, Typeface.BOLD)
                background = roundedDrawable(appTheme.surface, 16, appTheme.stroke, 1)
                setPadding(dp(16), dp(13), dp(16), dp(13))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(16) }
                setOnClickListener { completeAlarm() }
            })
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
        updateProgress(0f)
        when (alarm.missionType) {
            MissionType.MATH -> setupMathMission()
            MissionType.ORDER -> setupOrderMission()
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
            background = roundedDrawable(appTheme.surface, 24, appTheme.stroke, 1)
            setPadding(dp(18), dp(22), dp(18), dp(20))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }

        mathExprView = TextView(this).apply {
            setTextColor(appTheme.text)
            textSize = 34f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        card.addView(mathExprView)

        mathInputView = TextView(this).apply {
            setTextColor(appTheme.accent)
            textSize = 34f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = roundedDrawable(appTheme.surfaceHi, 16, appTheme.stroke, 1)
            setPadding(dp(16), dp(11), dp(16), dp(11))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(14) }
        }
        card.addView(mathInputView)
        missionContainer.addView(card)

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
            val btn = TextView(this).apply {
                text = k
                gravity = Gravity.CENTER
                textSize = 22f
                setTypeface(null, Typeface.BOLD)
                setTextColor(if (isOk) appTheme.onAccent else appTheme.text)
                background = when {
                    isOk -> gradientDrawable(intArrayOf(appTheme.accent, appTheme.accentDeep), 18)
                    isDel -> roundedDrawable(appTheme.surfaceHi, 18, appTheme.stroke, 1)
                    else -> roundedDrawable(appTheme.surface, 18, appTheme.stroke, 1)
                }
                layoutParams = GridLayout.LayoutParams().apply {
                    width = 0
                    height = dp(62)
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                    setMargins(dp(5), dp(5), dp(5), dp(5))
                }
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    onMathKey(k)
                }
            }
            grid.addView(btn)
        }
        missionContainer.addView(grid)

        missionContainer.addView(TextView(this).apply {
            text = "± Поставить минус"
            setTextColor(appTheme.muted)
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(10), dp(12), dp(8))
            setOnClickListener {
                mathInputStr = if (mathInputStr.startsWith("-")) {
                    mathInputStr.drop(1)
                } else {
                    "-$mathInputStr"
                }
                updateMathDisplay()
            }
        })

        nextMathProblem()
    }

    private fun nextMathProblem() {
        currentProblem = MissionGenerator.generateMath(alarm.mathDifficulty)
        mathInputStr = ""
        updateMathDisplay()
    }

    private fun updateMathDisplay() {
        progressText.text = "Решено примеров: $mathSolved из $mathTarget"
        updateProgress(mathSolved.toFloat() / mathTarget.coerceAtLeast(1).toFloat())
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
                    flashMathInput(success = true)
                    if (mathSolved >= mathTarget) {
                        updateProgress(1f)
                        completeAlarm()
                    } else {
                        handler.postDelayed({
                            if (!solved && !isFinishing) nextMathProblem()
                        }, 180L)
                    }
                } else {
                    flashMathInput(success = false)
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

    private fun flashMathInput(success: Boolean) {
        val v = mathInputView ?: return
        val bgCol = if (success) appTheme.successSoft else appTheme.dangerSoft
        val strokeCol = if (success) appTheme.success else appTheme.danger
        v.background = roundedDrawable(bgCol, 16, strokeCol, 2)
        if (!success) {
            v.animate().translationX(dp(10).toFloat()).setDuration(55L).withEndAction {
                v.animate().translationX(-dp(10).toFloat()).setDuration(55L).withEndAction {
                    v.animate().translationX(0f).setDuration(55L).start()
                }.start()
            }.start()
        }
        handler.postDelayed({
            if (!isFinishing) {
                v.background = roundedDrawable(appTheme.surfaceHi, 16, appTheme.stroke, 1)
            }
        }, 260L)
    }

    // ==================== 2. ORDER (SCHULTE TABLE) MISSION ====================
    private fun setupOrderMission() {
        orderGridSize = alarm.memoryGridSize.coerceIn(3, 4)
        orderTargetRounds = alarm.missionCount.coerceIn(1, 6)
        orderRound = 0
        startOrderRound()
    }

    private fun startOrderRound() {
        missionContainer.removeAllViews()
        val total = orderGridSize * orderGridSize
        orderNextExpected = 1
        orderRoundStartMs = System.currentTimeMillis()
        val numbers = MissionGenerator.generateOrderNumbers(orderGridSize)

        progressText.text = "Раунд ${orderRound + 1} из $orderTargetRounds"
        updateProgress(orderRound.toFloat() / orderTargetRounds.coerceAtLeast(1).toFloat())

        orderHintView = TextView(this).apply {
            text = "Нажми по порядку — следующее: 1"
            setTextColor(appTheme.text)
            textSize = 15.5f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(12))
        }
        missionContainer.addView(orderHintView)

        val grid = GridLayout(this).apply {
            columnCount = orderGridSize
            rowCount = orderGridSize
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val tileHeight = if (orderGridSize == 3) dp(86) else dp(66)
        val textSp = if (orderGridSize == 3) 26f else 20f

        for (num in numbers) {
            var completed = false
            val tile = TextView(this).apply {
                text = num.toString()
                gravity = Gravity.CENTER
                textSize = textSp
                setTypeface(null, Typeface.BOLD)
                setTextColor(appTheme.text)
                background = roundedDrawable(appTheme.surface, 18, appTheme.stroke, 1)
                layoutParams = GridLayout.LayoutParams().apply {
                    width = 0
                    height = tileHeight
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                    setMargins(dp(5), dp(5), dp(5), dp(5))
                }
                setOnClickListener { view ->
                    if (solved || completed) return@setOnClickListener
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    if (num == orderNextExpected) {
                        completed = true
                        background = roundedBg(appTheme.successSoft, 18)
                        setTextColor(appTheme.success)
                        orderNextExpected++
                        val roundProgress = (orderRound.toFloat() + (orderNextExpected - 1).toFloat() / total.toFloat()) /
                            orderTargetRounds.coerceAtLeast(1).toFloat()
                        updateProgress(roundProgress)

                        if (orderNextExpected > total) {
                            orderRound++
                            if (orderRound >= orderTargetRounds) {
                                updateProgress(1f)
                                completeAlarm()
                            } else {
                                val sec = ((System.currentTimeMillis() - orderRoundStartMs) / 1000L).coerceAtLeast(1L); orderHintView?.text = "Раунд пройден за ${sec}с! Следующий..."
                                handler.postDelayed({
                                    if (!solved && !isFinishing) startOrderRound()
                                }, 450L)
                            }
                        } else {
                            orderHintView?.text = "Нажми по порядку — следующее: $orderNextExpected"
                        }
                    } else {
                        background = roundedDrawable(appTheme.dangerSoft, 18, appTheme.danger, 1)
                        setTextColor(appTheme.danger)
                        handler.postDelayed({
                            if (!solved && !isFinishing && !completed) {
                                background = roundedDrawable(appTheme.surface, 18, appTheme.stroke, 1)
                                setTextColor(appTheme.text)
                            }
                        }, 280L)
                    }
                }
            }
            grid.addView(tile)
        }
        missionContainer.addView(grid)
    }

    // ==================== 3. SHAKE MISSION ====================
    private fun setupShakeMission() {
        shakeTarget = alarm.missionCount.coerceIn(10, 200)
        shakeCount = 0
        progressText.text = "Энергично потряси телефон!"

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = roundedDrawable(appTheme.surface, 26, appTheme.stroke, 1)
            setPadding(dp(24), dp(34), dp(24), dp(34))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        box.addView(TextView(this).apply {
            text = "📳"
            textSize = 48f
            gravity = Gravity.CENTER
        })

        shakeBigView = TextView(this).apply {
            text = "$shakeTarget"
            setTextColor(appTheme.accent)
            textSize = 72f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, dp(6))
        }
        box.addView(shakeBigView)

        box.addView(TextView(this).apply {
            text = "Осталось встряхиваний"
            setTextColor(appTheme.muted)
            textSize = 15f
            gravity = Gravity.CENTER
        })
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
            shakeBigView?.apply {
                text = "$left"
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                scaleX = 1.18f
                scaleY = 1.18f
                animate().scaleX(1f).scaleY(1f).setDuration(140L).start()
            }
            updateProgress(shakeCount.toFloat() / shakeTarget.coerceAtLeast(1).toFloat())
            if (left <= 0) {
                sensorManager?.unregisterListener(this)
                completeAlarm()
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    // ==================== 4. MEMORY MISSION ====================
    private fun setupMemoryMission() {
        memGridSize = alarm.memoryGridSize.coerceIn(3, 4)
        memTargetRounds = alarm.missionCount.coerceIn(1, 8)
        memRound = 0
        memButtons.clear()

        memHintView = TextView(this).apply {
            setTextColor(appTheme.text)
            textSize = 15.5f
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

        val tileHeight = if (memGridSize == 3) dp(90) else dp(70)
        for (i in 0 until memGridSize * memGridSize) {
            val tile = View(this).apply {
                background = roundedDrawable(appTheme.surface, 18, appTheme.stroke, 1)
                layoutParams = GridLayout.LayoutParams().apply {
                    width = 0
                    height = tileHeight
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                    setMargins(dp(6), dp(6), dp(6), dp(6))
                }
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    onMemoryTileTap(i)
                }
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
        updateProgress(memRound.toFloat() / memTargetRounds.coerceAtLeast(1).toFloat())
        memHintView?.text = "Запоминай подсвеченные плитки..."

        memButtons.forEachIndexed { idx, v ->
            v.background = if (memPattern.contains(idx)) {
                gradientDrawable(intArrayOf(appTheme.accent, appTheme.accentDeep), 18)
            } else {
                roundedDrawable(appTheme.surface, 18, appTheme.stroke, 1)
            }
        }

        handler.postDelayed({
            if (solved || isFinishing) return@postDelayed
            memButtons.forEach { it.background = roundedDrawable(appTheme.surface, 18, appTheme.stroke, 1) }
            memCanTap = true
            memHintView?.text = "Повтори расположение!"
        }, 1600L)
    }

    private fun onMemoryTileTap(idx: Int) {
        if (!memCanTap || memTapped.contains(idx)) return
        if (memPattern.contains(idx)) {
            memTapped.add(idx)
            memButtons[idx].background = roundedBg(appTheme.success, 18)
            if (memTapped.size == memPattern.size) {
                memCanTap = false
                memRound++
                updateProgress(memRound.toFloat() / memTargetRounds.coerceAtLeast(1).toFloat())
                if (memRound >= memTargetRounds) {
                    completeAlarm()
                } else {
                    memHintView?.text = "Отлично! Следующий раунд..."
                    handler.postDelayed({
                        if (!solved && !isFinishing) startMemoryRound()
                    }, 700L)
                }
            }
        } else {
            memCanTap = false
            memButtons[idx].background = roundedBg(appTheme.danger, 18)
            memHintView?.text = "Мимо! Смотри заново..."
            handler.postDelayed({
                if (!solved && !isFinishing) startMemoryRound()
            }, 850L)
        }
    }

    // ==================== 5. TYPING MISSION ====================
    private fun setupTypingMission() {
        typingTarget = alarm.missionCount.coerceIn(1, 8)
        typingDone = 0
        renderTypingRound()
    }

    private fun renderTypingRound() {
        missionContainer.removeAllViews()
        currentPhrase = MissionGenerator.generateTypingPhrase()
        progressText.text = "Фраза ${typingDone + 1} из $typingTarget"
        updateProgress(typingDone.toFloat() / typingTarget.coerceAtLeast(1).toFloat())

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedDrawable(appTheme.surface, 24, appTheme.stroke, 1)
            setPadding(dp(18), dp(20), dp(18), dp(20))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        card.addView(TextView(this).apply {
            text = "Перепиши точно без ошибок:"
            setTextColor(appTheme.muted)
            textSize = 13f
        })

        card.addView(TextView(this).apply {
            text = currentPhrase
            setTextColor(appTheme.text)
            textSize = 19.5f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(8), 0, dp(14))
        })

        val input = EditText(this).apply {
            hint = "Вводи текст сюда..."
            setTextColor(appTheme.text)
            setHintTextColor(appTheme.muted)
            textSize = 16.5f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            isLongClickable = false
            setTextIsSelectable(false)
            customSelectionActionModeCallback = object : ActionMode.Callback {
                override fun onCreateActionMode(mode: ActionMode?, menu: Menu?) = false
                override fun onPrepareActionMode(mode: ActionMode?, menu: Menu?) = false
                override fun onActionItemClicked(mode: ActionMode?, item: MenuItem?) = false
                override fun onDestroyActionMode(mode: ActionMode?) {}
            }
            background = roundedDrawable(appTheme.surfaceHi, 16, appTheme.stroke, 1)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        card.addView(input)

        card.addView(TextView(this).apply {
            text = "Проверить"
            gravity = Gravity.CENTER
            setTextColor(appTheme.onAccent)
            textSize = 15.5f
            setTypeface(null, Typeface.BOLD)
            background = gradientDrawable(intArrayOf(appTheme.accent, appTheme.accentDeep), 16)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(50)
            ).apply { topMargin = dp(12) }
            setOnClickListener {
                val entered = input.text.toString().trim().lowercase().replace("ё", "е")
                val target = currentPhrase.trim().lowercase().replace("ё", "е")
                if (entered == target) {
                    typingDone++
                    if (typingDone >= typingTarget) {
                        updateProgress(1f)
                        completeAlarm()
                    } else {
                        renderTypingRound()
                    }
                } else {
                    Toast.makeText(this@RingActivity, "Есть опечатка, проверь буквы!", Toast.LENGTH_SHORT).show()
                }
            }
        })
        missionContainer.addView(card)
    }

    // ==================== 6. BARCODE / QR MISSION ====================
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

        val frameCard = FrameLayout(this).apply {
            background = roundedDrawable(appTheme.surface, 22, appTheme.stroke, 2)
            setPadding(dp(4), dp(4), dp(4), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(320)
            )
        }
        val previewView = PreviewView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            clipRoundedCorners(18)
        }
        frameCard.addView(previewView)
        barcodeTorchOn = false
        barcodeTorchBtn = TextView(this).apply {
            text = "🔦 Фонарик"
            setTextColor(appTheme.text)
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            background = roundedDrawable(appTheme.surface, 14, appTheme.stroke, 1)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply { setMargins(dp(12), dp(12), dp(12), dp(12)) }
            setOnClickListener {
                barcodeTorchOn = !barcodeTorchOn
                boundCamera?.cameraControl?.enableTorch(barcodeTorchOn)
                background = roundedDrawable(
                    if (barcodeTorchOn) appTheme.accentSoft else appTheme.surface,
                    14,
                    if (barcodeTorchOn) appTheme.accent else appTheme.stroke,
                    1
                )
            }
        }
        frameCard.addView(barcodeTorchBtn)
        missionContainer.addView(frameCard)

        barcodeStatusView = TextView(this).apply {
            text = if (expected.isNotBlank()) {
                "Жду код: $expected"
            } else {
                "Наведи камеру на любой штрих-код..."
            }
            setTextColor(appTheme.muted)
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
                                        runOnUiThread {
                                            updateProgress(1f)
                                            completeAlarm()
                                        }
                                        break
                                    } else {
                                        runOnUiThread {
                                            barcodeStatusView?.text = "Не тот код ($raw). Нужен: $expected"
                                            barcodeStatusView?.setTextColor(appTheme.danger)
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
                val cam = cameraProvider.bindToLifecycle(
                    this,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    analysis
                )
                boundCamera = cam
                if (cam.cameraInfo.hasFlashUnit()) {
                    barcodeTorchBtn?.visibility = View.VISIBLE
                }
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

        if (!isTest) {
            val solveSec = ((System.currentTimeMillis() - ringStartTimeMs) / 1000L).toInt().coerceAtLeast(1)
            AlarmRepository.recordWakeUp(this, alarm, solveSec)

            // Automatically finalize overnight sleep session when morning alarm is solved
            if (SleepTrackerService.isTracking) {
                try {
                    startService(Intent(this, SleepTrackerService::class.java).apply {
                        action = SleepTrackerService.ACTION_FINISH_FROM_ALARM
                    })
                } catch (_: Exception) {
                }
            }
        }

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
