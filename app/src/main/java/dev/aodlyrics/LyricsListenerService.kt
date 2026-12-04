package dev.aodlyrics

import android.content.ComponentName
import android.service.notification.NotificationListenerService
import android.util.Log

/**
 * Android starts and keeps this running once "notification access" is granted.
 * We don't read anyone's notifications: the access is only needed to see which
 * song YouTube Music is playing and where it is in the song.
 */
class LyricsListenerService : NotificationListenerService() {

    companion object {
        @Volatile var engine: LyricsEngine? = null
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        Prefs.init(this)
        engine?.stop()
        engine = LyricsEngine(this, ComponentName(this, LyricsListenerService::class.java)).also { it.start() }
    }

    override fun onListenerDisconnected() {
        Log.w("AodLyrics", "Listener disconnected, asking Android to reconnect")
        engine?.stop()
        engine = null
        super.onListenerDisconnected()
        NotificationListenerService.requestRebind(ComponentName(this, LyricsListenerService::class.java))
    }

    override fun onDestroy() {
        engine?.stop()
        engine = null
        super.onDestroy()
    }
}
