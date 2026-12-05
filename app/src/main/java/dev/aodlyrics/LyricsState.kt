package dev.aodlyrics

import android.graphics.Bitmap
import java.util.concurrent.CopyOnWriteArrayList

/** Shared, in-memory state. Written by the engine on the main thread, read by the screens. */
object LyricsState {
    var nowPlaying: NowPlaying? = null
    var lyrics: Lyrics? = null
    var index = -1

    /** The lyrics cut into pieces short enough for the AOD line, and the current piece. */
    var aodSegments: List<LyricLine> = emptyList()
    var aodIndex = -1
    var isPlaying = false
    var status = "Waiting for music"
    var art: Bitmap? = null
    var accent: Int = DEFAULT_ACCENT

    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    fun addListener(l: () -> Unit) { listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }
    fun changed() = listeners.forEach { it() }

    val currentLine: String?
        get() = lyrics?.synced?.getOrNull(index)?.text?.ifBlank { "♪" }

    val nextLine: String?
        get() = lyrics?.synced?.getOrNull(index + 1)?.text?.ifBlank { "♪" }
}
