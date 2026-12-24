package com.hardalarm.app

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.Window
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

fun Context.spToPx(sp: Float): Float =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics)

fun Context.roundedDrawable(
    fill: Int,
    radiusDp: Int,
    strokeColor: Int = 0,
    strokeDp: Int = 0
): GradientDrawable {
    val d = resources.displayMetrics.density
    return GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusDp * d
        setColor(fill)
        if (strokeColor != 0) setStroke((strokeDp.coerceAtLeast(1) * d).toInt(), strokeColor)
    }
}

fun Context.roundedBg(fill: Int, radius: Int = 16, stroke: Int = 0): GradientDrawable =
    roundedDrawable(fill, radius, stroke, if (stroke != 0) 1 else 0)

fun Context.circleDrawable(fill: Int, strokeColor: Int = 0, strokeDp: Int = 0): GradientDrawable {
    val d = resources.displayMetrics.density
    return GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(fill)
        if (strokeColor != 0) setStroke((strokeDp.coerceAtLeast(1) * d).toInt(), strokeColor)
    }
}

fun Context.gradientDrawable(
    colors: IntArray,
    radiusDp: Int,
    strokeColor: Int = 0,
    strokeDp: Int = 0
): GradientDrawable {
    val d = resources.displayMetrics.density
    return GradientDrawable(GradientDrawable.Orientation.TL_BR, colors).apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusDp * d
        if (strokeColor != 0) setStroke((strokeDp.coerceAtLeast(1) * d).toInt(), strokeColor)
    }
}

@Suppress("DEPRECATION")
fun Activity.applyThemeSystemBars(appTheme: AppTheme) {
    WindowCompat.setDecorFitsSystemWindows(window, false)
    window.statusBarColor = Color.TRANSPARENT
    window.navigationBarColor = Color.TRANSPARENT
    window.setBackgroundDrawable(ColorDrawable(appTheme.bg))
    val controller = WindowInsetsControllerCompat(window, window.decorView)
    controller.isAppearanceLightStatusBars = !appTheme.isDark
    controller.isAppearanceLightNavigationBars = !appTheme.isDark
}

@Suppress("DEPRECATION")
fun Activity.applyDarkNightSystemBars(bgColor: Int) {
    WindowCompat.setDecorFitsSystemWindows(window, false)
    window.statusBarColor = Color.TRANSPARENT
    window.navigationBarColor = Color.TRANSPARENT
    window.setBackgroundDrawable(ColorDrawable(bgColor))
    val controller = WindowInsetsControllerCompat(window, window.decorView)
    controller.isAppearanceLightStatusBars = false
    controller.isAppearanceLightNavigationBars = false
}

fun View.applySystemBarInsets(
    baseLeft: Int,
    baseTop: Int,
    baseRight: Int,
    baseBottom: Int,
    includeIme: Boolean = false
) {
    ViewCompat.setOnApplyWindowInsetsListener(this) { v, insets ->
        val mask = if (includeIme) {
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
        } else {
            WindowInsetsCompat.Type.systemBars()
        }
        val bars = insets.getInsets(mask)
        v.setPadding(
            baseLeft + bars.left,
            baseTop + bars.top,
            baseRight + bars.right,
            baseBottom + bars.bottom
        )
        insets
    }
    ViewCompat.requestApplyInsets(this)
}

fun View.applyTopSystemBarInset(baseLeft: Int, baseTop: Int, baseRight: Int, baseBottom: Int) {
    ViewCompat.setOnApplyWindowInsetsListener(this) { v, insets ->
        val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
        v.setPadding(baseLeft + bars.left, baseTop + bars.top, baseRight + bars.right, baseBottom)
        insets
    }
    ViewCompat.requestApplyInsets(this)
}

fun View.applyBottomSystemBarInset(baseLeft: Int, baseTop: Int, baseRight: Int, baseBottom: Int) {
    ViewCompat.setOnApplyWindowInsetsListener(this) { v, insets ->
        val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
        v.setPadding(baseLeft + bars.left, baseTop, baseRight + bars.right, baseBottom + bars.bottom)
        insets
    }
    ViewCompat.requestApplyInsets(this)
}

