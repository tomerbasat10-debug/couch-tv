package app.couchtv.launcher.home

import android.app.Application
import android.content.Context
import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** B1 (walkthrough 11 Dec): the OK release that opened the menu used to pick "Off" and close it at once. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w1920dp-h1080dp-mdpi")
class SleepMenuTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()

    private fun key(action: Int, code: Int, repeat: Int = 0) = KeyEvent(0L, 0L, action, code, repeat)

    @Test fun upWithoutDownDoesNotPick() {
        val picked = ArrayList<Int>()
        val m = HomeView.SleepMenu(ctx, 16f) { picked.add(it) }
        m.show(0)
        m.handle(key(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER))
        assertTrue(m.isShowing)
        assertTrue(picked.isEmpty())
    }

    @Test fun fullPressPicks() {
        val picked = ArrayList<Int>()
        val m = HomeView.SleepMenu(ctx, 16f) { picked.add(it) }
        m.show(0)
        m.handle(key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN))
        m.handle(key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER))
        m.handle(key(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER))
        assertEquals(listOf(15), picked)
        assertFalse(m.isShowing)
    }

    @Test fun reopenedMenuNeedsAFreshPress() {
        val picked = ArrayList<Int>()
        val m = HomeView.SleepMenu(ctx, 16f) { picked.add(it) }
        m.show(0)
        m.handle(key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER))
        m.hide()
        m.show(0)
        m.handle(key(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER))
        assertTrue(m.isShowing)
        assertTrue(picked.isEmpty())
    }
}
