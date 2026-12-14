package app.couchtv.launcher

import android.app.ApplicationExitInfo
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
 * Issue #6: a home that Android killed (memory, a force-stop) before it settled is not a crash. Only a start whose
 * process ended in a crash, a native crash, an ANR or a failed start counts towards standing aside.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CrashGuardExitTest {
    private val c: Context get() = RuntimeEnvironment.getApplication()
    private var exitList = emptyList<CrashGuard.Exit>()

    @Before fun setUp() {
        CrashGuard.reset(c)
        CrashGuard.exits = { exitList }
    }

    @After fun tearDown() {
        CrashGuard.reset(c)
        CrashGuard.exits = CrashGuard.realExits
    }

    /** Two starts that never settled, each followed by its process ending for [reason]. */
    private fun twoUnsettledStarts(reason: Int, status: Int = 0, process: String = c.packageName) {
        CrashGuard.started(c)
        Thread.sleep(5)
        val first = CrashGuard.Exit(System.currentTimeMillis(), reason, status, process)
        Thread.sleep(5)
        CrashGuard.started(c)
        Thread.sleep(5)
        val second = CrashGuard.Exit(System.currentTimeMillis(), reason, status, process)
        exitList = listOf(second, first)   // newest first, as Android lists them
    }

    @Test fun killedForMemoryTwiceIsNotACrash() {
        twoUnsettledStarts(ApplicationExitInfo.REASON_LOW_MEMORY)
        assertFalse(CrashGuard.standingAside(c))
    }

    /** Memory kills throw nothing, so they never reach native_crashes: the native home stays on, not the web home. */
    @Test fun killedForMemoryTwiceKeepsTheNativeHome() {
        twoUnsettledStarts(ApplicationExitInfo.REASON_LOW_MEMORY)
        assertFalse(CrashGuard.nativeFailed(c))
    }

    @Test fun forceStoppedTwiceIsNotACrash() {
        twoUnsettledStarts(ApplicationExitInfo.REASON_USER_REQUESTED)
        assertFalse(CrashGuard.standingAside(c))
    }

    @Test fun killedBySigkillIsNotACrash() {
        twoUnsettledStarts(ApplicationExitInfo.REASON_SIGNALED, status = 9)
        assertFalse(CrashGuard.standingAside(c))
    }

    @Test fun crashingTwiceStillStandsAside() {
        twoUnsettledStarts(ApplicationExitInfo.REASON_CRASH_NATIVE)
        assertTrue(CrashGuard.standingAside(c))
    }

    @Test fun anrTwiceStillStandsAside() {
        twoUnsettledStarts(ApplicationExitInfo.REASON_ANR)
        assertTrue(CrashGuard.standingAside(c))
    }

    @Test fun anUnknownEndIsNotTreatedAsACrash() {
        twoUnsettledStarts(ApplicationExitInfo.REASON_UNKNOWN)
        assertFalse(CrashGuard.standingAside(c))
    }

    @Test fun noExitRecordOnApi30StillCountsStarts() {
        // API 30+ with an empty exit list (nothing recorded yet): unsettled starts still stand aside.
        twoUnsettledStarts(ApplicationExitInfo.REASON_LOW_MEMORY)
        exitList = emptyList()
        assertTrue(CrashGuard.standingAside(c))
    }

    @Test fun anotherProcessOfTheAppDoesNotStrikeAStart() {
        twoUnsettledStarts(ApplicationExitInfo.REASON_LOW_MEMORY, process = c.packageName + ":other")
        assertTrue(CrashGuard.standingAside(c))
    }

    @Test fun eachEndIsReadOnce() {
        // one kill and one crash: the kill strikes one start, asking again does not strike the other
        CrashGuard.started(c)
        Thread.sleep(5)
        val kill = CrashGuard.Exit(System.currentTimeMillis(), ApplicationExitInfo.REASON_LOW_MEMORY, 0, c.packageName)
        Thread.sleep(5)
        CrashGuard.started(c)
        Thread.sleep(5)
        val crash = CrashGuard.Exit(System.currentTimeMillis(), ApplicationExitInfo.REASON_CRASH, 0, c.packageName)
        exitList = listOf(crash, kill)
        assertFalse("one crash is not two", CrashGuard.standingAside(c))
        assertFalse("asking again strikes nothing more", CrashGuard.standingAside(c))
        // a second crash now: two crashes
        Thread.sleep(5)
        CrashGuard.started(c)
        Thread.sleep(5)
        exitList = listOf(CrashGuard.Exit(System.currentTimeMillis(), ApplicationExitInfo.REASON_CRASH, 0, c.packageName), crash, kill)
        assertTrue(CrashGuard.standingAside(c))
    }
}