fun View.clipRoundedCorners(radiusDp: Int) {
    val r = context.dp(radiusDp).toFloat()
    outlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            outline.setRoundRect(0, 0, view.width, view.height, r)
        }
    }
    clipToOutline = true
}

/** Soft radial glow backdrop tailored to the active theme. */
class GlowBackground(context: Context, private val appTheme: AppTheme) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var shaderA: Shader? = null
    private var shaderB: Shader? = null

    init {
        setWillNotDraw(false)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        val r1 = w * 1.0f
        shaderA = RadialGradient(
            w * 0.96f, h * 0.05f, r1,
            intArrayOf(appTheme.bgGlowA, Color.TRANSPARENT),
            floatArrayOf(0f, 1f), Shader.TileMode.CLAMP
        )
        val r2 = w * 0.92f
        shaderB = RadialGradient(
            -w * 0.08f, h * 0.62f, r2,
            intArrayOf(appTheme.bgGlowB, Color.TRANSPARENT),
            floatArrayOf(0f, 1f), Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(appTheme.bg)
        shaderA?.let {
            paint.shader = it
            canvas.drawPaint(paint)
        }
        shaderB?.let {
            paint.shader = it
            canvas.drawPaint(paint)
        }
        paint.shader = null
    }
}

fun Context.labelCaps(text: String, color: Int, sizeSp: Float = 11f): TextView =
    TextView(this).apply {
        this.text = text
        setTextColor(color)
        textSize = sizeSp
        letterSpacing = 0.13f
        setTypeface(null, Typeface.BOLD)
        includeFontPadding = false
    }

fun Context.styledSwitch(appTheme: AppTheme, checked: Boolean, onChange: (Boolean) -> Unit): SwitchCompat {
    return SwitchCompat(this).apply {
        isChecked = checked
        thumbTintList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(appTheme.accent, appTheme.switchThumbOff)
        )
        trackTintList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(appTheme.accentSoft, appTheme.stroke)
        )
        setOnCheckedChangeListener { _, isChecked -> onChange(isChecked) }
    }
}

fun Context.styledSeekBar(
    appTheme: AppTheme,
    maxVal: Int,
    initialProgress: Int,
    onChange: (Int) -> Unit
): SeekBar {
    return SeekBar(this).apply {
        max = maxVal
        progress = initialProgress
        progressTintList = ColorStateList.valueOf(appTheme.accent)
        thumbTintList = ColorStateList.valueOf(appTheme.accent)
        progressBackgroundTintList = ColorStateList.valueOf(appTheme.stroke)
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (fromUser) onChange(p)
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
    }
}

fun Context.createStyledDialog(appTheme: AppTheme, content: View): Dialog {
    val dialog = Dialog(this)
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    val wrapper = FrameLayout(this).apply {
        setPadding(dp(18), dp(18), dp(18), dp(18))
    }
    val card = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = roundedDrawable(appTheme.surface, 26, appTheme.stroke, 1)
        setPadding(dp(20), dp(20), dp(20), dp(18))
        elevation = dp(12).toFloat()
        addView(content)
    }
    wrapper.addView(
        card,
        FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        )
    )
    dialog.setContentView(wrapper)
    dialog.window?.apply {
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        setGravity(Gravity.CENTER)
    }
    dialog.setOnShowListener {
        dialog.window?.setLayout(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }
    return dialog
}

fun Context.createDivider(appTheme: AppTheme, verticalMarginDp: Int = 8): View {
    return View(this).apply {
        setBackgroundColor(appTheme.stroke)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(1).coerceAtLeast(1)
        ).apply {
            topMargin = dp(verticalMarginDp)
            bottomMargin = dp(verticalMarginDp)
        }
    }
}

