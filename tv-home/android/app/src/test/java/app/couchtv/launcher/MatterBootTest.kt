package app.couchtv.launcher

import android.app.Application
import android.content.Context
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** Matter stays out of the app start unless devices were added before (MatterBoot.kt). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MatterBootTest {
    private val c: Context get() = RuntimeEnvironment.getApplication()
    private val nodes get() = File(c.filesDir, "matter/nodes.json")

    @Before fun setUp() { MatterBoot.resetForTest(); nodes.delete() }
    @After fun tearDown() { MatterBoot.resetForTest(); nodes.delete() }

    @Test fun noDevicesNothingStartsWithTheApp() {
        MatterBoot.atStart(c)
        assertFalse(MatterBoot.started)
    }

    @Test fun savedDevicesStartWithTheApp() {
        nodes.parentFile!!.mkdirs()
        nodes.writeText("""{"nodes":[]}""")
        MatterBoot.atStart(c)
        assertTrue(MatterBoot.started)
    }

    @Test fun theSmartHomePageStartsItOnItsFirstAsk() {
        MatterBoot.atStart(c)
        MatterBoot.ensure(c)
        assertTrue(MatterBoot.started)
    }
}
