package app.couchtv.launcher

import android.app.Application
import android.content.Context
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Below API 30 there are no exit reasons: unsettled starts must not stand aside on their own. */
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

    @Test fun unsettledStartsAloneDoNotStandAside() {
        CrashGuard.started(c)
        Thread.sleep(5)
        CrashGuard.started(c)
        assertFalse(CrashGuard.standingAside(c))
    }
}
