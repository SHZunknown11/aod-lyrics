package dev.aodlyrics

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt

/** Free, open synced-lyrics database: https://lrclib.net */
object LrclibClient {
    private const val BASE = "https://lrclib.net/api"
    private val headers = mapOf("User-Agent" to "AodLyrics/0.1 (personal project; Android)")

    private class Hit(val synced: String?, val plain: String?, val durationSec: Double, val instrumental: Boolean)

    /** Returns null if nothing usable was found. Throws IOException when offline. */
    fun find(np: NowPlaying, title: String, artist: String): Lyrics? {
        val durSec = np.durationMs / 1000.0
        val hits = mutableListOf<Hit>()
        val tries = linkedSetOf(np.title.trim() to np.artist.trim(), title to artist)
            .filter { it.first.isNotBlank() }

        // 1. Exact match (needs the duration).
        if (durSec > 0) {
            for ((t, a) in tries) {
                getExact(t, a, np.album, durSec)?.let { hits += it }
                if (hits.any { it.synced != null }) break
            }
        }
        // 2. Search by title + artist.
        if (pick(hits, durSec)?.synced == null) {
            for ((t, a) in tries) {
                val q = "track_name=${Http.enc(t)}" + if (a.isNotBlank()) "&artist_name=${Http.enc(a)}" else ""
                hits += search(q)
                if (pick(hits, durSec)?.synced != null) break
            }
        }
        // 3. Loose search.
        if (pick(hits, durSec)?.synced == null) {
            hits += search("q=" + Http.enc("$title ${TitleCleaner.primaryArtist(artist)}".trim()))
        }

        val best = pick(hits, durSec) ?: return null
        val synced = best.synced?.let { LrcParser.parse(it) }.orEmpty()
        return when {
            synced.isNotEmpty() -> Lyrics(synced, best.plain, "LRCLIB")
            best.instrumental -> Lyrics(emptyList(), "♪ Instrumental ♪", "LRCLIB")
            best.plain != null -> Lyrics(emptyList(), best.plain, "LRCLIB")
            else -> null
        }
    }

    private fun getExact(t: String, a: String, album: String, durSec: Double): Hit? {
        var url = "$BASE/get?track_name=${Http.enc(t)}&artist_name=${Http.enc(a)}&duration=${durSec.roundToInt()}"
        if (album.isNotBlank()) url += "&album_name=${Http.enc(album)}"
        val r = Http.request(url, headers = headers)
        if (r.code != 200) return null
        return runCatching { parseHit(JSONObject(r.body)) }.getOrNull()
    }

    private fun search(query: String): List<Hit> {
        val r = Http.request("$BASE/search?$query", headers = headers)
        if (r.code != 200) return emptyList()
        val arr = runCatching { JSONArray(r.body) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let { parseHit(it) } }
    }

    private fun parseHit(o: JSONObject) = Hit(
        synced = o.str("syncedLyrics"),
        plain = o.str("plainLyrics"),
        durationSec = o.optDouble("duration", 0.0).let { if (it.isNaN()) 0.0 else it },
        instrumental = o.optBoolean("instrumental", false),
    )

    /** Prefer synced lyrics, then the closest duration (within 4 s). */
    private fun pick(hits: List<Hit>, durSec: Double): Hit? {
        val usable = hits.filter { it.synced != null || it.plain != null || it.instrumental }
        val ok = if (durSec > 0) usable.filter { it.durationSec <= 0 || abs(it.durationSec - durSec) <= 4 } else usable
        return ok.sortedWith(
            compareBy<Hit>({ if (it.synced != null) 0 else 1 }, { if (durSec > 0) abs(it.durationSec - durSec) else 0.0 })
        ).firstOrNull()
    }
}
