package dev.aodlyrics

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/** Testing over USB only (protected by the DUMP permission, see the manifest). */
class DebugReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Prefs.init(context)
        val engine = LyricsListenerService.engine
        intent.getStringExtra("set_mode")?.let {
            if (it in listOf(Prefs.MODE_NOTIFICATION, Prefs.MODE_MEDIA, Prefs.MODE_FAKE_AOD)) {
                Prefs.displayMode = it
                engine?.onSettingsChanged()
            }
        }
        intent.getStringExtra("show_when")?.let {
            if (it == Prefs.SHOW_ALWAYS || it == Prefs.SHOW_ON_WAKE) Prefs.showWhen = it
        }
        if (intent.getBooleanExtra("repeat_one", false)) engine?.setRepeatOne()
        if (intent.getBooleanExtra("play", false)) engine?.controller?.transportControls?.play()
        if (intent.getBooleanExtra("pause", false)) engine?.controller?.transportControls?.pause()
        if (intent.hasExtra("seek_ms")) engine?.controller?.transportControls?.seekTo(intent.getLongExtra("seek_ms", 0L))
        if (intent.getBooleanExtra("search_again", false)) engine?.searchAgain()
        val np = LyricsState.nowPlaying
        val l = LyricsState.lyrics
        val report = "engine=${engine != null} mode=${Prefs.displayMode} show=${Prefs.showWhen} suppressed=${LyricsEngine.suppressed} player=${np?.packageName} " +
            "song='${np?.title}' artist='${np?.artist}' durMs=${np?.durationMs} playing=${LyricsState.isPlaying} " +
            "line=${LyricsState.index}/${l?.synced?.size ?: 0} source=${l?.source} estimated=${l?.estimated} " +
            "status='${LyricsState.status}' current='${LyricsState.currentLine}'"
        Log.i("AodLyrics", "Debug: $report")
        // "adb shell am broadcast" prints this, so tests can read the app's state directly.
        resultData = report
    }
}
