package app.couchtv.launcher.home

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.text.Layout
import android.view.View
import app.couchtv.launcher.CrashGuard
import app.couchtv.launcher.MainActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration
import java.util.concurrent.Executor
import kotlin.math.ceil

/**
 * The corner clock on the yes box read "20:5" for the whole of 20:59 after the home started at 20:58: the TextView kept the
 * width it was measured at for "20:58", the wider "9" did not fit, and maxLines = 1 hid the line the "9" broke onto.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)   // the real Inter digits: a "9" is wider than an "8"
@Config(sdk = [34], application = Application::class, qualifiers = "w1920dp-h1080dp-mdpi")
class CornerClockTest {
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

    /** One frame: the traversal the view root runs after a requestLayout (and skips without one). */
    private fun frame() { main.idleFor(Duration.ofMillis(50)) }

    private fun assertWhole(home: HomeView, s: String) {
        val t = home.cornerTime
        val layout = t.layout
        assertEquals("\"$s\" on one line in ${t.width}px (needs ${Layout.getDesiredWidth(s, t.paint)})", 1, layout.lineCount)
        assertEquals("all of \"$s\" on it, not clipped (saw \"${t.text.subSequence(0, layout.getLineEnd(0))}\")",
            s.length, layout.getLineEnd(0))
        assertEquals("nothing ellipsized", 0, layout.getEllipsisCount(0))
        val need = ceil(Layout.getDesiredWidth(s, t.paint)).toInt() + t.compoundPaddingLeft + t.compoundPaddingRight
        assertTrue("the view (${t.width}px) is as wide as \"$s\" needs ($need px)", t.width >= need)
    }

    @Test fun aWiderMinuteIsNotClipped() {
        val c = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)).setup()
        main.idle()
        val home = c.get().homeView!!
        assertEquals(View.VISIBLE, home.corner.visibility)
        // the date under the clock narrower than the time, as on the yes box, so the time alone sets the corner's width
        home.cornerDate.text = "1"
        home.cornerPlace.visibility = View.GONE
        // Inter's "9" is only 5/2048 em wider than its "8": enough to cross a pixel on the TV, not always here. A "1" to
        // "0" step is wide at any size, so it shows the same fault for certain.
        val p = home.cornerTime.paint
        assertTrue("precondition: \"20:00\" is wider than \"21:11\"", p.measureText("20:00") > p.measureText("21:11") + 1f)

        home.cornerTime.text = "21:11"   // what HomeView.minute() sets each minute
        frame()
        assertWhole(home, "21:11")

        home.cornerTime.text = "20:00"
        frame()
        assertWhole(home, "20:00")

        home.cornerTime.text = "20:58"   // the TV's case
        frame()
        home.cornerTime.text = "20:59"
        frame()
        assertWhole(home, "20:59")
    }
}
