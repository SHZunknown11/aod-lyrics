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

        /** Saves lyrics the user synced by hand; they win over anything found online. */
        fun saveManual(context: Context, np: NowPlaying, lyrics: Lyrics) {
            val dir = File(context.filesDir, "lyrics").apply { mkdirs() }
            File(dir, np.cacheKey + ".json").writeText(lyrics.toJson().put("manual", true).toString())
        }

        /** Saved LRCLIB lyrics with impossible timings (never ones the user synced): fetch again. */
        internal fun isBroken(o: JSONObject): Boolean =
            !o.optBoolean("manual") && o.optString("source") == "LRCLIB" &&
                LrcParser.hasBrokenTiming(Lyrics.fromJson(o).synced)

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
            val (found, message) = fetch(np, force)
            val (lyrics, msg) = withEstimate(found, message, np)
            main.post { callback(lyrics, msg) }
        }
    }

    /** Plain lyrics only: guess the timing (if allowed) so they can still follow the song. */
    private fun withEstimate(l: Lyrics?, message: String, np: NowPlaying): Pair<Lyrics?, String> {
        if (l == null || l.isSynced || !Prefs.estimateTiming) return l to message
        val plain = l.plain ?: return l to message
        if (plain == "Instrumental") return l to message
        val lines = estimateTiming(plain, np.durationMs)
        if (lines.isEmpty()) return l to message
        return l.copy(synced = lines, estimated = true) to "Approximate timing (only plain lyrics found). Use Sync to fix it."
    }



    private fun fetch(np: NowPlaying, force: Boolean): Pair<Lyrics?, String> {
        val file = File(dir, np.cacheKey + ".json")
        // Lyrics you synced yourself are never thrown away by "Search again"
        // unless the search finds properly synced lyrics.
        val manual = runCatching {
            JSONObject(file.readText()).takeIf { it.optBoolean("manual") }?.let { Lyrics.fromJson(it) }
        }.getOrNull()
        var brokenCopy: Lyrics? = null
        if (!force && file.exists()) {
            try {
                val o = JSONObject(file.readText())
                if (o.optBoolean("notFound")) {
                    if (System.currentTimeMillis() - o.optLong("at") < RETRY_NOT_FOUND_MS) {
                        return null to "No lyrics found for this song"
                    }
                } else if (isBroken(o)) {
                    Log.i(TAG, "Saved lyrics have broken timings, refetching")
                    brokenCopy = Lyrics.fromJson(o).copy(synced = emptyList()).takeIf { it.plain != null }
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

        if ((result == null || !result.isSynced) && Prefs.ytFallback && !BuildConfig.PLAY) {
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

        if (manual != null && (result == null || !result.isSynced)) return manual to label(manual)
        if (result != null) {
            file.writeText(result.toJson().toString())
            return result to label(result)
        }
        // Offline or nothing better yet: keep the saved words, and look again next time.
        if (brokenCopy != null) return brokenCopy to label(brokenCopy)
        if (networkError) return null to "Couldn't reach the lyrics server. Check your internet."
        file.writeText(JSONObject().put("notFound", true).put("at", System.currentTimeMillis()).toString())
        return null to "No lyrics found for this song"
    }

    private fun label(l: Lyrics) =
        if (l.source == "You") "Synced by you"
        else if (l.isSynced) "Synced lyrics from ${l.source}"
        else "Only unsynced lyrics (${l.source}), so they can't follow the song"
}
