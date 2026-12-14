package app.couchtv.launcher.home

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.view.View
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import android.os.Looper
import androidx.media3.common.PlaybackException
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BackgroundViewTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private val last get() = File(ctx.cacheDir, "home/last.jpg")
    private var asked = 0

    @Before fun offline() {
        AerialPlayer.resetForTest()
        AerialPlayer.executor = java.util.concurrent.Executor { it.run() }
        AerialPlayer.frameExecutor = java.util.concurrent.Executor { it.run() }   // the cover's decode, in step
        AerialPlayer.online = { false }
        AerialPlayer.cachedProbe = { _, _ -> asked++; false }   // nothing on disk
        last.delete()
    }

    @After fun reset() { AerialPlayer.resetForTest(); BackgroundView.aerialsSupported = { true } }

    /** Review 13 Dec: on Android 6 Apple's root is never trusted, so aerials there must not even try. */
    @Test fun androidSixShowsSilkAndNeverStreams() {
        BackgroundView.aerialsSupported = { false }
        AerialPlayer.online = { true }
        val bg = BackgroundView(ctx)
        bg.show(HomeSettings.DEFAULT.copy(background = Background.AERIALS))
        assertTrue(bg.stillSource is StillSource.Silk)
        assertFalse(bg.player.hasPlayer)
        bg.resume()
        assertFalse(bg.player.hasPlayer)
        assertEquals(0, asked)
    }

    /** Home settings, Look, Video quality: 4K looks for the 4K copies, and switching back goes back to 1080p at once. */
    @Test fun videoQualityPicksTheCopyToPlay() {
        val probed = mutableListOf<String>()
        AerialPlayer.cachedProbe = { _, x -> probed.add(x.url); false }
        val list = AerialCatalogue.load(ctx)
        val k4 = list.mapNotNull { it.url4k }.toSet()
        val hd = list.map { it.url }.toSet()
        val bg = BackgroundView(ctx)
        bg.show(HomeSettings.DEFAULT.copy(aerials4k = true))
        bg.resume()
        assertTrue(probed.isNotEmpty())
        assertTrue(probed.first(), probed.all { it in k4 })
        probed.clear()
        bg.show(HomeSettings.DEFAULT.copy(aerials4k = false))
        assertTrue(probed.isNotEmpty())
        assertTrue(probed.first(), probed.all { it in hd })
    }

    private fun assertStillShown(bg: BackgroundView) {
        assertEquals(View.VISIBLE, bg.still.visibility)
        assertEquals(1f, bg.still.alpha, 0f)
        assertNotNull(bg.still.drawable)
    }

    /** Switching to Silk while an aerial played left its place name ("Hong Kong") under the date until a restart. */
    @Test fun switchingToSilkClearsTheAerialsPlace() {
        val bg = BackgroundView(ctx)
        val places = mutableListOf<String?>()
        bg.onAerial = { places.add(it) }
        bg.show(HomeSettings.DEFAULT)
        places.add("Hong Kong")   // what the corner shows while an aerial plays (the player reports it on its first frame)
        bg.show(HomeSettings.DEFAULT.copy(background = Background.SILK))
        assertEquals("silk shows no aerial, so no place", null, places.last())
    }

    @Test fun resumeShowsLastFrameOrSilkWithoutNetwork() {
        val bg = BackgroundView(ctx)
        bg.show(HomeSettings.DEFAULT)   // aerials, offline, no cache
        assertTrue(bg.stillSource is StillSource.Silk)
        assertStillShown(bg)
        assertTrue("it looked for cached aerials", asked > 0)
        assertFalse("no player without anything to play", bg.player.hasPlayer)

        bg.pause()
        last.parentFile!!.mkdirs()
        last.outputStream().use { Bitmap.createBitmap(96, 54, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 85, it) }
        bg.resume()
        assertEquals(StillSource.Frame(last), bg.stillSource)
        assertStillShown(bg)
        assertFalse(bg.player.hasPlayer)
    }

    @Test fun silkNeverStreams() {
        AerialPlayer.online = { true }
        last.parentFile!!.mkdirs()
        last.writeBytes(byteArrayOf(1, 2, 3))
        val bg = BackgroundView(ctx)
        bg.show(HomeSettings.DEFAULT.copy(background = Background.SILK))
        assertTrue(bg.stillSource is StillSource.Silk)   // silk, even with a last frame on disk
        assertStillShown(bg)
        assertEquals(0, asked)
        assertFalse(bg.player.hasPlayer)
        bg.resume()
        assertTrue(bg.stillSource is StillSource.Silk)
        assertEquals(0, asked)
    }

    @Test fun nightDimIsAFlat28PercentBlack() {
        val bg = BackgroundView(ctx)
        assertEquals(View.GONE, bg.dim.visibility)
        bg.setNightDim(true)
        assertEquals(View.VISIBLE, bg.dim.visibility)
        assertEquals(0.28f, bg.dim.alpha, 0.001f)
        // z-order: video, still, dim
        assertEquals(0, bg.indexOfChild(bg.surface))
        assertEquals(1, bg.indexOfChild(bg.still))
        assertEquals(2, bg.indexOfChild(bg.dim))
        bg.setNightDim(false)
        assertEquals(View.GONE, bg.dim.visibility)
    }
    private fun idle(ms: Long = 0) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)

    /** The video's first frame: the still fades out and is dropped. */
    private fun firstFrame(bg: BackgroundView) {
        bg.player.listener.onRenderedFirstFrame()
        idle(BackgroundView.FADE_MS + 100)
        assertEquals(View.GONE, bg.still.visibility)
    }

    private val error = PlaybackException("test", null, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)

    @Test fun nothingToPlayAfterAFrameShowsTheStillAgain() {
        val bg = BackgroundView(ctx)
        AerialPlayer.executor = Executor { }   // the first pick never answers: as if it were playing
        bg.show(HomeSettings.DEFAULT)
        firstFrame(bg)
        // the aerial ended; offline with nothing cached, the pick is null
        AerialPlayer.executor = Executor { it.run() }
        bg.player.listener.onPlaybackStateChanged(androidx.media3.common.Player.STATE_ENDED)
        idle()
        assertStillShown(bg)
    }

    @Test fun givingUpAfterErrorsShowsTheStillAgainAndRetriesEveryMinute() {
        val bg = BackgroundView(ctx)
        AerialPlayer.executor = Executor { }   // picks never answer, so only the error count decides
        bg.show(HomeSettings.DEFAULT)
        firstFrame(bg)
        // Each retry covers with the still (no black gap while Exo rebuilds).
        repeat(3) { bg.player.listener.onPlayerError(error); idle(); assertStillShown(bg) }
        bg.player.listener.onPlayerError(error)          // the fourth in a row: give up (onIdle)
        idle()
        assertStillShown(bg)
        // a minute later it looks again (here: offline, nothing cached, so the still stays)
        AerialPlayer.executor = Executor { it.run() }
        val before = asked
        idle(60_000)
        assertTrue("it looked again", asked > before)
        assertStillShown(bg)
    }

    @Test fun showOrResumeWhilePlayingLeavesTheStillHidden() {
        val bg = BackgroundView(ctx)
        AerialPlayer.executor = Executor { }
        bg.show(HomeSettings.DEFAULT)
        firstFrame(bg)
        bg.show(HomeSettings.DEFAULT.copy(clock24 = true))   // a settings change, same background
        assertEquals(View.GONE, bg.still.visibility)
        bg.resume()
        assertEquals(View.GONE, bg.still.visibility)
        bg.show(HomeSettings.DEFAULT.copy(background = Background.SILK))   // the background changed
        assertStillShown(bg)
        assertTrue(bg.stillSource is StillSource.Silk)
    }

    @Test fun theDecodedStillIsKeptWhileItsSourceIsUnchanged() {
        AerialPlayer.frameExecutor = Executor { it.run() }
        val bg = BackgroundView(ctx)
        bg.show(HomeSettings.DEFAULT.copy(background = Background.SILK))
        val first = (bg.still.drawable as android.graphics.drawable.BitmapDrawable).bitmap
        bg.pause()
        bg.resume()
        assertTrue((bg.still.drawable as android.graphics.drawable.BitmapDrawable).bitmap === first)
    }

    /** Between aerials Exo clears the surface; the still must cover until the next first frame. */
    @Test fun betweenAerialsShowsTheStillAgain() {
        val bg = BackgroundView(ctx)
        AerialPlayer.executor = Executor { }   // next pick never answers: gap stays covered
        bg.show(HomeSettings.DEFAULT)
        firstFrame(bg)
        bg.player.listener.onPlaybackStateChanged(androidx.media3.common.Player.STATE_ENDED)
        idle()
        assertStillShown(bg)
    }

    /** Error retries used to leave the still GONE and show black until the fourth error. */
    @Test fun errorRetryCoversWithTheStill() {
        val bg = BackgroundView(ctx)
        AerialPlayer.executor = Executor { }
        bg.show(HomeSettings.DEFAULT)
        firstFrame(bg)
        bg.player.listener.onPlayerError(error)
        idle()
        assertStillShown(bg)
    }

    /** An error before the fade's first tick: the still must stay opaque, not fade out under the retry. */
    @Test fun errorBeforeFadeTickKeepsTheStill() {
        val bg = BackgroundView(ctx)
        AerialPlayer.executor = Executor { }
        bg.show(HomeSettings.DEFAULT)
        bg.player.listener.onRenderedFirstFrame()   // the fade is queued, alpha still 1
        bg.player.listener.onPlayerError(error)
        idle(BackgroundView.FADE_MS + 200)
        assertStillShown(bg)
    }

    /** pause() mid-fade must not let the fade end-action wipe the still after return. */
    @Test fun pauseCancelsFadeStillEndAction() {
        val bg = BackgroundView(ctx)
        AerialPlayer.executor = Executor { }
        bg.show(HomeSettings.DEFAULT)
        bg.player.listener.onRenderedFirstFrame()   // fade starts; do not idle the full fade
        idle(50)
        bg.pause()
        idle(BackgroundView.FADE_MS + 200)
        // after pause the player is gone; resume draws the still
        bg.resume()
        assertStillShown(bg)
    }
}