/** Smooth bar chart showing acoustic sleep calm/snore levels across the night. */
class NightActivityChartView(
    context: Context,
    private val appTheme: AppTheme,
    private val buckets: List<SleepMinuteBucket>
) : View(context) {
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = appTheme.stroke
        strokeWidth = context.dp(1).toFloat()
    }
    private val rect = RectF()

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val padV = context.dp(6).toFloat()
        val usableH = (h - padV * 2f).coerceAtLeast(8f)

        // Subtle horizontal guide lines
        canvas.drawLine(0f, padV + usableH * 0.5f, w, padV + usableH * 0.5f, gridPaint)
        canvas.drawLine(0f, padV + usableH, w, padV + usableH, gridPaint)

        if (buckets.isEmpty()) return

        val count = buckets.size
        val gap = (w / (count * 5f)).coerceIn(2f, 6f)
        val barW = ((w - gap * (count - 1)) / count).coerceAtLeast(3f)
        val radius = (barW * 0.45f).coerceAtMost(context.dp(5).toFloat())

        for (i in 0 until count) {
            val b = buckets[i]
            val norm = (b.noiseLevel / 100f).coerceIn(0.08f, 1f)
            val bh = usableH * norm
            val x = i * (barW + gap)
            val top = padV + usableH - bh
            barPaint.color = when {
                b.snoreSeconds >= 5 -> appTheme.danger
                b.snoreSeconds > 0 -> appTheme.warning
                else -> appTheme.accent
            }
            rect.set(x, top, x + barW, padV + usableH)
            canvas.drawRoundRect(rect, radius, radius, barPaint)
        }
    }
}

/** Smooth area line chart for smartwatch Heart Rate (BPM) across the night. */
class HeartRateChartView(
    context: Context,
    private val appTheme: AppTheme,
    private val points: List<HeartRatePoint>
) : View(context) {
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dp(2).toFloat().coerceAtLeast(3f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = appTheme.danger
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = appTheme.danger
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = appTheme.stroke
        strokeWidth = context.dp(1).toFloat()
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = appTheme.muted
        textSize = context.spToPx(10f)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f || points.isEmpty()) return

        val padL = context.dp(28).toFloat()
        val padR = context.dp(8).toFloat()
        val padT = context.dp(10).toFloat()
        val padB = context.dp(10).toFloat()
        val plotW = (w - padL - padR).coerceAtLeast(10f)
        val plotH = (h - padT - padB).coerceAtLeast(10f)

        val minBpm = (points.minOf { it.bpm } - 6).coerceAtLeast(35)
        val maxBpm = (points.maxOf { it.bpm } + 6).coerceAtLeast(minBpm + 12)
        val spanBpm = (maxBpm - minBpm).toFloat()

        // Guide lines + min/max labels
        canvas.drawLine(padL, padT, w - padR, padT, gridPaint)
        canvas.drawLine(padL, padT + plotH * 0.5f, w - padR, padT + plotH * 0.5f, gridPaint)
        canvas.drawLine(padL, padT + plotH, w - padR, padT + plotH, gridPaint)
        canvas.drawText("$maxBpm", 0f, padT + context.dp(4), labelPaint)
        canvas.drawText("$minBpm", 0f, padT + plotH, labelPaint)

        val minT = points.first().timestampMillis
        val maxT = points.last().timestampMillis
        val spanT = (maxT - minT).coerceAtLeast(1L).toFloat()

        if (points.size == 1) {
            val cy = padT + plotH * (1f - (points[0].bpm - minBpm) / spanBpm)
            canvas.drawCircle(padL + plotW * 0.5f, cy, context.dp(4).toFloat(), dotPaint)
            return
        }

        val linePath = Path()
        val fillPath = Path()

        for (i in points.indices) {
            val pt = points[i]
            val fracX = if (maxT > minT) (pt.timestampMillis - minT) / spanT else i.toFloat() / (points.size - 1)
            val x = padL + fracX * plotW
            val y = padT + plotH * (1f - (pt.bpm - minBpm) / spanBpm)
            if (i == 0) {
                linePath.moveTo(x, y)
                fillPath.moveTo(x, padT + plotH)
                fillPath.lineTo(x, y)
            } else {
                linePath.lineTo(x, y)
                fillPath.lineTo(x, y)
            }
            if (i == points.lastIndex) {
                fillPath.lineTo(x, padT + plotH)
                fillPath.close()
            }
        }

        val topAlpha = Color.argb(
            75,
            Color.red(appTheme.danger),
            Color.green(appTheme.danger),
            Color.blue(appTheme.danger)
        )
        fillPaint.shader = LinearGradient(
            0f, padT, 0f, padT + plotH,
            topAlpha, Color.TRANSPARENT, Shader.TileMode.CLAMP
        )
        canvas.drawPath(fillPath, fillPaint)
        canvas.drawPath(linePath, linePaint)
    }
}


