package app.couchtv.launcher.home

import android.app.Application
import android.content.ComponentCallbacks2
import android.graphics.Bitmap
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Issue #11: what the home gives back when Android asks (onTrimMemory). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class HomeMemoryTest {
    private fun poster() = Bitmap.createBitmap(512, 288, Bitmap.Config.ARGB_8888)   // a Keep watching poster, ~0.6 MB

    @Before fun fresh() { Posters.resetForTest(); DockIcons.resetForTest() }
    @After fun clean() { Posters.resetForTest(); DockIcons.resetForTest() }

    private fun fill() {
        for (i in 0 until 30) Posters.cachePut("p$i", poster())   // ~17.7 MB, under the 24 MB budget
        DockIcons.cachePut("app.one", Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888))
    }

    @Test fun whileTheHomeIsInFrontNothingIsDropped() {
        fill()
        val before = Posters.cacheBytes()
        HomeMemory.trim(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
        assertEquals(before, Posters.cacheBytes())
        assertNotNull(DockIcons.peek("app.one"))
    }

    @Test fun hiddenKeepsAQuarterOfThePostersNewestFirstAndTheIcons() {
        fill()
        HomeMemory.trim(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        assertTrue("posters at most a quarter of the budget: ${Posters.cacheBytes()}", Posters.cacheBytes() <= Posters.BUDGET / 4)
        assertTrue("the newest poster stays for the return", Posters.cached("p29"))
        assertTrue("the oldest goes", !Posters.cached("p0"))
        assertNotNull("Dock icons stay while only hidden", DockIcons.peek("app.one"))
    }

    @Test fun aKillCandidateDropsEveryPosterAndIcon() {
        fill()
        HomeMemory.trim(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        assertEquals(0, Posters.cacheBytes())
        assertNull(DockIcons.peek("app.one"))
    }

    @Test fun higherLevelsDropEverythingToo() {
        fill()
        @Suppress("DEPRECATION") HomeMemory.trim(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        assertEquals(0, Posters.cacheBytes())
        assertNull(DockIcons.peek("app.one"))
    }
}
