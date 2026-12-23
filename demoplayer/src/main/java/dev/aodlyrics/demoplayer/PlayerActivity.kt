package dev.aodlyrics.demoplayer

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Bundle

/**
 * Says it's playing a made-up song, silently. Extras: seek_ms (start there), paused, stop,
 * other (use a second player with another song).
 */
class PlayerActivity : Activity() {
    private companion object { var session: MediaSession? = null; var second: MediaSession? = null }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        play(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        play(intent)
    }

    private fun play(i: Intent) {
        if (i.getBooleanExtra("stop", false)) {
            session?.release(); second?.release(); session = null; second = null
            finish(); return
        }
        val other = i.getBooleanExtra("other", false)
        val s = if (other) second ?: MediaSession(applicationContext, "other").also { second = it }
            else session ?: MediaSession(applicationContext, "demo").also { session = it }
        s.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, if (other) "Second Song" else "Paper Lanterns")
                .putString(MediaMetadata.METADATA_KEY_ARTIST, "The Demo Band")
                .putLong(MediaMetadata.METADATA_KEY_DURATION, 200_000)
                .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, cover())
                .build(),
        )
        val paused = i.getBooleanExtra("paused", false)
        s.setPlaybackState(
            PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SEEK_TO)
                .setState(if (paused) PlaybackState.STATE_PAUSED else PlaybackState.STATE_PLAYING, i.getIntExtra("seek_ms", 0).toLong(), 1f)
                .build(),
        )
        s.isActive = true
        moveTaskToBack(true)
    }

    private fun cover(): Bitmap {
        val b = Bitmap.createBitmap(480, 480, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 0f, 480f, Color.rgb(28, 34, 84), Color.rgb(196, 98, 84), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, 480f, 480f, p)
        p.shader = null
        for ((x, y, r) in listOf(Triple(130f, 170f, 46f), Triple(300f, 110f, 34f), Triple(250f, 280f, 62f), Triple(395f, 235f, 40f))) {
            p.color = Color.argb(70, 255, 214, 140); c.drawCircle(x, y, r * 1.5f, p)
            p.color = Color.rgb(255, 214, 140); c.drawOval(x - r * .8f, y - r, x + r * .8f, y + r, p)
        }
        return b
    }
}
