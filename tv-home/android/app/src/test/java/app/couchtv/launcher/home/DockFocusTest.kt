package app.couchtv.launcher.home

import android.app.Application
import android.content.Context
import android.view.KeyEvent
import android.widget.FrameLayout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DockFocusTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private val opened = ArrayList<String>()
    private val menus = ArrayList<String>()
    private val focused = ArrayList<String>()
    private var keys = 0
    private var settings = 0
    private val apps = listOf("a.one", "b.two", "c.three").map { AppEntry(it, it.uppercase(), false) }

    @Before fun fresh() {
        DockIcons.resetForTest()
        DockIcons.executor = java.util.concurrent.Executor { }   // no icon work in these tests
        ctx.getSharedPreferences("page", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After fun after() = DockIcons.resetForTest()

    private fun dock(): DockView = DockView(ctx, { opened.add(it) }, { focused.add(it) }, { menus.add(it) }).also {
        it.onKey = { keys++ }
        it.onSettings = { settings++ }
        it.bind(apps, SavedOrder(emptyList(), null), emptySet())
    }

    private fun press(d: DockView, code: Int) {
        d.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        d.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    private fun hold(d: DockView, code: Int = KeyEvent.KEYCODE_DPAD_CENTER) {
        val t = android.os.SystemClock.uptimeMillis()
        d.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
        // the repeat the system sends after 500 ms, flagged as a long press
        d.dispatchKeyEvent(KeyEvent(t, t + 500, KeyEvent.ACTION_DOWN, code, 1, 0, 0, 0, KeyEvent.FLAG_LONG_PRESS))
        d.dispatchKeyEvent(KeyEvent(t, t + 800, KeyEvent.ACTION_UP, code, 0))
    }

    private fun page(key: String) = ctx.getSharedPreferences("page", Context.MODE_PRIVATE).getString(key, null)

    @Test fun rightMovesFocus() {
        val d = dock()
        assertEquals("a.one", d.focusedKey)
        press(d, KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals("b.two", d.focusedKey)
        assertEquals(1, d.focusIndex)
        press(d, KeyEvent.KEYCODE_DPAD_LEFT)
        press(d, KeyEvent.KEYCODE_DPAD_LEFT)   // the first tile holds
        assertEquals("a.one", d.focusedKey)
        repeat(10) { press(d, KeyEvent.KEYCODE_DPAD_RIGHT) }   // 3 apps, Settings, More: the last tile holds
        assertEquals(DockView.MORE, d.focusedKey)
        assertEquals(DockView.MORE, focused.last())
        assertTrue(keys >= 26)   // onKey fired for every key
    }

    @Test fun okLaunches() {
        val d = dock()
        press(d, KeyEvent.KEYCODE_DPAD_RIGHT)
        press(d, KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("b.two"), opened)
        assertTrue(menus.isEmpty())
        repeat(2) { press(d, KeyEvent.KEYCODE_DPAD_RIGHT) }   // Settings
        press(d, KeyEvent.KEYCODE_ENTER)
        assertEquals(1, settings)
        assertEquals(listOf("b.two"), opened)
    }

    @Test fun longOkOpensMenu() {
        val d = dock()
        hold(d)
        assertEquals(listOf("a.one"), menus)
        assertTrue(d.menuShowing)
        assertTrue("the release of a long press must not open the app", opened.isEmpty())
        // Back closes the menu without opening anything
        press(d, KeyEvent.KEYCODE_BACK)
        assertFalse(d.menuShowing)
        assertTrue(opened.isEmpty())
    }

    @Test fun moveWritesWebOrderFormat() {
        val d = dock()
        hold(d)                                  // menu on a.one
        press(d, KeyEvent.KEYCODE_DPAD_CENTER)   // first item: Move
        assertEquals("a.one", d.lifting)
        press(d, KeyEvent.KEYCODE_DPAD_RIGHT)    // a.one swaps with b.two
        press(d, KeyEvent.KEYCODE_DPAD_CENTER)   // drop
        assertEquals(null, d.lifting)
        val raw = page("tvhome.order.tv")!!
        val o = JSONObject(raw)
        assertEquals(3, o.getInt("line"))
        assertEquals(listOf("b.two", "a.one", "c.three"), (0 until 3).map { o.getJSONArray("packages").getString(it) })
        assertEquals(true, o.getBoolean("pending"))
        assertEquals("""{"line":3,"packages":["b.two","a.one","c.three"],"pending":true}""", raw)
        // round trip: the native readers see what the web would
        assertEquals(listOf("b.two", "a.one", "c.three"), HomeSettings.dockOrder(ctx))
        assertEquals(SavedOrder(listOf("b.two", "a.one", "c.three"), 3), DockPrefs.readOrder(ctx))
        // and a rebind shows the new order
        d.bind(apps)
        assertEquals(listOf("b.two", "a.one", "c.three"), d.dockPackages)
    }

    @Test fun moveDownSendsAppBehindMore() {
        val d = dock()
        hold(d); press(d, KeyEvent.KEYCODE_DPAD_CENTER)
        press(d, KeyEvent.KEYCODE_DPAD_DOWN)
        val o = JSONObject(page("tvhome.order.tv")!!)
        assertEquals(2, o.getInt("line"))
        assertEquals("a.one", o.getJSONArray("packages").getString(2))   // first in line behind More apps
        assertEquals(listOf("b.two", "c.three"), d.dockPackages)
    }

    @Test fun hideWritesWebHiddenApps() {
        ctx.getSharedPreferences("page", Context.MODE_PRIVATE).edit()
            .putString("tvhome.settings", """{"s":{"lang":"he","hidden_apps":["old.app"]},"updated":1,"pending":false}""").commit()
        val d = dock()
        press(d, KeyEvent.KEYCODE_DPAD_RIGHT)
        hold(d)
        press(d, KeyEvent.KEYCODE_DPAD_DOWN)     // Hide
        press(d, KeyEvent.KEYCODE_DPAD_CENTER)
        val rec = JSONObject(page("tvhome.settings")!!)
        val s = rec.getJSONObject("s")
        assertEquals("he", s.getString("lang"))   // other settings kept
        assertEquals(listOf("old.app", "b.two"), (0 until 2).map { s.getJSONArray("hidden_apps").getString(it) })
        assertEquals(true, rec.getBoolean("pending"))
        assertNotNull(rec.opt("updated"))
        assertEquals(setOf("old.app", "b.two"), HomeSettings.read(ctx).hidden)
        assertEquals(listOf("a.one", "c.three"), d.dockPackages)
        assertEquals(listOf("a.one", "c.three"), HomeSettings.dockOrder(ctx).take(2))
    }

    @Test fun infoAndUninstallCallTheActivity() {
        val d = dock()
        val info = ArrayList<String>(); val un = ArrayList<String>()
        d.onInfo = { info.add(it) }; d.onUninstall = { un.add(it) }
        hold(d); repeat(2) { press(d, KeyEvent.KEYCODE_DPAD_DOWN) }; press(d, KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("a.one"), info)
        hold(d); repeat(3) { press(d, KeyEvent.KEYCODE_DPAD_DOWN) }; press(d, KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("a.one"), un)
    }

    @Test fun moreOpensGridAndBackCloses() {
        val host = FrameLayout(ctx)
        val d = dock()
        host.addView(d)
        repeat(4) { press(d, KeyEvent.KEYCODE_DPAD_RIGHT) }
        assertEquals(DockView.MORE, d.focusedKey)
        press(d, KeyEvent.KEYCODE_DPAD_CENTER)
        val g = host.getChildAt(1) as AppGridView
        assertEquals("a.one", g.focusedKey)
        g.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT))
        assertEquals("b.two", g.focusedKey)
        g.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER))
        g.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER))
        assertEquals(listOf("b.two"), opened)
        g.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK))
        assertEquals(1, host.childCount)
    }

    @Test fun badBindDoesNotCrash() {
        ctx.getSharedPreferences("page", Context.MODE_PRIVATE).edit().putString("tvhome.order.tv", "{{not json").commit()
        val d = DockView(ctx, {}, {}, {})
        d.bind(apps)
        assertEquals(listOf("a.one", "b.two", "c.three"), d.dockPackages)
    }

    /** B4 (walkthrough 11 Dec): the Dock kept its focus ring while the top bar had the focus. */
    @Test fun focusLookGoesWithFocus() {
        val act = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val d = dock()
        val other = android.view.View(act).apply { isFocusable = true; isFocusableInTouchMode = true }
        act.setContentView(FrameLayout(act).apply { addView(other); addView(d) })
        d.requestFocus()
        assertTrue("the Dock shows its focus while it has it", d.showsFocus)
        other.requestFocus()
        assertFalse("no tile looks focused once the focus left", d.showsFocus)
        d.requestFocus()
        assertTrue(d.showsFocus)
    }

    /** B3 (walkthrough 11 Dec): the app menu floated ~180px above the Dock instead of sitting on the tile. */
    @Test fun menuSitsOnTheTile() {
        val act = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val d = dock()
        val root = FrameLayout(act).apply { addView(d, d.placement()) }
        act.setContentView(root)
        fun lay() {
            root.measure(android.view.View.MeasureSpec.makeMeasureSpec(1920, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(1080, android.view.View.MeasureSpec.EXACTLY))
            root.layout(0, 0, 1920, 1080)
        }
        lay()
        d.requestFocus()
        press(d, KeyEvent.KEYCODE_DPAD_RIGHT)
        hold(d)
        lay()
        val u = d.u
        val panel = d.getChildAt(0) as android.view.ViewGroup
        val tile = panel.getChildAt(1)
        val m = d.menuView
        assertTrue(m.isShowing)
        val menuBottom = d.top + m.top + m.translationY + m.height
        val panelTop = d.top + panel.top
        val gap = panelTop - menuBottom
        assertTrue("gap above the Dock is ${gap}px, want 2.0u..2.5u (${2f * u}..${2.5f * u})", gap in (2f * u)..(2.5f * u))
        val menuCentre = d.left + m.left + m.translationX + m.width / 2f
        val tileCentre = d.left + panel.left + tile.left + tile.width / 2f
        assertTrue("menu centre $menuCentre vs tile centre $tileCentre", kotlin.math.abs(menuCentre - tileCentre) <= 1f)
    }

    /** B2 (walkthrough 11 Dec): More apps opened over the cards, Keep watching and Top Shelf; the home hides them on this signal. */
    @Test fun moreReportsOpenAndClose() {
        val act = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val d = dock()
        val root = FrameLayout(act).apply { addView(d, d.placement()) }
        act.setContentView(root)
        val calls = ArrayList<Boolean>()
        d.onMore = { calls.add(it) }
        d.requestFocus()
        repeat(5) { press(d, KeyEvent.KEYCODE_DPAD_RIGHT) }
        assertEquals(DockView.MORE, d.focusedKey)
        press(d, KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf(true), calls)
        root.findFocus()!!.let { g ->
            g.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK))
            g.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK))
        }
        assertEquals(listOf(true, false), calls)
        d.focusFirst()
        assertEquals("no grid open: no second close", listOf(true, false), calls)
    }
}
