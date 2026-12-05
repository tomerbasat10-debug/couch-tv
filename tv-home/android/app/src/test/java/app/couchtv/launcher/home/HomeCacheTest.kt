package app.couchtv.launcher.home

import android.graphics.Bitmap
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class HomeCacheTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun cacheRoundTripsAndSurvivesCorruptFile() {
        val dir = File(tmp.root, "home")
        val c = HomeCache(dir)
        assertNull(c.get("apps"))
        c.put("apps", "[{\"package\":\"a\"}]")
        assertEquals("[{\"package\":\"a\"}]", c.get("apps"))
        File(dir, "apps.json").writeText("{not json")
        assertNull(c.get("apps"))
        assertNull(c.icon("a"))
        val b = Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.RED) }
        c.putIcon("a", b)
        val back = c.icon("a")
        assertNotNull(back)
        assertEquals(HomeCache.ICON_PX, back!!.width)
        File(dir, "icons/a.png").writeText("garbage")
        assertNull(c.icon("a"))
    }
}
