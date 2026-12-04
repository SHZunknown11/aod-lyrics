package dev.aodlyrics

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

/** Finds lyrics once per song, then keeps them on the phone (works offline afterwards). */
class LyricsRepository(context: Context) {

    companion object {
        private const val TAG = "AodLyrics"
        private const val RETRY_NOT_FOUND_MS = 24 * 60 * 60 * 1000L

        fun clearCache(context: Context) {
            File(context.filesDir, "lyrics").listFiles()?.forEach { it.delete() }
        }
    }

    private val dir = File(context.filesDir, "lyrics").apply { mkdirs() }
    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    /** [callback] runs on the main thread with the lyrics (or null) and a status message. */
    fun load(np: NowPlaying, force: Boolean, callback: (Lyrics?, String) -> Unit) {
        executor.execute {
            val (lyrics, message) = fetch(np, force)
            main.post { callback(lyrics, message) }
        }
    }

    private fun fetch(np: NowPlaying, force: Boolean): Pair<Lyrics?, String> {
        val file = File(dir, np.cacheKey + ".json")
        if (!force && file.exists()) {
            try {
                val o = JSONObject(file.readText())
                if (o.optBoolean("notFound")) {
                    if (System.currentTimeMillis() - o.optLong("at") < RETRY_NOT_FOUND_MS) {
                        return null to "No lyrics found for this song"
                    }
                } else {
                    val saved = Lyrics.fromJson(o)
                    return saved to "${label(saved)} (saved)"
                }
            } catch (e: Exception) {
                Log.w(TAG, "Bad cache file, refetching", e)
            }
        }

        val (title, artist) = TitleCleaner.clean(np.title, np.artist)
        Log.i(TAG, "Searching lyrics: '$title' by '$artist' (${np.durationMs / 1000}s) [raw: '${np.title}' / '${np.artist}']")

        var result: Lyrics? = null
        var networkError = false
        try {
            result = LrclibClient.find(np, title, artist)
        } catch (e: IOException) {
            networkError = true
            Log.w(TAG, "LRCLIB unreachable", e)
        } catch (e: Exception) {
            Log.w(TAG, "LRCLIB failed", e)
        }

        if ((result == null || !result.isSynced) && Prefs.ytFallback) {
            try {
                val yt = YtMusicClient.find(np, title, artist)
                if (yt != null && (yt.isSynced || result == null)) result = yt
            } catch (e: IOException) {
                networkError = true
                Log.w(TAG, "YouTube Music unreachable", e)
            } catch (e: Exception) {
                Log.w(TAG, "YouTube Music lyrics failed", e)
            }
        }

        if (result != null) {
            file.writeText(result.toJson().toString())
            return result to label(result)
        }
        if (networkError) return null to "Couldn't reach the lyrics server. Check your internet."
        file.writeText(JSONObject().put("notFound", true).put("at", System.currentTimeMillis()).toString())
        return null to "No lyrics found for this song"
    }

    private fun label(l: Lyrics) =
        if (l.isSynced) "Synced lyrics from ${l.source}"
        else "Only unsynced lyrics (${l.source}), so they can't follow the song"
}
