package app.couchtv.launcher.home

import android.graphics.Bitmap
import android.graphics.Canvas
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
class GlassClockTest {
    private val tz = TimeZone.getTimeZone("Asia/Jerusalem")

    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int): Long =
        Calendar.getInstance(tz).apply { clear(); set(y, mo - 1, d, h, mi, 0) }.timeInMillis

    @Test fun format24h() {
        assertEquals("02:08", ClockText.format(at(2026, 12, 5, 2, 8), true, tz))
        assertEquals("22:40", ClockText.format(at(2026, 12, 5, 22, 40), true, tz))
    }

    @Test fun format12hNoAmPm() {
        assertEquals("2:08", ClockText.format(at(2026, 12, 5, 2, 8), false, tz))
        assertEquals("12:00", ClockText.format(at(2026, 12, 5, 0, 0), false, tz))
        assertEquals("1:05", ClockText.format(at(2026, 12, 5, 13, 5), false, tz))
    }

    @Test fun changedMarksOnlyMovedDigits() {
        assertArrayEquals(booleanArrayOf(false, false, false, true, true), ClockText.changed("22:39", "22:40"))
        assertArrayEquals(booleanArrayOf(false, false, false, false, true), ClockText.changed("22:40", "22:41"))
    }

    @Test fun changedAllWhenLengthDiffers() {
        assertArrayEquals(booleanArrayOf(true, true, true, true), ClockText.changed("12:59", "1:00"))
    }

    @Test fun dateInEnglishAndHebrew() {
        val t = at(2026, 12, 5, 10, 0)
        val en = ClockText.date(t, "en", tz)
        assertTrue(en, en.startsWith("Saturday") && en.contains("5") && en.contains("December") && !en.contains(","))
        val he = ClockText.date(t, "he", tz)
        assertTrue(he, he.contains("5") && he.isNotEmpty() && !he.contains(","))
    }

    private fun view(w: Int = 1920, h: Int = 324): GlassClockView {
        val v = GlassClockView(RuntimeEnvironment.getApplication())
        v.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(h, android.view.View.MeasureSpec.EXACTLY),
        )
        v.layout(0, 0, w, h)
        return v
    }

    private fun draw(v: GlassClockView) {
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b))
    }

    @Test fun drawsAtTvSizeWithoutThrowing() {
        val v = view()
        v.setTime(at(2026, 12, 5, 22, 39), true)
        draw(v)
        v.setDim(true)
        draw(v)
        assertFalse(v.isRolling())
    }

    @Test fun minuteChangeRollsExactlyChangedDigits() {
        val v = view()
        v.setTime(at(2026, 12, 5, 22, 39), true)
        assertFalse(v.isRolling())
        v.setTime(at(2026, 12, 5, 22, 40), true)
        assertTrue(v.isRolling())
        assertArrayEquals(booleanArrayOf(false, false, false, true, true), v.rollingMask())
        draw(v)
        // same minute again: no new roll mask
        v.setTime(at(2026, 12, 5, 22, 40), true)
        assertArrayEquals(booleanArrayOf(false, false, false, true, true), v.rollingMask())
        v.finishRollForTest()
        assertFalse(v.isRolling())
        draw(v)
    }

    @Test fun tintColoursTheDigitsAndNightDimsThem() {
        val v = view()
        v.setTime(at(2026, 12, 5, 18, 50), true)
        draw(v)
        v.tint = android.graphics.Color.rgb(240, 230, 250)
        assertEquals(android.graphics.Color.rgb(240, 230, 250), v.colourForTest() or 0xFF000000.toInt())
        v.setDim(true)
        assertEquals(android.graphics.Color.rgb(192, 184, 200), v.colourForTest() or 0xFF000000.toInt())
        v.setTime(at(2026, 12, 5, 18, 51), true)
        assertTrue(v.isRolling())
        draw(v)
    }

    @Test fun digitsAreSeeThroughWhiteLikeAMacLockScreen() {
        val v = view()
        v.setTime(at(2026, 12, 5, 18, 50), true)
        draw(v)
        val c = v.colourForTest()
        assertEquals(android.graphics.Color.WHITE, c or 0xFF000000.toInt())
        assertEquals(GlassClockView.OPACITY, android.graphics.Color.alpha(c))
        v.setDim(true)
        assertEquals(GlassClockView.OPACITY, android.graphics.Color.alpha(v.colourForTest()))   // night dims the colour, not the see-through
    }
}
