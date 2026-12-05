package dev.aodlyrics

import android.content.ComponentName
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log

/**
 * Android starts and keeps this running once "notification access" is granted.
 * It is used to see which song YouTube Music is playing and where it is in the song, and to
 * read Google Maps' directions while it navigates. Other apps' notifications are ignored.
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
        // Pick up a Google Maps trip that was already running.
        runCatching { activeNotifications?.forEach { NavReader.onPosted(this, it) } }
    }

    // Only Google Maps' navigation notification is looked at; everything else is ignored.
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == NavState.MAPS) NavReader.onPosted(this, sbn)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.packageName == NavState.MAPS) NavReader.onRemoved(this, sbn)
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
