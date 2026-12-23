package dev.aodlyrics

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.roundToInt

/** Free, open synced-lyrics database: https://lrclib.net */
object LrclibClient {
    // The address can be switched from the dashboard (https only) if LRCLIB ever moves.
    private val BASE get() = RemoteConfig.lrclibBase + "/api"
    private val headers = mapOf("User-Agent" to "AodLyrics (https://github.com/SHZunknown11/aod-lyrics)")

    /** Fetches a page; tests replace it with made-up answers. */
    internal var fetch: (String) -> Http.Response = { Http.request(it, headers = headers) }

    private class Hit(
        val track: String,
        val artist: String,
        val synced: String?,
        val plain: String?,
        val durationSec: Double,
        val instrumental: Boolean,
    )

    /**
     * Tries several spellings and searches until it finds synced lyrics whose title and length
     * fit the song. Returns null if nothing usable was found. Throws IOException when offline.
     */
    fun find(np: NowPlaying, title: String, artist: String): Lyrics? {
        val durSec = np.durationMs / 1000.0
        val titles = linkedSetOf(title, np.title.trim()).filter { it.isNotBlank() }
        val artists = linkedSetOf(artist, np.artist.trim(), TitleCleaner.primaryArtist(artist)).filter { it.isNotBlank() }
        val hits = mutableListOf<Hit>()
        fun good() = pick(hits, durSec, titles, artists)?.synced != null

        // 1. Exact match on title + artist + length.
        if (durSec > 0) {
            for (t in titles) for (a in artists.take(2)) {
                getExact(t, a, np.album, durSec)?.let { hits += it }
                if (good()) return build(hits, durSec, titles, artists)
            }
        }
        // 2. Title + artist search.
        for (t in titles) for (a in artists.take(2)) {
            hits += search("track_name=${Http.enc(t)}&artist_name=${Http.enc(a)}")
            if (good()) return build(hits, durSec, titles, artists)
        }
        // 3. Title only; the length check keeps out other songs with the same name.
        for (t in titles) {
            hits += search("track_name=${Http.enc(t)}")
            if (good()) return build(hits, durSec, titles, artists)
        }
        // 4. Free text, including a Latin spelling for Persian-script titles and the reverse case
        //    where the uploader put "Artist - Title" in the track name.
        val mainArtist = artists.firstOrNull().orEmpty()
        val queries = linkedSetOf("$title $mainArtist", "$mainArtist $title")
        if (TextMatch.isRtl(title + artist)) {
            queries += "${TextMatch.toFinglish(title)} ${TextMatch.toFinglish(mainArtist)}".trim()
            queries += TextMatch.toFinglish(title)
        }
        for (q in queries) {
            hits += search("q=${Http.enc(q.trim())}")
            if (good()) break
        }
        return build(hits, durSec, titles, artists)
    }

    private fun build(hits: List<Hit>, durSec: Double, titles: List<String>, artists: List<String>): Lyrics? {
        val best = pick(hits, durSec, titles, artists) ?: return null
        val synced = best.synced?.let { LrcParser.parse(it) }.orEmpty()
        return when {
            synced.isNotEmpty() -> Lyrics(synced, best.plain, "LRCLIB")
            best.instrumental -> Lyrics(emptyList(), "Instrumental", "LRCLIB")
            best.plain != null -> Lyrics(emptyList(), best.plain, "LRCLIB")
            else -> null
        }
    }

    private fun getExact(t: String, a: String, album: String, durSec: Double): Hit? {
        var url = "$BASE/get?track_name=${Http.enc(t)}&artist_name=${Http.enc(a)}&duration=${durSec.roundToInt()}"
        if (album.isNotBlank()) url += "&album_name=${Http.enc(album)}"
        val r = fetch(url)
        if (r.code >= 500 || r.code == 429) apiError("lrclib", r.code)
        if (r.code != 200) return null
        return runCatching { parseHit(JSONObject(r.body)) }.getOrNull()
    }

    private fun search(query: String): List<Hit> {
        val r = fetch("$BASE/search?$query")
        if (r.code >= 500 || r.code == 429) apiError("lrclib", r.code)
        if (r.code != 200) return emptyList()
        val arr = runCatching { JSONArray(r.body) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let { parseHit(it) } }
    }

    /** Counts server failures for diagnostics (which server and the status code only). */
    private fun apiError(what: String, code: Int) =
        Telemetry.track("api_error", JSONObject().put("what", what).put("code", code))

