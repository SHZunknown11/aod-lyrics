package dev.aodlyrics

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.notification.StatusBarNotification
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Reads Google Maps' turn-by-turn notification and offers to show it in the AOD. */
object NavReader {
    private const val PROMPT_CHANNEL = "nav_prompt"
    const val PROMPT_ID = 20

    private fun isNav(sbn: StatusBarNotification): Boolean {
        if (sbn.packageName != NavState.MAPS) return false
        val n = sbn.notification
        return n.category == Notification.CATEGORY_NAVIGATION ||
            (sbn.isOngoing && n.extras.getCharSequence(Notification.EXTRA_TITLE) != null)
    }

    fun onPosted(ctx: Context, sbn: StatusBarNotification) {
        if (!isNav(sbn) || SimDrive.active) return
        val e = sbn.notification.extras
        val title = e.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = (e.getCharSequence(Notification.EXTRA_TEXT) ?: e.getCharSequence(Notification.EXTRA_BIG_TEXT))
            ?.toString()?.replace('\n', ' ')?.trim().orEmpty()
        if (title.isBlank()) return
        val started = !NavState.active
        NavState.active = true
        NavState.key = sbn.key
        NavState.title = title
        NavState.text = text
        NavState.eta = e.getString(Notification.EXTRA_SUB_TEXT)
            ?: e.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()
        val max = e.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
        NavState.remainingM = if (max > 0) max - e.getInt(Notification.EXTRA_PROGRESS, 0) else -1
        NavState.arrow = runCatching {
            val icon = if (Build.VERSION.SDK_INT >= 33) e.getParcelable(Notification.EXTRA_LARGE_ICON, Icon::class.java)
                else @Suppress("DEPRECATION") (e.getParcelable<android.os.Parcelable>(Notification.EXTRA_LARGE_ICON) as? Icon)
            icon?.loadDrawable(ctx)?.let { d ->
                val size = 144
                android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888).also { b ->
                    d.setBounds(0, 0, size, size)
                    d.setTintList(null)
                    d.draw(android.graphics.Canvas(b))
                }
            }
        }.getOrNull()
        if (started && !Prefs.navOnAod && !NavState.promptedThisTrip) prompt(ctx)
        LyricsListenerService.engine?.onNavChanged()
    }

    fun onRemoved(ctx: Context, sbn: StatusBarNotification) {
        if (sbn.key != NavState.key || SimDrive.active) return
        NavState.end()
        ctx.getSystemService(NotificationManager::class.java).cancel(PROMPT_ID)
        LyricsListenerService.engine?.onNavChanged()
    }

    /** "Show directions on the lock screen?" with Show (this trip) and Always buttons. Nothing shows unless tapped. */
    private fun prompt(ctx: Context) {
        NavState.promptedThisTrip = true
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(PROMPT_CHANNEL, "Directions prompt", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Asks whether to show Google Maps directions in the AOD for a trip"
                setSound(null, null)
                enableVibration(false)
            }
        )
        fun action(label: String, what: String, code: Int) = Notification.Action.Builder(
            Icon.createWithResource(ctx, R.drawable.ic_nav), label,
            PendingIntent.getBroadcast(
                ctx, code, Intent(ctx, NavActionReceiver::class.java).setAction(what),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        ).build()
        val n = Notification.Builder(ctx, PROMPT_CHANNEL)
            .setGroup("directions") // kept apart, or Android 16 bundles and silences them
            .setSmallIcon(R.drawable.ic_nav)
            .setContentTitle("Show directions on the lock screen?")
            .setContentText("A road map and the next turn, above your lyrics. Only for this trip, unless you choose Always.")
            .addAction(action("Show", NavActionReceiver.SHOW, 1))
            .addAction(action("Always", NavActionReceiver.ALWAYS, 2))
            .setAutoCancel(true)
            .setTimeoutAfter(60_000)
            .build()
        nm.notify(PROMPT_ID, n)
    }
}

class NavActionReceiver : BroadcastReceiver() {
    companion object {
        const val SHOW = "dev.aodlyrics.NAV_SHOW"
        const val ALWAYS = "dev.aodlyrics.NAV_ALWAYS"
    }

    override fun onReceive(context: Context, intent: Intent) {
        Prefs.init(context)
        when (intent.action) {
            SHOW -> NavState.tripEnabled = true
            ALWAYS -> Prefs.navOnAod = true
        }
        context.getSystemService(NotificationManager::class.java).cancel(NavReader.PROMPT_ID)
        LyricsListenerService.engine?.onNavChanged()
    }
}

/** Quick Settings tile: "AOD directions" on/off. */
class NavTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        Prefs.init(this)
        refresh()
    }

    override fun onClick() {
        super.onClick()
        Prefs.init(this)
        Prefs.navOnAod = !Prefs.navOnAod
        refresh()
        LyricsListenerService.engine?.onNavChanged()
    }

    private fun refresh() {
        val tile = qsTile ?: return
        tile.state = if (Prefs.navOnAod) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "AOD directions"
        tile.updateTile()
    }
}
