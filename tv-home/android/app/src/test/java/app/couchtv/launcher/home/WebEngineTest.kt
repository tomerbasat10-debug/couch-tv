package app.couchtv.launcher.home

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Looper
import app.couchtv.launcher.CrashGuard
import app.couchtv.launcher.MainActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.Executor

/**
 * Issue #1: the native home must not start the WebView engine (Chromium, ~560 ms of onCreate and a 35 MB renderer on
 * the yes box) until a web screen is really opened.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w1920dp-h1080dp-mdpi")
class WebEngineTest {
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
        MainActivity.resetWebEngineForTest()
    }

    @After fun reset() {
        CrashGuard.reset(ctx)
        HomeView.executor = Executor { it.run() }
        Weather.resetForTest(); Shabbat.resetForTest(); AerialPlayer.resetForTest(); DockIcons.resetForTest()
        CrashGuard.nativeHome = false
        MainActivity.resetWebEngineForTest()
    }

    @Test fun theNativeHomeStartsWithoutTheWebEngine() {
        val c = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)).setup()
        main.idle()
        assertNotNull(c.get().homeView)
        assertEquals("no WebView engine for the native home", 0, MainActivity.webEngineStarts)
        c.get().openWebScreen("settings")
        main.idle()
        assertEquals("a web screen starts it, once", 1, MainActivity.webEngineStarts)
        c.get().openWebScreen("studio")
        main.idle()
        assertEquals("and only once per process", 1, MainActivity.webEngineStarts)
    }
}