/** 7-night sleep duration bar chart with an 8-hour healthy target line. */
class WeeklySleepChartView(
    context: Context,
    private val appTheme: AppTheme,
    sessions: List<SleepSession>
) : View(context) {
    private val items = sessions.take(7).reversed()
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val targetPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = appTheme.success
        strokeWidth = context.dp(1).toFloat().coerceAtLeast(2f)
        pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = appTheme.muted
        textSize = context.spToPx(10.5f)
        textAlign = Paint.Align.CENTER
    }
    private val valPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = appTheme.text
        textSize = context.spToPx(10f)
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    private val rect = RectF()
    private val dayFmt = SimpleDateFormat("EE", Locale("ru"))

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f || items.isEmpty()) return

        val topPad = context.dp(18).toFloat()
        val botPad = context.dp(22).toFloat()
        val plotH = (h - topPad - botPad).coerceAtLeast(16f)

        val maxHrs = maxOf(9.5f, items.maxOf { it.durationMinutes() / 60f } + 0.8f)

        val y8 = topPad + plotH * (1f - (8f / maxHrs).coerceIn(0f, 1f))
        canvas.drawLine(0f, y8, w, y8, targetPaint)

        val slots = items.size
        val slotW = w / slots.toFloat()
        val barW = (slotW * 0.50f).coerceIn(context.dp(14).toFloat(), context.dp(32).toFloat())
        val rad = context.dp(8).toFloat()

        for (i in items.indices) {
            val s = items[i]
            val hrs = s.durationMinutes() / 60f
            val frac = (hrs / maxHrs).coerceIn(0.08f, 1f)
            val bh = plotH * frac
            val cx = slotW * (i + 0.5f)
            val top = topPad + plotH - bh

            barPaint.color = when {
                hrs >= 7.0f -> appTheme.accent
                hrs >= 5.5f -> appTheme.warning
                else -> appTheme.danger
            }
            rect.set(cx - barW * 0.5f, top, cx + barW * 0.5f, topPad + plotH)
            canvas.drawRoundRect(rect, rad, rad, barPaint)

            val hLabel = if (hrs >= 1f) String.format(Locale.US, "%.1fч", hrs) else "${s.durationMinutes()}м"
            canvas.drawText(hLabel, cx, top - context.dp(5), valPaint)
            val dLabel = dayFmt.format(Date(s.startMillis)).replaceFirstChar { it.uppercase() }
            canvas.drawText(dLabel, cx, h - context.dp(5), labelPaint)
        }
    }
}

/** Animated glowing breathing circle for the 4-7-8 sleep breathing guide. */
class BreathingCircleView(
    context: Context,
    private val accentColor: Int,
    private val ringBgColor: Int,
    private val textColor: Int
) : View(context) {
    var progress: Float = 0.25f
        set(value) {
            field = value.coerceIn(0.20f, 1f)
            invalidate()
        }
    var centerText: String = "4"
        set(value) {
            field = value
            invalidate()
        }

    private val outerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ringBgColor
        style = Paint.Style.FILL
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(55, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
        style = Paint.Style.FILL
    }
    private val innerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accentColor
        style = Paint.Style.FILL
    }
    private val txtPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textColor
        textSize = context.spToPx(34f)
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width * 0.5f
        val cy = height * 0.5f
        val maxR = minOf(width, height) * 0.45f
        if (maxR <= 0f) return

        canvas.drawCircle(cx, cy, maxR, outerPaint)
        val curR = maxR * (0.34f + 0.62f * progress)
        canvas.drawCircle(cx, cy, (curR * 1.14f).coerceAtMost(maxR), glowPaint)
        canvas.drawCircle(cx, cy, curR, innerPaint)

        val fm = txtPaint.fontMetrics
        val textY = cy - (fm.ascent + fm.descent) * 0.5f
        canvas.drawText(centerText, cx, textY, txtPaint)
    }
}

