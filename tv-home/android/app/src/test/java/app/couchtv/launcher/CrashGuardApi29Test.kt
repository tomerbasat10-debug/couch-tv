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

/**
 * Below API 30 there are no exit reasons: unsettled starts count only when they come quickly one after another
 * (a crash loop), not when a memory kill behind an app left them minutes apart.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class)
class CrashGuardApi29Test {
    private val c: Context get() = RuntimeEnvironment.getApplication()

    @Before fun setUp() {
        CrashGuard.reset(c)
        CrashGuard.exits = { emptyList() }
    }

    @After fun tearDown() {
        CrashGuard.reset(c)
        CrashGuard.exits = CrashGuard.realExits
    }

    private fun starts(vararg agoMs: Long) {
        val now = System.currentTimeMillis()
        c.getSharedPreferences("crash_guard", Context.MODE_PRIVATE).edit()
            .putString("starts", agoMs.joinToString(",") { (now - it).toString() }).commit()
    }

    @Test fun aQuickStartLoopStandsAside() {
        CrashGuard.started(c)
        Thread.sleep(5)
        CrashGuard.started(c)
        assertTrue(CrashGuard.standingAside(c))
    }

    @Test fun startsMinutesApartDoNotStandAside() {
        starts(150_000L, 10_000L)   // two unsettled starts 2 min 20 s apart: memory kills behind an app
        assertFalse(CrashGuard.standingAside(c))
    }
}
