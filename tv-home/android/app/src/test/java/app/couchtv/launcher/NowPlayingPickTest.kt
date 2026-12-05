package app.couchtv.launcher

import android.app.Application
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.PlaybackState
import android.os.Looper
import app.couchtv.launcher.home.NowPlaying
import app.couchtv.launcher.home.Playing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Now playing with no computer (lane D, 28 Nov 2026): which app's song the home shows when Spotify has none. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NowPlayingPickTest {
    @Test fun listenerGetsSpotifyMetadata() {
        NowPlaying.resetForTest()
        val got = ArrayList<Playing?>()
        var thread: Thread? = null
        val off = NowPlaying.listen { got.add(it); thread = Thread.currentThread() }
        NowPlaying.listen { throw IllegalStateException("bad subscriber") }   // must not stop others
        val meta = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, "Song")
            .putString(MediaMetadata.METADATA_KEY_ARTIST, "Band").build()
        val state = PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 0, 1f).build()
        val art = Bitmap.createBitmap(1024, 512, Bitmap.Config.ARGB_8888)
        val p = NowPlaying.from("com.spotify.tv.android", meta, state, NowPlaying.scaled(art))
        NowPlaying.publish(p)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, got.size)
        assertSame(Looper.getMainLooper().thread, thread)
        val g = got[0]!!
        assertEquals("Song", g.title); assertEquals("Band", g.artist)
        assertTrue(g.playing); assertEquals("com.spotify.tv.android", g.pkg)
        assertEquals(512, g.art!!.width); assertEquals(256, g.art!!.height)
        assertSame(g, NowPlaying.current())
        off()
        NowPlaying.publish(null)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, got.size)
        assertNull(NowPlaying.current())
        assertNull(NowPlaying.from("x", MediaMetadata.Builder().build(), null, null))
    }

    private fun s(pkg: String, state: Int) = SpotifyPlayer.Session(pkg, state)
    private val playing = 3   // PlaybackState.STATE_PLAYING
    private val paused = 2    // PlaybackState.STATE_PAUSED
    private val stopped = 1

    @Test fun playingBeatsPaused() {
        assertEquals("com.google.android.youtube.tvmusic",
            SpotifyPlayer.pick(listOf(s("au.com.abc.listen", paused), s("com.google.android.youtube.tvmusic", playing))))
    }

    @Test fun pausedWhenNothingPlays() {
        assertEquals("au.com.abc.listen", SpotifyPlayer.pick(listOf(s("x.stopped", stopped), s("au.com.abc.listen", paused))))
    }

    @Test fun neverCouchTvsOwnAndNothingWhenStopped() {
        assertNull(SpotifyPlayer.pick(listOf(s("app.couchtv.launcher", playing), s("dev.couchtv.ontv", playing), s("x.stopped", stopped))))
        assertNull(SpotifyPlayer.pick(emptyList()))
    }
}
