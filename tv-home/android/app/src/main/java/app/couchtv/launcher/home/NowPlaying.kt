package app.couchtv.launcher.home

import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArrayList

data class Playing(val title: String, val artist: String, val art: Bitmap?, val playing: Boolean, val pkg: String)

/**
 * The music session SpotifyMediaListener already tracks, for the native home. The listener publishes here
 * alongside what it sends the web. If Notification Access is off, nothing is published and current() is null.
 */
object NowPlaying {
    const val ART_MAX = 512

    private val subs = CopyOnWriteArrayList<(Playing?) -> Unit>()
    @Volatile private var cur: Playing? = null
    private val main by lazy { Handler(Looper.getMainLooper()) }

    fun current(): Playing? = cur

    /** Callbacks arrive on the main thread. Returns the unsubscribe. */
    fun listen(cb: (Playing?) -> Unit): () -> Unit {
        subs.add(cb)
        return { subs.remove(cb) }
    }

    fun publish(p: Playing?) {
        cur = p
        main.post { for (cb in subs) runCatching { cb(p) } }
    }

    /** Build from a session's metadata and state; null when there is no title. [art] is already scaled. */
    fun from(pkg: String, meta: MediaMetadata?, state: PlaybackState?, art: Bitmap?): Playing? {
        val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() } ?: return null
        val artist = meta.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST) ?: ""
        return Playing(title, artist, art, state?.state == PlaybackState.STATE_PLAYING, pkg)
    }

    /** At most ART_MAX on the long side; the same bitmap if it already fits. */
    fun scaled(b: Bitmap?): Bitmap? {
        if (b == null) return null
        val long = maxOf(b.width, b.height)
        if (long <= ART_MAX) return b
        val f = ART_MAX.toFloat() / long
        return runCatching {
            Bitmap.createScaledBitmap(b, maxOf(1, (b.width * f).toInt()), maxOf(1, (b.height * f).toInt()), true)
        }.getOrNull()
    }

    internal fun resetForTest() { subs.clear(); cur = null }
}
