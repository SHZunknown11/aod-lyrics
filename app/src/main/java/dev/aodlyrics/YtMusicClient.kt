package dev.aodlyrics

import org.json.JSONArray
import org.json.JSONObject

/**
 * EXPERIMENTAL, UNOFFICIAL. Reads lyrics the way the YouTube Music app does, through
 * YouTube's internal API. It can break whenever YouTube changes things, and it goes
 * against YouTube's terms, so it is off by default and only meant for personal use.
 * The Play Store version never uses it.
 */
object YtMusicClient {
    private const val BASE = "https://music.youtube.com/youtubei/v1"
    private const val WEB_VERSION = "1.20241127.01.00"
    private const val ANDROID_VERSION = "7.27.52"
    private val videoIdRegex = Regex("^[A-Za-z0-9_-]{11}$")

    fun find(np: NowPlaying, title: String, artist: String): Lyrics? {
        val videoId = np.mediaId?.takeIf { videoIdRegex.matches(it) }
            ?: searchVideoId("$title ${TitleCleaner.primaryArtist(artist)}".trim())
            ?: return null

        val next = post("next", JSONObject().put("videoId", videoId), web = true) ?: return null
        val browseId = findValue(next) { k, v -> k == "browseId" && v is String && v.startsWith("MPLYt") } as? String
            ?: return null

        // The Android client returns time-synced lyrics when YouTube has them.
        post("browse", JSONObject().put("browseId", browseId), web = false)
            ?.let { parseTimed(it) }
            ?.let { return it }

        val web = post("browse", JSONObject().put("browseId", browseId), web = true) ?: return null
        return parsePlain(web)
    }

    private fun searchVideoId(query: String): String? {
        val res = post("search", JSONObject().put("query", query), web = true) ?: return null
        return findValue(res) { k, v -> k == "videoId" && v is String && videoIdRegex.matches(v) } as? String
    }

    private fun post(endpoint: String, body: JSONObject, web: Boolean): JSONObject? {
        val client = JSONObject()
            .put("clientName", if (web) "WEB_REMIX" else "ANDROID_MUSIC")
            .put("clientVersion", if (web) WEB_VERSION else ANDROID_VERSION)
            .put("hl", "en")
            .put("gl", "IN")
        if (!web) client.put("androidSdkVersion", 34)
        body.put("context", JSONObject().put("client", client))

        val headers = mutableMapOf("Content-Type" to "application/json")
        if (web) {
            headers["User-Agent"] = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36"
            headers["Origin"] = "https://music.youtube.com"
            headers["Referer"] = "https://music.youtube.com/"
        } else {
            headers["User-Agent"] = "com.google.android.apps.youtube.music/$ANDROID_VERSION (Linux; U; Android 14)"
        }
        val r = Http.request("$BASE/$endpoint?prettyPrint=false", "POST", body.toString(), headers)
        if (r.code != 200) return null
        return runCatching { JSONObject(r.body) }.getOrNull()
    }

    private fun parseTimed(root: JSONObject): Lyrics? {
        val arr = findValue(root) { k, v -> k == "timedLyricsData" && v is JSONArray } as? JSONArray ?: return null
        val lines = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val start = o.optJSONObject("cueRange")?.optString("startTimeMilliseconds")?.toLongOrNull()
                ?: return@mapNotNull null
            LyricLine(start, o.optString("lyricLine").trim())
        }.sortedBy { it.timeMs }
        if (lines.none { it.text.isNotEmpty() }) return null
        return Lyrics(lines, lines.joinToString("\n") { it.text }, "YouTube Music")
    }

    private fun parsePlain(root: JSONObject): Lyrics? {
        val shelf = findValue(root) { k, v -> k == "musicDescriptionShelfRenderer" && v is JSONObject } as? JSONObject
            ?: return null
        val runs = shelf.optJSONObject("description")?.optJSONArray("runs") ?: return null
        val text = (0 until runs.length()).joinToString("") { runs.optJSONObject(it)?.optString("text").orEmpty() }.trim()
        return if (text.isEmpty()) null else Lyrics(emptyList(), text, "YouTube Music")
    }

    /** Depth-first search through the (huge, ever-changing) JSON for the first matching key. */
    private fun findValue(node: Any?, match: (String, Any) -> Boolean): Any? {
        when (node) {
            is JSONObject -> {
                val keys = node.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = node.opt(k) ?: continue
                    if (match(k, v)) return v
                    findValue(v, match)?.let { return it }
                }
            }
            is JSONArray -> for (i in 0 until node.length()) {
                findValue(node.opt(i), match)?.let { return it }
            }
        }
        return null
    }
}