fun Context.showBreathing478Dialog(appTheme: AppTheme, darkNightStyle: Boolean = false) {
    val bgCard = if (darkNightStyle) Color.parseColor("#1B1511") else appTheme.surface
    val strokeCol = if (darkNightStyle) Color.parseColor("#2E241D") else appTheme.stroke
    val txtCol = if (darkNightStyle) Color.parseColor("#F3E8DC") else appTheme.text
    val mutedCol = if (darkNightStyle) Color.parseColor("#9B897A") else appTheme.muted
    val accCol = if (darkNightStyle) Color.parseColor("#D49B6A") else appTheme.accent
    val onAccCol = if (darkNightStyle) Color.parseColor("#1B1511") else appTheme.onAccent
    val ringBg = if (darkNightStyle) Color.parseColor("#271E18") else appTheme.surfaceHi

    val box = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
    }

    box.addView(labelCaps("ДЫХАНИЕ ДЛЯ СНА · 4-7-8", accCol, 10.5f))
    val phaseTitle = TextView(this).apply {
        text = "Спокойный вдох"
        setTextColor(txtCol)
        textSize = 21f
        setTypeface(null, Typeface.BOLD)
        gravity = Gravity.CENTER
        setPadding(0, dp(4), 0, dp(2))
    }
    box.addView(phaseTitle)

    val cycleSub = TextView(this).apply {
        text = "Цикл 1 · медленно вдыхай носом"
        setTextColor(mutedCol)
        textSize = 13f
        gravity = Gravity.CENTER
        setPadding(0, 0, 0, dp(16))
    }
    box.addView(cycleSub)

    val circle = BreathingCircleView(this, accCol, ringBg, onAccCol).apply {
        layoutParams = LinearLayout.LayoutParams(dp(188), dp(188)).apply {
            bottomMargin = dp(18)
        }
    }
    box.addView(circle)

    var dialogRef: Dialog? = null
    val closeBtn = TextView(this).apply {
        text = "Закончить"
        gravity = Gravity.CENTER
        setTextColor(txtCol)
        textSize = 14.5f
        setTypeface(null, Typeface.BOLD)
        background = roundedDrawable(ringBg, 15, strokeCol, 1)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(48)
        )
        setOnClickListener { dialogRef?.dismiss() }
    }
    box.addView(closeBtn)

    val dialog = Dialog(this)
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    val wrapper = FrameLayout(this).apply { setPadding(dp(18), dp(18), dp(18), dp(18)) }
    val card = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = roundedDrawable(bgCard, 26, strokeCol, 1)
        setPadding(dp(22), dp(22), dp(22), dp(20))
        addView(box)
    }
    wrapper.addView(
        card,
        FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        )
    )
    dialog.setContentView(wrapper)
    dialog.window?.apply {
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        setGravity(Gravity.CENTER)
    }
    dialog.setOnShowListener {
        dialog.window?.setLayout(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }
    dialogRef = dialog

    val handler = Handler(Looper.getMainLooper())
    val startMs = System.currentTimeMillis()
    var lastPhase = -1
    var active = true

    val animator = object : Runnable {
        override fun run() {
            if (!active) return
            val elapsed = System.currentTimeMillis() - startMs
            val cycleNum = (elapsed / 19_000L).toInt() + 1
            val inCycleMs = (elapsed % 19_000L).toInt()

            val phase: Int
            val secLeft: Int
            val frac: Float
            when {
                inCycleMs < 4000 -> {
                    phase = 0
                    secLeft = ((4000 - inCycleMs) / 1000) + 1
                    frac = inCycleMs / 4000f
                    phaseTitle.text = "Вдох носом"
                    cycleSub.text = "Цикл $cycleNum · мягко наполняй лёгкие"
                }
                inCycleMs < 11000 -> {
                    phase = 1
                    secLeft = ((11000 - inCycleMs) / 1000) + 1
                    frac = 1f
                    phaseTitle.text = "Задержка"
                    cycleSub.text = "Цикл $cycleNum · расслабь плечи и челюсть"
                }
                else -> {
                    phase = 2
                    secLeft = ((19000 - inCycleMs) / 1000) + 1
                    frac = 1f - ((inCycleMs - 11000) / 8000f)
                    phaseTitle.text = "Медленный выдох"
                    cycleSub.text = "Цикл $cycleNum · плавно выдыхай ртом"
                }
            }

            if (phase != lastPhase) {
                lastPhase = phase
                circle.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
            circle.progress = frac
            circle.centerText = secLeft.toString()
            handler.postDelayed(this, 33L)
        }
    }

    dialog.setOnDismissListener {
        active = false
        handler.removeCallbacks(animator)
    }
    dialog.show()
    handler.post(animator)
}
