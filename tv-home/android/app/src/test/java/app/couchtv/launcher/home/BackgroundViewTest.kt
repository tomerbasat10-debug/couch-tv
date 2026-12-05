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
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BackgroundViewTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private val last get() = File(ctx.cacheDir, "home/last.jpg")
    private var asked = 0

    @Before fun offline() {
        AerialPlayer.resetForTest()
        AerialPlayer.executor = java.util.concurrent.Executor { it.run() }
        AerialPlayer.online = { false }
        AerialPlayer.cachedProbe = { _, _ -> asked++; false }   // nothing on disk
        last.delete()
    }

    @After fun reset() = AerialPlayer.resetForTest()

    private fun assertStillShown(bg: BackgroundView) {
        assertEquals(View.VISIBLE, bg.still.visibility)
        assertEquals(1f, bg.still.alpha, 0f)
        assertNotNull(bg.still.drawable)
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
}
