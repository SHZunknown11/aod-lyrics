package dev.aodlyrics

import android.graphics.Bitmap
import android.graphics.Color

const val DEFAULT_ACCENT = 0xFF8AB4FF.toInt()

/** Picks a bright, saturated colour from the album art (used to tint the notification). */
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

