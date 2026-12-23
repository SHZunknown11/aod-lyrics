package dev.aodlyrics

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** LRCLIB entries whose timings can't be real. All lyrics here are made-up placeholders. */
class BrokenTimingTest {
    private val song = NowPlaying("player", "Test Song", "Test Artist", "", 201_600L, null)
    private val realFetch = LrclibClient.fetch

    @After fun restore() { LrclibClient.fetch = realFetch }

    /** [count] placeholder lines spread evenly from [fromMs] to [toMs]. */
    private fun lines(count: Int, fromMs: Long, toMs: Long) =
        List(count) { LyricLine(fromMs + (toMs - fromMs) * it / (count - 1), "line ${it + 1}") }

    private val squeezed = lines(35, 61_560, 67_260)
    private val normal = lines(40, 13_480, 193_940)

    private fun entry(lines: List<LyricLine>, plain: String) = JSONObject()
        .put("trackName", song.title).put("artistName", song.artist).put("duration", 200.0)
        .put("plainLyrics", plain).put("syncedLyrics", LrclibClient.toLrc(lines))

    /** LRCLIB answers the exact match with [exact] and every search with [found]. */
    private fun lrclib(exact: JSONObject?, vararg found: JSONObject) {
        LrclibClient.fetch = { url ->
            when {
                "/search?" in url -> Http.Response(200, JSONArray(found.toList()).toString())
                exact != null -> Http.Response(200, exact.toString())
                else -> Http.Response(404, "")
            }
        }
    }

    private fun find() = LrclibClient.find(song, song.title, song.artist)

    // ---- The check itself --------------------------------------------------------------------

    @Test fun squeezedSongIsBroken() = assertTrue(LrcParser.hasBrokenTiming(squeezed))

    @Test fun blankLineAtTheEndDoesNotHideIt() =
        assertTrue(LrcParser.hasBrokenTiming(squeezed + LyricLine(199_000, "")))

    @Test fun normalSongIsFine() = assertFalse(LrcParser.hasBrokenTiming(normal))

    @Test fun fastRapIsFine() = assertFalse(LrcParser.hasBrokenTiming(lines(150, 10_000, 100_000)))

    @Test fun shortSongIsFine() = assertFalse(LrcParser.hasBrokenTiming(lines(12, 1_000, 20_000)))

    @Test fun longIntroAndOutroAreFine() = assertFalse(LrcParser.hasBrokenTiming(lines(20, 240_000, 270_000)))

    @Test fun shortLyricIsFine() = assertFalse(LrcParser.hasBrokenTiming(lines(9, 5_000, 6_000)))

    // ---- Choosing an entry -------------------------------------------------------------------

    @Test fun badExactMatchMovesOnToTheSearch() {
        lrclib(entry(squeezed, "bad"), entry(squeezed, "bad"), entry(normal, "good"))
        val l = find()!!
        assertEquals(40, l.synced.size)
        assertEquals(13_480L, l.synced.first().timeMs)
    }

    @Test fun badSearchResultIsSkippedForTheNextGoodOne() {
        lrclib(null, entry(squeezed, "bad"), entry(normal, "good"))
        assertEquals("good", find()!!.plain)
    }

    @Test fun onlyBadEntriesGivePlainLyrics() {
        lrclib(entry(squeezed, "plain words"), entry(squeezed, "plain words"))
        val l = find()
        assertNotNull(l)
        assertFalse(l!!.isSynced)
        assertEquals("plain words", l.plain)
    }

    // ---- Lyrics already saved on the phone ---------------------------------------------------

    @Test fun badSavedCopyIsFetchedAgain() =
        assertTrue(LyricsRepository.isBroken(Lyrics(squeezed, "words", "LRCLIB").toJson()))

    @Test fun goodSavedCopyIsKept() =
        assertFalse(LyricsRepository.isBroken(Lyrics(normal, "words", "LRCLIB").toJson()))

    @Test fun lyricsTheUserSyncedAreNeverFetchedAgain() {
        assertFalse(LyricsRepository.isBroken(Lyrics(squeezed, "words", "You").toJson().put("manual", true)))
        assertFalse(LyricsRepository.isBroken(Lyrics(squeezed, "words", "LRCLIB").toJson().put("manual", true)))
    }
}
