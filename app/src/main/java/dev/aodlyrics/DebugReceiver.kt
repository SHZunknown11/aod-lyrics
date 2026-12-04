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
        if (intent.getBooleanExtra("repeat_one", false)) engine?.setRepeatOne()
        if (intent.getBooleanExtra("play", false)) engine?.controller?.transportControls?.play()
        if (intent.getBooleanExtra("pause", false)) engine?.controller?.transportControls?.pause()
        if (intent.hasExtra("seek_ms")) engine?.controller?.transportControls?.seekTo(intent.getLongExtra("seek_ms", 0L))
        if (intent.getBooleanExtra("search_again", false)) engine?.searchAgain()
        Log.i("AodLyrics", "Debug: engine=${engine != null} mode=${Prefs.displayMode} " +
            "song=${LyricsState.nowPlaying?.title} playing=${LyricsState.isPlaying} line=${LyricsState.index} status=${LyricsState.status}")
    }
}
