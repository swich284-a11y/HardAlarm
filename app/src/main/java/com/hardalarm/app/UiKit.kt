package com.hardalarm.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.TextView

/** Shared palette and drawing helpers for the "Aurora night" look. */
object Palette {
    val bg = Color.parseColor("#08080F")
    val bgGlowA = Color.parseColor("#2A1550")
    val bgGlowB = Color.parseColor("#4A1030")
    val surface = Color.parseColor("#14141F")
    val surfaceHi = Color.parseColor("#1F1F30")
    val stroke = Color.parseColor("#2C2C42")
    val accent = Color.parseColor("#FF5E7A")
    val accentDeep = Color.parseColor("#D92E5C")
    val violet = Color.parseColor("#8B5CF6")
    val success = Color.parseColor("#34D399")
    val warning = Color.parseColor("#FBBF24")
    val danger = Color.parseColor("#FB7185")
    val text = Color.parseColor("#F4F4FB")
    val muted = Color.parseColor("#8A8AA6")
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

fun Context.roundedDrawable(fill: Int, radiusDp: Int, strokeColor: Int = 0, strokeDp: Int = 0): GradientDrawable {
    val d = resources.displayMetrics.density
    return GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusDp * d
        setColor(fill)
        if (strokeColor != 0) setStroke((strokeDp.coerceAtLeast(1) * d).toInt(), strokeColor)
    }
}

fun Context.roundedBg(fill: Int, radius: Int = 16, stroke: Int = 0): GradientDrawable =
    roundedDrawable(fill, radius, stroke, 1)

fun Context.gradientDrawable(colors: IntArray, radiusDp: Int, strokeColor: Int = 0, strokeDp: Int = 0): GradientDrawable {
    val d = resources.displayMetrics.density
    return GradientDrawable(GradientDrawable.Orientation.TL_BR, colors).apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusDp * d
        if (strokeColor != 0) setStroke((strokeDp.coerceAtLeast(1) * d).toInt(), strokeColor)
    }
}

/** Soft radial glow backdrop instead of a flat black screen. */
class GlowBackground(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var shaderA: Shader? = null
    private var shaderB: Shader? = null

    init {
        setWillNotDraw(false)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        val r1 = w * 0.95f
        shaderA = RadialGradient(
            w * 1.02f, h * 0.04f, r1,
            intArrayOf(Palette.bgGlowA, Color.TRANSPARENT),
            floatArrayOf(0f, 1f), Shader.TileMode.CLAMP
        )
        val r2 = w * 0.9f
        shaderB = RadialGradient(
            -w * 0.1f, h * 0.55f, r2,
            intArrayOf(Palette.bgGlowB, Color.TRANSPARENT),
            floatArrayOf(0f, 1f), Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Palette.bg)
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

fun Context.labelCaps(text: String, color: Int = Palette.muted, sizeSp: Float = 11f): TextView =
    TextView(this).apply {
        this.text = text
        setTextColor(color)
        textSize = sizeSp
        letterSpacing = 0.14f
        setTypeface(null, Typeface.BOLD)
        includeFontPadding = false
    }