    private fun parseHit(o: JSONObject) = Hit(
        track = o.optString("trackName"),
        artist = o.optString("artistName"),
        // Impossible timings count as not synced, so the search goes on to the next entry.
        synced = o.str("syncedLyrics")?.takeUnless { LrcParser.hasBrokenTiming(LrcParser.parse(it)) },
        plain = o.str("plainLyrics"),
        durationSec = o.optDouble("duration", 0.0).let { if (it.isNaN()) 0.0 else it },
        instrumental = o.optBoolean("instrumental", false),
    )

    /**
     * A result counts only if its length is within 4 s (when known) and its title matches,
     * or its artist matches and its length is within 2 s. Best: synced, closest title, closest length.
     */
    private fun pick(hits: List<Hit>, durSec: Double, titles: List<String>, artists: List<String>): Hit? {
        data class Scored(val hit: Hit, val titleSim: Float, val diff: Double)
        val scored = hits.filter { it.synced != null || it.plain != null || it.instrumental }.mapNotNull { h ->
            val diff = if (durSec > 0 && h.durationSec > 0) abs(h.durationSec - durSec) else 0.0
            if (diff > 4) return@mapNotNull null
            // "Googoosh - Parandeh" as a track name should still match the title "Parandeh".
            val trackNames = listOf(h.track, h.track.substringAfter(" - ", h.track))
            val titleSim = titles.maxOfOrNull { t -> trackNames.maxOf { TextMatch.similarity(it, t) } } ?: 0f
            val artistSim = artists.maxOfOrNull { a -> maxOf(TextMatch.similarity(h.artist, a), TextMatch.similarity(h.track, a)) } ?: 0f
            val ok = titleSim >= 0.5f || (artistSim >= 0.5f && diff <= 2 && durSec > 0)
            if (ok) Scored(h, titleSim, diff) else null
        }
        return scored.sortedWith(
            compareBy<Scored>({ if (it.hit.synced != null) 0 else 1 }, { -it.titleSim }, { it.diff })
        ).firstOrNull()?.hit
    }

    // ---- Sharing lyrics you synced ----------------------------------------------------------

    /**
     * Uploads lyrics to LRCLIB so other people get them too. LRCLIB asks for a small
     * proof-of-work instead of an account; solving it takes a few seconds to a minute.
     * Returns true on success.
     */
    fun publish(title: String, artist: String, album: String, durationSec: Int, plain: String, lrc: String): Boolean {
        val ch = Http.request("$BASE/request-challenge", "POST", "", headers)
        if (ch.code !in 200..299) return false
        val o = JSONObject(ch.body)
        val prefix = o.getString("prefix")
        val target = hexToBytes(o.getString("target"))
        val nonce = solve(prefix, target) ?: return false

        val body = JSONObject()
            .put("trackName", title)
            .put("artistName", artist)
            .put("albumName", album.ifBlank { title })
            .put("duration", durationSec)
            .put("plainLyrics", plain)
            .put("syncedLyrics", lrc)
        val res = Http.request(
            "$BASE/publish", "POST", body.toString(),
            headers + mapOf("Content-Type" to "application/json", "X-Publish-Token" to "$prefix:$nonce")
        )
        return res.code in 200..299
    }

    private fun solve(prefix: String, target: ByteArray): Long? {
        val sha = MessageDigest.getInstance("SHA-256")
        for (nonce in 0L until 50_000_000L) {
            val hash = sha.digest((prefix + nonce).toByteArray())
            if (lessOrEqual(hash, target)) return nonce
        }
        return null
    }

    private fun lessOrEqual(a: ByteArray, b: ByteArray): Boolean {
        for (i in a.indices) {
            val x = a[i].toInt() and 0xFF
            val y = b.getOrNull(i)?.toInt()?.and(0xFF) ?: return true
            if (x != y) return x < y
        }
        return true
    }

    private fun hexToBytes(hex: String) = ByteArray(hex.length / 2) {
        hex.substring(it * 2, it * 2 + 2).toInt(16).toByte()
    }

    /** Formats lines as LRC text: "[mm:ss.xx]line". */
    fun toLrc(lines: List<LyricLine>): String = lines.joinToString("\n") {
        val cs = it.timeMs / 10
        "[%02d:%02d.%02d]%s".format(cs / 6000, (cs / 100) % 60, cs % 100, it.text)
    }
}
