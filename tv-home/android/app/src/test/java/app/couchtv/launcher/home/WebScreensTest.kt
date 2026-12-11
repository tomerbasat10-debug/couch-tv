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
        /** How many create() calls fail first (the TV's WebView cannot start). */
        var failFirst = 0
        val loads = ArrayList<String>()
        val covers = ArrayList<Boolean>()
        val coverOn get() = covers.lastOrNull() == true
        override fun create(): View? { created++; return if (failFirst-- > 0) null else View(c) }
        override fun cover(on: Boolean) { covers.add(on) }
        override fun load(web: View, screen: String) { loads.add(screen) }
        override fun destroy(web: View) { destroyed++ }
        override fun closed() { closed++ }
    }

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
        CrashGuard.elapsed = { android.os.SystemClock.elapsedRealtime() }
        CrashGuard.bootId = { "boot" }
        CrashGuard.reset(ctx)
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

    /** Native settings (spec 2026-12-11): the gear and the remote's Settings key open the panel, with no WebView. */
    @Test fun gearOpensNativeSettings() {
        val c = start()
        val a = c.get()
        val home = a.homeView!!
        home.dock.requestFocus()
        val gear = generateSequence { }.take(20).firstOrNull {
            if (home.dock.focusedKey == DockView.SETTINGS) true
            else { home.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_RIGHT)); false }
        }
        assertNotNull("the gear tile is reachable", gear)
        home.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_CENTER))
        home.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_DPAD_CENTER))
        main.idle()
        assertTrue("the gear opens the native settings", home.settingsPanel.isShowing)
        assertFalse(a.webScreens?.isOpen == true)
        assertNull("no WebView for the settings", findWeb(a.window.decorView))
        // Back from the root closes it and the Dock has the keys again
        home.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_BACK))
        home.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_BACK))
        assertFalse(home.settingsPanel.isShowing)
        assertTrue(home.dock.hasFocus())
        // the remote's Settings key
        a.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_SETTINGS))
        a.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_SETTINGS))
        main.idle()
        assertTrue("the Settings key opens it too", home.settingsPanel.isShowing)
        // Home closes it
        c.newIntent(homeIntent())
        main.idle()
        assertFalse("Home closes the settings", home.settingsPanel.isShowing)
        assertNull(findWeb(a.window.decorView))
        c.pause().stop().destroy()
    }

    /** B6: on the yes box ACTION_SETTINGS resolves but does not open; the TV's own Settings app is tried first. */
    @Test fun androidSettingsPrefersTheTvSettingsApp() {
        val c = start()
        val a = c.get()
        val tv = ComponentName("com.android.tv.settings", "com.android.tv.settings.MainSettings")
        shadowOf(a.packageManager).addActivityIfNotPresent(tv)
        shadowOf(a.packageManager).addIntentFilterForActivity(tv, android.content.IntentFilter(Intent.ACTION_MAIN))
        // as on the box: something answers the generic Settings action too
        val generic = ComponentName("com.android.settings", "com.android.settings.Settings")
        shadowOf(a.packageManager).addActivityIfNotPresent(generic)
        shadowOf(a.packageManager).addIntentFilterForActivity(generic, android.content.IntentFilter(android.provider.Settings.ACTION_SETTINGS).apply { addCategory(Intent.CATEGORY_DEFAULT) })
        while (shadowOf(a).nextStartedActivity != null) { }
        assertTrue(a.settingsEnv.openAndroidSettings())
        main.idle()
        val started = shadowOf(a).nextStartedActivity
        assertNotNull(started)
        assertEquals(tv, started.component)
        c.pause().stop().destroy()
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

        // two native-home crashes inside CrashGuard's window (each also an unsettled start): the next start is the web
        // home, not the TV's own
        CrashGuard.bootId = { "boot" }
        CrashGuard.nativeHome = true
        CrashGuard.started(ctx); CrashGuard.nativeCrash(ctx, RuntimeException("1"))
        CrashGuard.started(ctx); CrashGuard.nativeCrash(ctx, RuntimeException("2"))
        CrashGuard.nativeHome = false
        c = start()
        assertNull(c.get().homeView)
        assertFalse("not stood aside", c.get().isFinishing)
        url = findWeb(c.get().window.decorView)?.let { shadowOf(it).lastLoadedUrl }
        assertTrue("the old web home loads: $url", url != null && url.contains("/tv/index.html"))
        c.pause().stop().destroy()
        // and it stays the web home for now; apply.sh's settings end it
        assertTrue(CrashGuard.nativeFailed(ctx))
        assertFalse(HomeMode.useNative(ctx))
        CrashGuard.reset(ctx)
        assertTrue(HomeMode.useNative(ctx))
    }

    // ---------------- the crash fallback (fix round 1) ----------------

    private fun twoCrashes() {
        CrashGuard.nativeHome = true
        CrashGuard.nativeCrash(ctx, RuntimeException("1"))
        CrashGuard.nativeCrash(ctx, RuntimeException("2"))
        CrashGuard.nativeHome = false
    }

    @Test fun crashFallbackEndsAfterSixHours() {
        var up = 1_000_000L
        CrashGuard.elapsed = { up }
        CrashGuard.bootId = { "boot" }
        twoCrashes()
        assertFalse("two crashes: the web home", HomeMode.useNative(ctx))
        up += CrashGuard.NATIVE_OFF_MS - 1
        assertFalse(HomeMode.useNative(ctx))
        up += 1
        assertTrue("six hours on: the native home again", HomeMode.useNative(ctx))
        assertEquals(6 * 60 * 60_000L, CrashGuard.NATIVE_OFF_MS)
    }

    @Test fun crashFallbackEndsAtNextBoot() {
        var boot = "count:7"
        CrashGuard.elapsed = { 5_000L }
        CrashGuard.bootId = { boot }
        twoCrashes()
        assertFalse(HomeMode.useNative(ctx))
        boot = "count:8"
        assertTrue("a new boot: the native home again", HomeMode.useNative(ctx))
    }

    @Test fun onlyNativeHomeCrashesCount() {
        // unsettled starts (the memory killer behind Netflix) never count against the native home
        CrashGuard.nativeHome = true
        repeat(3) { CrashGuard.started(ctx) }
        assertTrue(HomeMode.useNative(ctx))
        // nor a crash of another part of the app (FireWatch, Doorbell, a server thread) ...
        val elsewhere = RuntimeException("x").apply { stackTrace = arrayOf(StackTraceElement("app.couchtv.launcher.FireWatch", "onAccessibilityEvent", "FireWatch.kt", 1)) }
        // ... nor one in the Native bridge a web screen's page calls
        val bridge = RuntimeException("y").apply { stackTrace = arrayOf(StackTraceElement("app.couchtv.launcher.MainActivity\u0024Native", "keep", "MainActivity.kt", 1)) }
        repeat(2) { CrashGuard.nativeCrash(ctx, elsewhere); CrashGuard.nativeCrash(ctx, bridge) }
        assertTrue(HomeMode.useNative(ctx))
        // nor the home's own crash while it is not the active home (an app or a web screen in front)
        CrashGuard.nativeHome = false
        repeat(2) { CrashGuard.nativeCrash(ctx, RuntimeException("z")) }
        assertTrue(HomeMode.useNative(ctx))
        // MainActivity's own code does count
        CrashGuard.nativeHome = true
        val main = RuntimeException("m").apply { stackTrace = arrayOf(StackTraceElement("app.couchtv.launcher.MainActivity", "onResume", "MainActivity.kt", 1)) }
        repeat(2) { CrashGuard.nativeCrash(ctx, main) }
        CrashGuard.nativeHome = false
        assertFalse(HomeMode.useNative(ctx))
    }

    // ---------------- kids never fall back to the full home (fix round 1) ----------------

    private fun press(a: MainActivity, code: Int) {
        a.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code))
        a.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, code))
    }

    @Test fun kidsBackWhileLoadingIsIgnored() {
        val c = start()
        val a = c.get()
        a.openWebScreen("kids")
        main.idle()
        val ws = a.webScreens!!
        assertTrue("the page has not loaded", ws.loading)
        val web = findWeb(a.window.decorView)!!
        assertEquals("not seen until its page is up", 0f, web.alpha)
        press(a, android.view.KeyEvent.KEYCODE_BACK)
        press(a, android.view.KeyEvent.KEYCODE_BACK)
        main.idle()
        assertTrue("Back does not drop the child on the home", ws.isOpen)
        assertEquals(WebScreens.KIDS, ws.screen)
        // the cover has the keys, not the Dock
        assertFalse(a.homeView!!.hasFocus())
        // Home while it loads asks for kids again, never the home
        c.newIntent(homeIntent())
        main.idle()
        assertTrue(ws.isOpen)
        assertEquals(WebScreens.KIDS, ws.screen)
        // the page is up: the cover goes and it is seen
        ws.shown(web)
        assertEquals(1f, web.alpha)
        assertFalse(ws.loading)
        // any other screen still closes on Back while it loads
        ws.close()
        a.openWebScreen("settings")
        main.idle()
        assertTrue(ws.loading)
        press(a, android.view.KeyEvent.KEYCODE_BACK)
        main.idle()
        assertFalse(ws.isOpen)
        c.pause().stop().destroy()
    }

    @Test fun kidsLostRetriesUnderCover() {
        val f = FakeLoader(ctx)
        val ws = WebScreens(f, Handler(Looper.getMainLooper()))
        ws.open("kids")
        val w = ws.web!!
        ws.shown(w)
        assertFalse(f.coverOn)
        ws.lost(w)   // the renderer was killed
        assertTrue("kids stays open", ws.isOpen)
        assertTrue("under the cover", f.coverOn)
        assertEquals(0, f.closed)
        assertNull(ws.web)
        main.idleFor(Duration.ofMillis(WebScreens.KIDS_FIRST_MS))
        assertEquals("loaded again", 2, f.created)
        assertEquals(listOf("kids", "kids"), f.loads)
        assertTrue(ws.loading)
        // any other screen gives the home back when lost
        ws.close()
        ws.open("settings")
        ws.lost(ws.web!!)
        assertFalse(ws.isOpen)
        assertFalse(f.coverOn)
    }

    @Test fun kidsWebViewStartFailureRetriesWithBackoff() {
        val f = FakeLoader(ctx)
        f.failFirst = 3
        val ws = WebScreens(f, Handler(Looper.getMainLooper()))
        ws.open("kids")
        assertTrue(ws.isOpen)
        assertTrue(f.coverOn)
        assertEquals(1, f.created)
        main.idleFor(Duration.ofMillis(1_000))   // 1 s
        assertEquals(2, f.created)
        main.idleFor(Duration.ofMillis(1_999))
        assertEquals("then 2 s", 2, f.created)
        main.idleFor(Duration.ofMillis(1))
        assertEquals(3, f.created)
        main.idleFor(Duration.ofMillis(4_000))   // then 4 s: it starts
        assertEquals(4, f.created)
        assertNotNull(ws.web)
        assertEquals(listOf("kids"), f.loads)
        assertTrue("still covered until the page is up", f.coverOn)
        // a screen other than kids gives up at once
        val g = FakeLoader(ctx)
        g.failFirst = 1
        val other = WebScreens(g, Handler(Looper.getMainLooper()))
        other.open("settings")
        assertFalse(other.isOpen)
        assertFalse(g.coverOn)
    }

    @Test fun reopenedWebViewUnseenUntilItsPageIsUp() {
        val f = FakeLoader(ctx)
        val ws = WebScreens(f, Handler(Looper.getMainLooper()))
        ws.open("settings")
        val w = ws.web!!
        ws.shown(w)
        assertEquals(1f, w.alpha)
        ws.close()
        ws.open("ask")   // inside the grace period: the same WebView, still holding the settings page
        assertSame(w, ws.web)
        assertEquals(0f, w.alpha)
        assertTrue(f.coverOn)
        ws.shown(w)
        assertEquals(1f, w.alpha)
        assertFalse(f.coverOn)
    }

    // ---------------- warm return and teardown (fix round 1) ----------------

    @Test fun warmReturnDoesNotReadAppsAgain() {
        val c = start()
        val home = c.get().homeView!!
        assertEquals("the first refresh reads the apps", 1, home.appReads)
        c.pause(); c.resume()
        main.idle()
        assertEquals("a return within 10 minutes does not", 1, home.appReads)
        home.refreshApps()   // the package receiver
        assertEquals(2, home.appReads)
        c.pause().stop().destroy()
    }

    @Test fun destroyWithWebOpenDoesNotRefresh() {
        val c = start()
        val a = c.get()
        val home = a.homeView!!
        a.openWebScreen("settings")
        main.idle()
        val before = home.refreshes
        c.pause().stop().destroy()
        main.idle()
        assertEquals("nothing redrawn on the way out", before, home.refreshes)
        assertFalse(a.webScreens!!.isOpen)
    }

    // ---------------- fix round 2 ----------------

    @Test fun kidsRetryWaitsWhileAway() {
        val f = FakeLoader(ctx)
        val ws = WebScreens(f, Handler(Looper.getMainLooper()))
        ws.open("kids")
        ws.shown(ws.web!!)
        ws.paused()   // Netflix in front
        ws.lost(ws.web!!)   // the memory killer took the paused kids renderer
        main.idleFor(Duration.ofMinutes(5))
        assertEquals("no new renderer behind the app in front", 1, f.created)
        assertTrue(ws.kidsPending)
        assertTrue("kids stays", ws.isOpen)
        ws.resumed()   // back home: at once
        assertEquals(2, f.created)
        assertEquals(listOf("kids", "kids"), f.loads)
        assertFalse(ws.kidsPending)
        // a retry already posted when the home goes away waits too
        ws.lost(ws.web!!)
        ws.paused()
        main.idleFor(Duration.ofMinutes(5))
        assertEquals(2, f.created)
        ws.resumed()
        assertEquals(3, f.created)
    }

    @Test fun homeWhileKidsLoadsDoesNotRestartIt() {
        val f = FakeLoader(ctx)
        val ws = WebScreens(f, Handler(Looper.getMainLooper()))
        ws.open("kids")
        assertTrue(ws.loading)
        ws.kidsNow(); ws.kidsNow()   // Home, Home (FireWatch's backToFirstTile too)
        assertEquals("the page that is loading is left to load", listOf("kids"), f.loads)
        // lost: Home asks for it again at once instead of waiting for the backoff
        ws.lost(ws.web!!)
        ws.kidsNow()
        assertEquals(2, f.created)
        assertEquals(listOf("kids", "kids"), f.loads)
        assertFalse(ws.kidsPending)
    }

    @Test fun kidsPageFailureShowsTheCover() {
        val f = FakeLoader(ctx)
        val ws = WebScreens(f, Handler(Looper.getMainLooper()))
        ws.open("kids")
        ws.shown(ws.web!!)
        assertFalse(f.coverOn)
        ws.pageFailed()   // MainActivity.pageFailed hides the WebView while it loads again
        assertTrue(f.coverOn)
        assertTrue(ws.loading)
        assertTrue(ws.isOpen)
        ws.shown(ws.web!!)
        assertFalse(f.coverOn)
    }

    @Test fun kidsPageFailureInActivityKeepsTheDockAway() {
        val c = start()
        val a = c.get()
        a.openWebScreen("kids")
        main.idle()
        val ws = a.webScreens!!
        val web = findWeb(a.window.decorView)!!
        ws.shown(web)
        assertFalse(ws.loading)
        // a main-frame error after the page was up
        val pf = MainActivity::class.java.getDeclaredMethod("pageFailed").apply { isAccessible = true }
        pf.invoke(a)
        assertTrue(ws.loading)
        assertFalse("the Dock does not get the keys", a.homeView!!.hasFocus())
        c.pause().stop().destroy()
    }

    @Test fun restartKeepsKids() {
        val c = start()
        val a = c.get()
        a.openWebScreen("kids")
        main.idle()
        c.newIntent(Intent(Intent.ACTION_MAIN).putExtra("restart", true))
        main.idle()
        val ws = a.webScreens!!
        assertTrue("kids stays open after Restart home", ws.isOpen)
        assertEquals(WebScreens.KIDS, ws.screen)
        assertFalse(a.homeView!!.hasFocus())
        // any other screen is closed by a restart, as before
        ws.close()
        a.openWebScreen("settings")
        main.idle()
        c.newIntent(Intent(Intent.ACTION_MAIN).putExtra("restart", true))
        main.idle()
        assertFalse(ws.isOpen)
        c.pause().stop().destroy()
    }

    @Test fun homeFrameBelowLibraryFramesCounts() {
        // an explicit stack: the home's own frame under library frames, nothing from this test class
        CrashGuard.nativeHome = true
        repeat(2) {
            val e = IllegalStateException("bind").apply { stackTrace = arrayOf(
                StackTraceElement("android.widget.TextView", "setText", "TextView.java", 1),
                StackTraceElement("org.json.JSONObject", "getString", "JSONObject.java", 2),
                StackTraceElement("app.couchtv.launcher.home.HomeView", "bindTop", "HomeView.kt", 3),
                StackTraceElement("android.os.Handler", "dispatchMessage", "Handler.java", 4),
                StackTraceElement("android.os.Looper", "loop", "Looper.java", 5)) }
            assertTrue(CrashGuard.fromNativeHome(e))
            CrashGuard.nativeCrash(ctx, e)
        }
        CrashGuard.nativeHome = false
        assertFalse(HomeMode.useNative(ctx))
    }

    @Test fun homeFrameInACauseCounts() {
        CrashGuard.nativeHome = true
        val lib = arrayOf(StackTraceElement("java.util.concurrent.FutureTask", "run", "FutureTask.java", 1),
            StackTraceElement("android.os.Looper", "loop", "Looper.java", 2))
        repeat(2) {
            val cause = NullPointerException("weather").apply { stackTrace = arrayOf(
                StackTraceElement("org.json.JSONObject", "getDouble", "JSONObject.java", 1),
                StackTraceElement("app.couchtv.launcher.home.HomeView\u0024loadRemote\u00241", "invoke", "HomeView.kt", 2)) }
            val outer = RuntimeException("wrapped", cause).apply { stackTrace = lib }
            assertTrue(CrashGuard.fromNativeHome(outer))
            CrashGuard.nativeCrash(ctx, outer)
        }
        // library frames only, cause included: never
        val none = RuntimeException("lib", RuntimeException("x").apply { stackTrace = lib }).apply { stackTrace = lib }
        assertFalse(CrashGuard.fromNativeHome(none))
        CrashGuard.nativeHome = false
        assertFalse(HomeMode.useNative(ctx))
    }
}
