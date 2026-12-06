package dev.aodlyrics

import android.graphics.Typeface
import android.os.Build

/** Font weights. Exact weights need Android 9; older phones get the nearest of regular/bold. */
object Fonts {
    fun weight(w: Int): Typeface = when {
        Build.VERSION.SDK_INT >= 28 -> Typeface.create(Typeface.DEFAULT, w, false)
        w >= 600 -> Typeface.DEFAULT_BOLD
        w <= 300 -> Typeface.create("sans-serif-light", Typeface.NORMAL)
        else -> Typeface.DEFAULT
    }
}
