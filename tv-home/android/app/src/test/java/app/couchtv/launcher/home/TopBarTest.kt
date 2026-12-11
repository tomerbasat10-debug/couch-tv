package app.couchtv.launcher.home

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.KeyEvent
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w1920dp-h1080dp-mdpi")
class TopBarTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private val who = ArrayList<String>()
    private val quick = ArrayList<Quick>()
    private val web = ArrayList<String>()
    private val all = listOf(Quick.SLEEP, Quick.INPUTS, Quick.SCREENSAVER, Quick.SCREEN_OFF)

    @Before fun fresh() { Posters.resetForTest(); Posters.executor = java.util.concurrent.Executor { } }

    private fun bar(): TopBarView = TopBarView(ctx, { who.add(it) }, { quick.add(it) }, { web.add(it) })

    private fun lay(v: View) {
        v.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, 1920, 1080)
        v.draw(Canvas(Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)))
    }

    private fun press(v: View, code: Int) {
        v.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        v.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    @Test fun quickShowsOnlyNativeButtons() {
        val b = bar()
        // the TV has an inputs screen but cannot start a screensaver: only the buttons that can run show, in order
        b.bind(emptyList(), null, all, null, null, false, canInputs = true, canScreensaver = false)
        assertEquals(listOf(Quick.SLEEP, Quick.INPUTS, Quick.SCREEN_OFF), b.quickButtons)
        b.bind(emptyList(), null, all, null, null, false, canInputs = false, canScreensaver = true)
        assertEquals(listOf(Quick.SLEEP, Quick.SCREENSAVER, Quick.SCREEN_OFF), b.quickButtons)
        b.bind(emptyList(), null, emptyList(), null, null, false)
        assertTrue(b.quickButtons.isEmpty())
    }

    @Test fun screensaverHiddenWhenCannotStart() {
        val b = bar()
        b.bind(emptyList(), null, listOf(Quick.SCREENSAVER), null, null, false, canScreensaver = false)
        assertFalse(Quick.SCREENSAVER in b.quickButtons)
        b.bind(emptyList(), null, listOf(Quick.SCREENSAVER), null, null, false, canScreensaver = true)
        assertTrue(Quick.SCREENSAVER in b.quickButtons)
    }

    @Test fun kidsOpensWebKids() {
        val b = bar()
        b.bind(listOf("Dad", "Sam"), "Dad", listOf(Quick.SLEEP), null, null, false, kidsPeople = setOf("Sam"))
        assertEquals(listOf("Dad", "Sam"), b.peopleShown)
        press(b, KeyEvent.KEYCODE_DPAD_CENTER)           // Dad is first and is the one watching: no kids screen
        assertEquals(listOf("Dad"), who)
        assertTrue(web.isEmpty())
        press(b, KeyEvent.KEYCODE_DPAD_RIGHT)
        press(b, KeyEvent.KEYCODE_DPAD_CENTER)           // Sam has kids mode
        assertEquals(listOf("Dad", "Sam"), who)
        assertEquals(listOf("kids"), web)
    }

    @Test fun quickButtonRunsAndWeatherShows() {
        val b = bar()
        val now = Now(21, 61, System.currentTimeMillis())
        b.bind(emptyList(), null, listOf(Quick.SLEEP, Quick.SCREEN_OFF), now, Place(32.0, 34.8, "Tel Aviv", "Asia/Jerusalem"), true)
        assertTrue(b.weatherShown)
        assertTrue(b.updateDotShown)
        press(b, KeyEvent.KEYCODE_DPAD_RIGHT)
        press(b, KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf(Quick.SCREEN_OFF), quick)
        b.bind(emptyList(), null, emptyList(), null, null, false)
        assertFalse(b.weatherShown)
        assertFalse(b.updateDotShown)
    }

    @Test fun headListPicksPerson() {
        val b = bar()
        b.bind(listOf("A", "B", "C"), "A", emptyList(), null, null, false)
        press(b, KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(b.listOpen)
        press(b, KeyEvent.KEYCODE_DPAD_DOWN)
        press(b, KeyEvent.KEYCODE_DPAD_DOWN)
        press(b, KeyEvent.KEYCODE_DPAD_CENTER)
        assertFalse(b.listOpen)
        assertEquals(listOf("C"), who)
    }

    @Test fun weatherGlyphMapping() {
        assertEquals(app.couchtv.launcher.R.drawable.ic_wx_storm, WeatherGlyph.res(95, true))
        assertEquals(app.couchtv.launcher.R.drawable.ic_wx_rain, WeatherGlyph.res(61, true))
        assertEquals(app.couchtv.launcher.R.drawable.ic_wx_cloud, WeatherGlyph.res(3, true))
        assertEquals(app.couchtv.launcher.R.drawable.ic_wx_cloud, WeatherGlyph.res(45, false))
        assertEquals(app.couchtv.launcher.R.drawable.ic_wx_sun, WeatherGlyph.res(0, true))
        assertEquals(app.couchtv.launcher.R.drawable.ic_wx_moon, WeatherGlyph.res(1, false))
    }

    @Test fun bindSmokeAt1080p() {
        val b = bar()
        b.bind(listOf("A", "B", "C"), "B", all, Now(24, 0, System.currentTimeMillis()), Place(32.0, 34.8, "Tel Aviv", "Asia/Jerusalem"), true, canScreensaver = true)
        lay(b)
        assertTrue(b.width == 1920 && b.height == 1080)
    }

    private fun xIn(bar: View, v: View): Int {
        var x = 0; var cur: View? = v
        while (cur != null && cur !== bar) { x += cur.left; cur = cur.parent as? View }
        return x
    }

    private fun byDescription(bar: View, text: String): View {
        val out = ArrayList<View>()
        bar.findViewsWithText(out, text, View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
        return out.first()
    }

    /** V1 (walkthrough 11 Dec, Tomer picked "A"): the who-is-watching circle sat on the corner clock; it now sits on the right, before the quick buttons. */
    @Test fun whoSitsOnTheRightBeforeTheQuickButtons() {
        val b = bar()
        b.bind(listOf("Ann", "Tomer", "Kids"), "Ann", listOf(Quick.SLEEP), null, null, false)
        lay(b)
        val head = byDescription(b, ctx.getString(app.couchtv.launcher.R.string.top_who))
        val sleep = byDescription(b, ctx.getString(app.couchtv.launcher.R.string.q_sleep))
        assertTrue("the circle is on the right half (x=${xIn(b, head)})", xIn(b, head) > 960)
        assertTrue("the circle comes before the sleep button", xIn(b, head) + head.width <= xIn(b, sleep))
    }

    @Test fun twoPeopleSwitchAlsoOnTheRight() {
        val b = bar()
        b.bind(listOf("Ann", "Tomer"), "Ann", listOf(Quick.SLEEP), null, null, false)
        lay(b)
        val out = ArrayList<View>(); b.findViewsWithText(out, "Ann", View.FIND_VIEWS_WITH_TEXT)
        assertTrue(xIn(b, out.first()) > 960)
    }

    /** The head's list opens under it, on the right. */
    @Test fun whoListOpensOnTheRight() {
        val b = bar()
        b.bind(listOf("Ann", "Tomer", "Kids"), "Ann", listOf(Quick.SLEEP), null, null, false)
        b.requestFocus()
        lay(b)
        press(b, KeyEvent.KEYCODE_DPAD_CENTER)
        lay(b)
        assertTrue(b.listOpen)
        val out = ArrayList<View>(); b.findViewsWithText(out, "Tomer", View.FIND_VIEWS_WITH_TEXT)
        assertTrue("the list is on the right", xIn(b, out.first()) > 960)
    }

    /** V3: the weather stays readable on a bright sky. */
    @Test fun weatherTextHasAShadow() {
        val b = bar()
        b.bind(emptyList(), null, emptyList(), Now(19, 0, System.currentTimeMillis()), Place(32.0, 34.8, "Tel Aviv", "Asia/Jerusalem"), false)
        lay(b)
        val out = ArrayList<View>(); b.findViewsWithText(out, "Tel Aviv", View.FIND_VIEWS_WITH_TEXT)
        val t = out.first() as android.widget.TextView
        assertTrue("shadow radius ${t.shadowRadius}", t.shadowRadius > 0f)
    }
}
