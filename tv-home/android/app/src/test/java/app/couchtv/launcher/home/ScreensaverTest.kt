package app.couchtv.launcher.home

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import app.couchtv.launcher.CrashGuard
import app.couchtv.launcher.MainActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import java.time.Duration
import java.util.concurrent.Executor

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w1920dp-h1080dp-mdpi")
class ScreensaverTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private val main get() = shadowOf(Looper.getMainLooper())

    @Before fun quiet() {
        CrashGuard.bootId = { "boot" }
        HomeView.executor = Executor { it.run() }
        DockIcons.executor = Executor { }
        Posters.resetForTest(); Posters.executor = Executor { }; Posters.topExecutor = Executor { }
        Weather.executor = Executor { }
        Shabbat.executor = Executor { }
        AerialPlayer.resetForTest()
        AerialPlayer.executor = Executor { }
        AerialPlayer.online = { false }
        AerialPlayer.cachedProbe = { _, _ -> false }
        NowPlaying.resetForTest()
        CrashGuard.reset(ctx)
    }

    @After fun reset() {
        CrashGuard.reset(ctx)
        HomeView.executor = Executor { it.run() }
        Weather.resetForTest(); Shabbat.resetForTest(); AerialPlayer.resetForTest(); DockIcons.resetForTest()
        CrashGuard.nativeHome = false
    }

    private fun start(): ActivityController<MainActivity> {
        val c = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)).setup()
        main.idle()
        return c
    }

    private fun key(home: HomeView, code: Int, action: Int) =
        home.dispatchKeyEvent(KeyEvent(SystemClock.uptimeMillis(), SystemClock.uptimeMillis(), action, code, 0))

    @Test fun theRegularHomeShowsTheCornerClockNotTheBigOne() {
        val home = start().get().homeView!!
        assertEquals(View.GONE, home.clock.visibility)
        assertEquals(View.VISIBLE, home.corner.visibility)
        assertTrue(home.cornerTime.text.matches(Regex("\\d{1,2}:\\d{2}")))
        assertTrue(home.cornerDate.text.isNotEmpty())
        assertFalse(home.saver)
    }

    @Test fun fiveQuietMinutesStartTheScreensaver() {
        val home = start().get().homeView!!
        main.idleFor(Duration.ofMillis(HomeView.SAVER_MS - 10_000))
        assertFalse("not before five minutes", home.saver)
        key(home, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.ACTION_DOWN)
        key(home, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.ACTION_UP)
        main.idleFor(Duration.ofMillis(HomeView.SAVER_MS - 10_000))
        assertFalse("a key counts the five minutes again", home.saver)
        main.idleFor(Duration.ofMillis(20_000))
        assertTrue(home.saver)
        main.idleFor(Duration.ofMillis(2_000))
        assertEquals(View.VISIBLE, home.clock.visibility)
        assertEquals(0f, home.dock.alpha)
        assertTrue("the Dock keeps the focus under it", home.dock.hasFocus())
    }

    @Test fun theWakingKeyDoesNothingElse() {
        val home = start().get().homeView!!
        home.idleNow()
        assertTrue(home.saver)
        val focused = home.dock.focusIndex
        assertTrue(key(home, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.ACTION_DOWN))
        assertFalse(home.saver)
        assertTrue(key(home, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.ACTION_UP))
        assertEquals("the Dock did not move", focused, home.dock.focusIndex)
        main.idleFor(Duration.ofMillis(1_000))
        assertEquals(1f, home.dock.alpha)
        assertEquals(View.GONE, home.clock.visibility)
        key(home, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.ACTION_DOWN)
        key(home, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.ACTION_UP)
        assertEquals("the next key works as usual", focused + 1, home.dock.focusIndex)
    }

    @Test fun anAppInFrontEndsItAndStopsTheCount() {
        val c = start()
        val home = c.get().homeView!!
        home.idleNow()
        assertTrue(home.saver)
        c.pause()
        assertFalse(home.saver)
        assertEquals(1f, home.dock.alpha)
        main.idleFor(Duration.ofMillis(HomeView.SAVER_MS * 2))
        assertFalse("no screensaver while away", home.saver)
    }
}
