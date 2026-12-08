package app.couchtv.launcher.home

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.WebView
import app.couchtv.launcher.CrashGuard
import app.couchtv.launcher.MainActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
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
class WebScreensTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()

    /** A page loader with no WebView and no network: it counts what WebScreens asks of it. */
    private class FakeLoader(val c: Context) : WebScreens.Loader {
        var created = 0
        var destroyed = 0
        var closed = 0
        val loads = ArrayList<String>()
        override fun create(): View { created++; return View(c) }
        override fun load(web: View, screen: String) { loads.add(screen) }
        override fun destroy(web: View) { destroyed++ }
        override fun closed() { closed++ }
    }

    private val main get() = shadowOf(Looper.getMainLooper())

    @Before fun quiet() {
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
        HomeView.executor = Executor { it.run() }
        Weather.resetForTest(); Shabbat.resetForTest(); AerialPlayer.resetForTest(); DockIcons.resetForTest()
        CrashGuard.nativeHome = false
    }

    // ---------------- WebScreens alone, with a fake loader ----------------

    @Test fun openCreatesWebOnce() {
        val f = FakeLoader(ctx)
        val ws = WebScreens(f, Handler(Looper.getMainLooper()))
        assertNull(ws.web)
        ws.open("settings")
        ws.open("ask")
        assertEquals(1, f.created)
        assertEquals(listOf("settings", "ask"), f.loads)
        assertTrue(ws.isOpen)
        assertEquals("ask", ws.screen)
        assertEquals(View.VISIBLE, ws.web!!.visibility)
        // only the web screens the page knows
        ws.open("javascript:alert(1)")
        assertEquals(listOf("settings", "ask"), f.loads)
    }

    @Test fun closeDestroysAfter30s() {
        val f = FakeLoader(ctx)
        val ws = WebScreens(f, Handler(Looper.getMainLooper()))
        ws.open("settings")
        val w = ws.web!!
        ws.close()
        assertFalse(ws.isOpen)
        assertEquals("hidden at once", View.GONE, w.visibility)
        assertEquals(1, f.closed)
        main.idleFor(Duration.ofMillis(WebScreens.GRACE_MS - 1))
        assertEquals("still kept inside the grace period", 0, f.destroyed)
        assertSame(w, ws.web)
        main.idleFor(Duration.ofMillis(1))
        assertEquals(1, f.destroyed)
        assertNull(ws.web)
        assertEquals(30_000L, WebScreens.GRACE_MS)
    }

    @Test fun reopenWithin30sKeepsWebView() {
        val f = FakeLoader(ctx)
        val ws = WebScreens(f, Handler(Looper.getMainLooper()))
        ws.open("settings")
        val w = ws.web!!
        ws.close()
        main.idleFor(Duration.ofSeconds(20))
        ws.open("reminders")
        assertSame("the same WebView", w, ws.web)
        assertEquals(1, f.created)
        assertEquals(View.VISIBLE, w.visibility)
        main.idleFor(Duration.ofSeconds(60))
        assertEquals("open again: never destroyed under it", 0, f.destroyed)
        // and the next close starts a fresh 30 s
        ws.close()
        main.idleFor(Duration.ofSeconds(29))
        assertEquals(0, f.destroyed)
        main.idleFor(Duration.ofSeconds(1))
        assertEquals(1, f.destroyed)
    }

    // ---------------- MainActivity with the native home ----------------

    private fun homeIntent() = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)

    private fun start(): ActivityController<MainActivity> {
        val c = Robolectric.buildActivity(MainActivity::class.java, homeIntent()).setup()
        main.idle()
        return c
    }

    private fun findWeb(v: View): WebView? {
        if (v is WebView) return v
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) findWeb(v.getChildAt(i))?.let { return it }
        return null
    }

    @Test fun homeIntentClosesWeb() {
        val c = start()
        val a = c.get()
        val home = a.homeView
        assertNotNull("the native home is the default", home)
        assertNull("no page before a web screen is asked for", findWeb(a.window.decorView))
        a.openWebScreen("settings")
        main.idle()
        val ws = a.webScreens!!
        assertTrue(ws.isOpen)
        val web = findWeb(a.window.decorView)!!
        assertTrue("the page opens the screen", shadowOf(web).lastLoadedUrl!!.contains("screen=settings"))
        // the WebView is over the native home
        val root = home!!.parent as android.view.ViewGroup
        assertTrue(root.indexOfChild(web) > root.indexOfChild(home))
        // focus away from the first tile, then Home
        home.dock.requestFocus()
        c.newIntent(homeIntent())
        main.idle()
        assertFalse("Home closes the web screen", ws.isOpen)
        assertEquals(View.GONE, web.visibility)
        assertTrue("the Dock has the keys", home.dock.hasFocus())
        assertEquals(0, home.dock.focusIndex)
        // and it is destroyed 30 s later
        main.idleFor(Duration.ofMillis(WebScreens.GRACE_MS))
        assertNull(findWeb(a.window.decorView))
        c.pause().stop().destroy()
    }

    @Test fun doubleHomeOneActivity() {
        // singleTask: a second HOME reaches the same activity through onNewIntent, never a second one
        val info = ctx.packageManager.getActivityInfo(ComponentName(ctx, MainActivity::class.java), 0)
        assertEquals(ActivityInfo.LAUNCH_SINGLE_TASK, info.launchMode)
        val c = start()
        val a = c.get()
        val home = a.homeView!!
        a.openWebScreen("ask")
        main.idle()
        c.newIntent(homeIntent())
        c.newIntent(homeIntent())
        main.idle()
        assertFalse(a.isFinishing)
        assertSame(home, a.homeView)
        assertFalse(a.webScreens!!.isOpen)
        assertEquals(1, (home.parent as android.view.ViewGroup).let { r -> (0 until r.childCount).count { r.getChildAt(it) is HomeView } })
        assertNull("nothing new started", shadowOf(a).nextStartedActivity?.takeIf { it.component?.className == MainActivity::class.java.name })
        c.pause().stop().destroy()
    }

    @Test fun nativeOffLoadsWebHome() {
        // the hidden switch in the page's store
        ctx.getSharedPreferences("page", Context.MODE_PRIVATE).edit().putString("native.off", "true").commit()
        var c = start()
        assertNull(c.get().homeView)
        var url = findWeb(c.get().window.decorView)?.let { shadowOf(it).lastLoadedUrl }
        assertTrue("the old web home loads: $url", url != null && url.contains("/tv/index.html") && !url.contains("screen="))
        c.pause().stop().destroy()
        ctx.getSharedPreferences("page", Context.MODE_PRIVATE).edit().clear().commit()

        // config.json home.native: false
        ctx.getSharedPreferences("home", Context.MODE_PRIVATE).edit().putString("config", """{"home":{"native":false}}""").commit()
        assertTrue(HomeMode.switchedOff(ctx))
        c = start()
        assertNull(c.get().homeView)
        c.pause().stop().destroy()
        ctx.getSharedPreferences("home", Context.MODE_PRIVATE).edit().clear().commit()
        assertFalse(HomeMode.switchedOff(ctx))

        // two native-home crashes inside CrashGuard's window: the next start is the web home, not the TV's own
        CrashGuard.nativeHome = true
        CrashGuard.nativeStarted(ctx); CrashGuard.nativeStarted(ctx)
        CrashGuard.nativeHome = false
        c = start()
        assertNull(c.get().homeView)
        assertFalse("not stood aside", c.get().isFinishing)
        url = findWeb(c.get().window.decorView)?.let { shadowOf(it).lastLoadedUrl }
        assertTrue("the old web home loads: $url", url != null && url.contains("/tv/index.html"))
        c.pause().stop().destroy()
        // and it stays the web home on this version
        assertTrue(CrashGuard.nativeFailed(ctx))
        assertFalse(HomeMode.useNative(ctx))
        CrashGuard.reset(ctx)
        assertTrue(HomeMode.useNative(ctx))
    }
}
