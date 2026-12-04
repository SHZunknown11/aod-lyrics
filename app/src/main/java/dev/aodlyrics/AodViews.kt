package dev.aodlyrics

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

const val DEFAULT_ACCENT = 0xFF8AB4FF.toInt()

/** Picks a bright, saturated colour from the album art, for glows and highlights. */
fun accentFrom(art: Bitmap?): Int {
    if (art == null) return DEFAULT_ACCENT
    return try {
        val src = if (art.config == Bitmap.Config.HARDWARE) art.copy(Bitmap.Config.ARGB_8888, false) else art
        val small = Bitmap.createScaledBitmap(src, 24, 24, true)
        val hsv = FloatArray(3)
        var best = DEFAULT_ACCENT
        var bestScore = -1f
        for (y in 0 until small.height) for (x in 0 until small.width) {
            Color.colorToHSV(small.getPixel(x, y), hsv)
            if (hsv[2] < 0.25f) continue
            val score = hsv[1] * hsv[2]
            if (score > bestScore) { bestScore = score; best = small.getPixel(x, y) }
        }
        if (bestScore < 0.08f) return DEFAULT_ACCENT // grey/black art
        Color.colorToHSV(best, hsv)
        hsv[1] = hsv[1].coerceIn(0.35f, 0.8f)
        hsv[2] = hsv[2].coerceAtLeast(0.92f)
        Color.HSVToColor(hsv)
    } catch (e: Exception) {
        DEFAULT_ACCENT
    }
}

fun withAlpha(color: Int, alpha: Int) = (color and 0x00FFFFFF) or (alpha.coerceIn(0, 255) shl 24)

/**
 * Text that fills with colour left-to-right (line by line) as it is sung, with a soft glow.
 * [progress] goes from 0 to 1 over the duration of the lyric line.
 */
class KaraokeTextView(context: Context) : TextView(context) {
    var progress = 0f
        set(value) {
            val v = value.coerceIn(0f, 1f)
            if (abs(v - field) < 0.002f) return
            field = v
            invalidate()
        }

    var fillColor = Color.WHITE
        set(value) { field = value; fillShader = solid(value); invalidate() }
    var glowColor = DEFAULT_ACCENT
    var glowRadius = 18f

    private var fillShader: Shader = solid(Color.WHITE)

    private fun solid(c: Int): Shader = LinearGradient(0f, 0f, 1f, 0f, c, c, Shader.TileMode.CLAMP)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas) // the not-yet-sung text, in the normal (dim) text colour
        val layout = layout ?: return
        if (progress <= 0f) return

        var total = 0f
        for (i in 0 until layout.lineCount) total += layout.getLineRight(i) - layout.getLineLeft(i)
        var remaining = progress * total
        val dx = totalPaddingLeft.toFloat()
        val dy = totalPaddingTop.toFloat()
        val feather = textSize * 0.9f

        for (i in 0 until layout.lineCount) {
            if (remaining <= 0f) break
            val left = dx + layout.getLineLeft(i)
            val width = layout.getLineRight(i) - layout.getLineLeft(i)
            val fill = minOf(remaining, width)
            remaining -= width
            val edge = left + fill
            val done = fill >= width
            val top = dy + layout.getLineTop(i) - if (i == 0) glowRadius else 0f
            val bottom = dy + layout.getLineBottom(i) + if (i == layout.lineCount - 1) glowRadius else 0f

            // Sung part: solid colour with a glow.
            val solidEnd = if (done) edge + glowRadius else edge - feather
            if (solidEnd > left) {
                canvas.save()
                canvas.clipRect(left - glowRadius, top, solidEnd, bottom)
                paint.shader = fillShader
                paint.setShadowLayer(glowRadius, 0f, 0f, withAlpha(glowColor, 140))
                super.onDraw(canvas)
                paint.clearShadowLayer()
                paint.shader = null
                canvas.restore()
            }
            // The word being sung right now: colour fades in softly instead of a hard cut.
            if (!done) {
                canvas.save()
                canvas.clipRect(maxOf(edge - feather, left - glowRadius), top, edge, bottom)
                paint.shader = LinearGradient(edge - feather, 0f, edge, 0f, fillColor, withAlpha(fillColor, 0), Shader.TileMode.CLAMP)
                super.onDraw(canvas)
                paint.shader = null
                canvas.restore()
            }
        }
    }
}

/**
 * Pure black with two soft, slowly drifting and breathing glows in the song's colour.
 * Redraws at most ~30 times a second to keep the battery cost low.
 */
class GlowBackgroundView(context: Context) : View(context) {
    var color = DEFAULT_ACCENT
        set(value) { field = value; rebuild(); invalidate() }
    var animate = true

    private val paint1 = Paint(Paint.ANTI_ALIAS_FLAG)
    private val paint2 = Paint(Paint.ANTI_ALIAS_FLAG)
    private val m1 = Matrix()
    private val m2 = Matrix()
    private var phase = 0f
    private var lastFrame = 0L

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 14_000
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            val now = SystemClock.uptimeMillis()
            if (now - lastFrame >= 33) {
                lastFrame = now
                phase = it.animatedValue as Float
                invalidate()
            }
        }
    }

    private fun rebuild() {
        if (width == 0) return
        val r1 = width * 0.95f
        val r2 = width * 0.75f
        paint1.shader = RadialGradient(0f, 0f, r1, intArrayOf(withAlpha(color, 70), withAlpha(color, 18), 0), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        paint2.shader = RadialGradient(0f, 0f, r2, intArrayOf(withAlpha(color, 55), withAlpha(color, 12), 0), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = rebuild()

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (animate) animator.start()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    fun setRunning(run: Boolean) {
        if (run && animate) { if (!animator.isStarted) animator.start() else animator.resume() } else animator.pause()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Color.BLACK)
        val w = width.toFloat()
        val h = height.toFloat()
        val a = (phase * 2 * Math.PI).toFloat()
        val breathe = 0.75f + 0.25f * sin(a * 2)

        m1.setTranslate(w * (0.5f + 0.22f * sin(a)), h * (0.62f + 0.06f * cos(a)))
        paint1.shader?.setLocalMatrix(m1)
        paint1.alpha = (255 * breathe).toInt()
        canvas.drawRect(0f, 0f, w, h, paint1)

        m2.setTranslate(w * (0.5f - 0.28f * cos(a + 1f)), h * (0.70f + 0.05f * sin(a * 2 + 0.5f)))
        paint2.shader?.setLocalMatrix(m2)
        paint2.alpha = (255 * (1.5f - breathe)).toInt().coerceIn(0, 255)
        canvas.drawRect(0f, 0f, w, h, paint2)
    }
}
