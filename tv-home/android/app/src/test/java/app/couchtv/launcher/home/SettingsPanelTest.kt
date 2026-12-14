package app.couchtv.launcher.home

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.KeyEvent
import android.view.View
import org.junit.After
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
class SettingsPanelTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private var closed = 0

    private class Env : SettingsEnv {
        override fun apps() = emptyList<Pair<String, String>>()
        override fun wakeOn() = true
        override fun setWakeOn(on: Boolean) {}
        override fun updateState() = "{}"
        override fun checkUpdates() {}
        override fun installUpdate() {}
        override fun setUpdatesAuto(on: Boolean) {}
        override fun openWeb(screen: String) {}
        override fun openAndroidSettings() = true
        override fun version() = "0.13.33"
        override fun changed() {}
    }

    @Before fun clean() {
        ctx.getSharedPreferences("page", Context.MODE_PRIVATE).edit().clear().commit()
        ctx.getSharedPreferences("home", Context.MODE_PRIVATE).edit().clear().commit()
        HomeConfig.resetForTest()
        HomeConfig.bundledText = { null }
    }

    @After fun reset() = HomeConfig.resetForTest()

    private fun panel(): SettingsPanel = SettingsPanel(ctx, homeUnit(ctx)) { SettingsModel(ctx, Env()) }.also {
        it.onClosed = { closed++ }
        it.open()
        lay(it)
    }

    private fun lay(v: View) {
        v.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, 1920, 1080)
        v.draw(Canvas(Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)))
    }

    private fun key(p: SettingsPanel, action: Int, code: Int, repeat: Int = 0) = p.handle(KeyEvent(0L, 0L, action, code, repeat))
    private fun press(p: SettingsPanel, code: Int) { key(p, KeyEvent.ACTION_DOWN, code); key(p, KeyEvent.ACTION_UP, code) }

    private fun texts(v: View?): List<String> = when (v) {
        is android.widget.TextView -> listOf(v.text.toString())
        is android.view.ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    /** Review 13 Dec: Check for updates ran, but the answer showed only after leaving the page and coming back. */
    @Test fun updateResultRedrawsWhileOpen() {
        var state = "{}"
        val env = object : SettingsEnv by Env() { override fun updateState() = state }
        val p = SettingsPanel(ctx, homeUnit(ctx)) { SettingsModel(ctx, env) }.also { it.open(); lay(it) }
        repeat(7) { press(p, KeyEvent.KEYCODE_DPAD_DOWN) }
        assertEquals("tv", p.focusedId)
        press(p, KeyEvent.KEYCODE_DPAD_CENTER)
        press(p, KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals("updates", p.focusedId)
        state = """{"available":true,"latest":"0.13.33.5"}"""
        app.couchtv.launcher.Updater.nativeListener!!.invoke(state)   // the check finished on its thread
        assertTrue(texts(p.rowView("updates")).any { "0.13.33.5" in it })
        assertEquals("updates", p.focusedId)
        p.close()
        assertEquals("closing lets go of the panel", null, app.couchtv.launcher.Updater.nativeListener)
    }

    @Test fun opensOnRoot() {
        val p = panel()
        assertTrue(p.isShowing)
        assertEquals("Settings", p.title)
        assertEquals("look", p.focusedId)
        assertEquals(8, p.rowIds.size)
        assertEquals("the card sits 40px from the right", 1920 - 40, p.card.right)
        assertEquals(660, p.card.width)
    }

    @Test fun okDrillsAndBackReturns() {
        val p = panel()
        press(p, KeyEvent.KEYCODE_DPAD_DOWN)
        press(p, KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals("Weather", p.title)
        assertEquals(listOf("place", "units"), p.rowIds)
        press(p, KeyEvent.KEYCODE_BACK)
        assertEquals("Settings", p.title)
        assertEquals("weather", p.focusedId)
        press(p, KeyEvent.KEYCODE_BACK)
        assertFalse(p.isShowing)
        assertEquals(1, closed)
    }

    @Test fun strayUpIgnored() {
        val p = panel()
        key(p, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals("Settings", p.title)
    }

    @Test fun heldOkActsOnce() {
        val p = panel()
        press(p, KeyEvent.KEYCODE_DPAD_CENTER)          // Look
        press(p, KeyEvent.KEYCODE_DPAD_DOWN)            // Video quality
        press(p, KeyEvent.KEYCODE_DPAD_DOWN)            // Clock
        assertEquals("clock", p.focusedId)
        val before = HomeSettings.read(ctx).clock24
        key(p, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, 0)
        key(p, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, 1)
        key(p, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, 2)
        key(p, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(!before, HomeSettings.read(ctx).clock24)
    }

    @Test fun languageRedraws() {
        val p = panel()
        repeat(6) { press(p, KeyEvent.KEYCODE_DPAD_DOWN) }
        assertEquals("language", p.focusedId)
        press(p, KeyEvent.KEYCODE_DPAD_CENTER)
        val he = p.rowIds.indexOf("he")
        repeat(he) { press(p, KeyEvent.KEYCODE_DPAD_DOWN) }
        press(p, KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals("he", HomeSettings.read(ctx).language)
        assertEquals("שפה", p.title)
        assertEquals("he", p.focusedId)
    }

    /** QA 11 Dec: in an English panel, "עברית" and "العربية" were pushed to the right edge of their rows. */
    @Test fun rightToLeftNamesLineUpWithTheOthers() {
        val p = panel()
        repeat(6) { press(p, KeyEvent.KEYCODE_DPAD_DOWN) }
        press(p, KeyEvent.KEYCODE_DPAD_CENTER)
        lay(p)
        fun labelLeft(id: String): Float {
            val row = p.rowView(id) as android.view.ViewGroup
            val label = (0 until row.childCount).map { row.getChildAt(it) }.filterIsInstance<android.widget.TextView>().first()
            return label.left + label.layout.getLineLeft(0)
        }
        assertEquals(labelLeft("en"), labelLeft("he"), 1f)
        assertEquals(labelLeft("en"), labelLeft("ar"), 1f)
    }

    /** QA 11 Dec: "Open Couch TV when the TV comes on" was cut to "...the TV come…". Long labels wrap to a second line. */
    @Test fun longLabelsAreNotCut() {
        val p = panel()
        repeat(7) { press(p, KeyEvent.KEYCODE_DPAD_DOWN) }
        press(p, KeyEvent.KEYCODE_DPAD_CENTER)   // This TV
        lay(p)
        val row = p.rowView("wake") as android.view.ViewGroup
        val label = (0 until row.childCount).map { row.getChildAt(it) }.filterIsInstance<android.widget.TextView>().first()
        val l = label.layout
        assertEquals("nothing cut", 0, (0 until l.lineCount).sumOf { l.getEllipsisCount(it) })
        // Robolectric measures text narrower than the TV's fonts, so the cut itself does not show here: the label must
        // be allowed a second line
        assertTrue("maxLines ${label.maxLines}", label.maxLines >= 2)
        assertTrue("the whole label is in the row", label.height <= row.height)
    }

    @Test fun focusedRowStaysOnScreen() {
        val p = panel()
        press(p, KeyEvent.KEYCODE_DPAD_UP)   // already at the top: nothing breaks
        assertEquals("look", p.focusedId)
        repeat(20) { press(p, KeyEvent.KEYCODE_DPAD_DOWN) }
        assertEquals("tv", p.focusedId)
    }
}
