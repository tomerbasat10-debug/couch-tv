package app.couchtv.launcher.home

import android.app.Application
import android.content.Context
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class HomeConfigTest {
    private val c: Context get() = RuntimeEnvironment.getApplication()

    @Before fun clean() {
        c.getSharedPreferences("home", Context.MODE_PRIVATE).edit().clear().commit()
        c.getSharedPreferences("page", Context.MODE_PRIVATE).edit().clear().commit()
        HomeConfig.resetForTest()
    }

    @After fun reset() = HomeConfig.resetForTest()

    @Test fun readsTheObjectOutOfConfigJs() {
        assertEquals("""{"home":{"clock":"24h"}}""", HomeConfig.fromJs("window.COUCH_CONFIG = {\"home\":{\"clock\":\"24h\"}};\n"))
        assertNull(HomeConfig.fromJs("window.COUCH_CONFIG = null;"))
    }

    @Test fun withNothingFromApplyShTheBuiltInCopyIsUsed() {
        HomeConfig.bundledText = { "window.COUCH_CONFIG = {\"home\":{\"clock\":\"24h\"}};\n" }
        assertEquals("24h", HomeConfig.json(c).optJSONObject("home")?.optString("clock"))
        assertTrue(HomeSettings.read(c).clock24)
    }

    @Test fun whatApplyShGaveWinsOverTheBuiltInCopy() {
        HomeConfig.bundledText = { "window.COUCH_CONFIG = {\"home\":{\"clock\":\"24h\"}};" }
        c.getSharedPreferences("home", Context.MODE_PRIVATE).edit().putString("config", """{"home":{"clock":"12h"}}""").commit()
        assertFalse(HomeSettings.read(c).clock24)
    }

    @Test fun noCopyAtAllGivesAnEmptyObject() {
        HomeConfig.bundledText = { null }
        assertEquals(0, HomeConfig.json(c).length())
    }

    @Test fun theBuiltInCopySwitchesTheNativeHomeOffToo() {
        HomeConfig.bundledText = { "window.COUCH_CONFIG = {\"home\":{\"native\":false}};" }
        assertTrue(HomeMode.switchedOff(c))
    }
}
