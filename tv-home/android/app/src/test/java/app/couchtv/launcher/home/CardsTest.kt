package app.couchtv.launcher.home

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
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
import java.util.Calendar
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w1920dp-h1080dp-mdpi")
class CardsTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private val tz = TimeZone.getTimeZone("Asia/Jerusalem")
    private fun at(d: Int, h: Int, m: Int = 0): Long = Calendar.getInstance(tz).run { clear(); set(2026, Calendar.DECEMBER, d, h, m); timeInMillis }
    private val opened = ArrayList<String>()
    private val web = ArrayList<String>()

    @Before fun fresh() { Posters.resetForTest(); Posters.executor = java.util.concurrent.Executor { } }

    private fun cards() = CardsView(ctx, { opened.add(it) }, { web.add(it) })
    private fun press(v: View, code: Int) {
        v.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        v.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }
    private fun lay(v: View) {
        v.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, 1920, 1080)
        v.draw(Canvas(Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)))
    }
    private val friday = ShabbatTimes(at(4, 16, 20), at(5, 17, 20), "Parashat Vayishlach")
    private val chips = listOf(Chip("a", "Call Mom", at(5, 18), false, "Tomer"), Chip("b", "Pay rent", at(6, 9), true))

    @Test fun noCardsWhenNothing() {
        val c = cards()
        c.bind(null, true, null, emptyList(), now = at(4, 12), tz = tz)
        assertTrue(c.cardKeys.isEmpty())
        assertFalse(c.lookOn)
        assertFalse(c.greetingShown)
        assertFalse(c.canFocus)
        lay(c)
    }

    @Test fun shabbatCardBeforeChips() {
        val c = cards()
        val p = Playing("Song", "Artist", null, true, "com.spotify.tv.android")
        c.bind(friday, true, p, chips, now = at(4, 12), tz = tz)
        assertEquals(listOf("shabbat", "playing", "chip:a", "chip:b"), c.cardKeys)
        lay(c)
        assertFalse(c.lookOn)   // before candle lighting: the card shows, the look does not
    }

    @Test fun shabbatLookBetweenCandlesAndHavdalah() {
        val c = cards()
        c.bind(friday, true, null, emptyList(), h24 = true, now = at(4, 18), tz = tz)
        assertTrue(c.lookOn)
        assertTrue(c.greetingShown)
        assertEquals("Shabbat Shalom · Havdalah 17:20", c.greetingText)
        c.bind(friday, false, null, emptyList(), now = at(4, 18), tz = tz)   // look switched off in settings
        assertFalse(c.lookOn)
        c.bind(friday, true, null, emptyList(), now = at(5, 18), tz = tz)    // after havdalah: no card, no look
        assertTrue(c.cardKeys.isEmpty())
        assertFalse(c.lookOn)
    }

    @Test fun glowVisibleByDayWhenLookOnHiddenWhenOff() {
        val sat = ShabbatTimes(at(5, 16, 20), at(6, 17, 20), null)     // Saturday 6 Dec 2026, noon is inside
        val c = cards()
        c.bind(sat, true, null, emptyList(), now = at(6, 12), tz = tz)
        assertEquals(View.VISIBLE, c.glowView.visibility)
        lay(c.glowView)
        assertEquals(CardsView.SHABBAT_DATE, c.shabbatLook(true))
        c.bind(sat, false, null, emptyList(), now = at(6, 12), tz = tz)
        assertEquals(View.GONE, c.glowView.visibility)
        assertEquals(Color.WHITE, c.shabbatLook(false))
        c.bind(sat, true, null, emptyList(), now = at(6, 18), tz = tz)  // after havdalah
        assertEquals(View.GONE, c.glowView.visibility)
    }

    @Test fun syncInSameMinuteDoesNotRebuild() {
        val c = cards()
        c.bind(friday, true, null, chips, now = at(4, 12), tz = tz)
        val n = c.renders
        c.sync(at(4, 12) + 15_000)
        c.bind(friday, true, null, chips, now = at(4, 12) + 20_000, tz = tz)   // same data, same minute
        assertEquals(n, c.renders)
        c.sync(at(4, 12, 1))
        assertEquals(n + 1, c.renders)
        c.bind(friday, true, null, emptyList(), now = at(4, 12, 1), tz = tz)   // data changed
        assertEquals(n + 2, c.renders)
    }

    @Test fun postersCacheEvictsByBytes() {
        val big = { Bitmap.createBitmap(2000, 1500, Bitmap.Config.ARGB_8888) }   // 12 MB each
        for (i in 0 until 4) Posters.cachePut("u$i", big())
        assertTrue(Posters.cacheBytes() <= Posters.BUDGET)
        assertFalse(Posters.cached("u0"))
        assertTrue(Posters.cached("u3"))
    }

    @Test fun sampleNeverExceedsMaxPx() {
        for (w in listOf(100, 512, 513, 1920, 1921, 3840, 4000, 7000)) for (max in listOf(512, 1920)) {
            val s = Posters.sampleFor(w, w / 2, max)
            assertTrue("w=$w max=$max s=$s", w / s <= max)
            assertTrue(s == 1 || w / (s / 2) > max)   // and no smaller than needed
        }
    }

    @Test fun staleTopShelfGenerationDropped() {
        val dir = java.io.File(ctx.cacheDir, "ts").also { it.mkdirs() }
        fun png(name: String): String {
            val f = java.io.File(dir, name)
            f.outputStream().use { Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }
            return f.path
        }
        val queue = ArrayList<Runnable>()
        Posters.topExecutor = java.util.concurrent.Executor { queue.add(it) }
        val top = TopShelfView(ctx)
        top.show(ShowEntry("1", "a.b", "First", png("1.png"), null, 1))
        top.show(ShowEntry("2", "a.b", "Second", png("2.png"), null, 2))
        assertEquals(2, queue.size)
        queue.forEach { it.run() }
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertEquals("2", top.artFor)                 // the first one's picture was dropped, not shown
        assertFalse(Posters.cached(dir.path + "/2.png"))   // Top Shelf art is not kept in the cache
    }

    @Test fun okOpensPlayingAndReminders() {
        val c = cards()
        c.bind(friday, true, Playing("Song", "Artist", null, true, "com.spotify.tv.android"), chips, now = at(4, 12), tz = tz)
        press(c, KeyEvent.KEYCODE_DPAD_CENTER)       // focus starts on the first focusable card (the Shabbat card is skipped)
        assertEquals(listOf("com.spotify.tv.android"), opened)
        press(c, KeyEvent.KEYCODE_DPAD_DOWN)
        press(c, KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("reminders"), web)
    }

    @Test fun chipWhenTextHebrewAndEnglish() {
        val now = at(5, 12)
        assertEquals("Today, 6:00 PM", ReminderText.whenText(Chip("a", "x", at(5, 18)), now, false, "en", tz))
        assertEquals("Today, 18:00", ReminderText.whenText(Chip("a", "x", at(5, 18)), now, true, "en", tz))
        assertEquals("Tomorrow", ReminderText.whenText(Chip("a", "x", at(6, 9), true), now, true, "en", tz))
        assertEquals("היום, 18:00", ReminderText.whenText(Chip("a", "x", at(5, 18)), now, true, "he", tz))
        assertEquals("מחר", ReminderText.whenText(Chip("a", "x", at(6, 9), true), now, true, "he", tz))
        assertEquals("Monday, 9:30 AM", ReminderText.whenText(Chip("a", "x", at(7, 9, 30)), now, false, "en", tz))
        assertEquals("Sat 12 Dec, 9:00 AM", ReminderText.whenText(Chip("a", "x", at(12, 9)), now, false, "en", tz))
    }

    @Test fun shelfRowSmokeAt1080p() {
        val shows = listOf(
            ShowEntry("1", "a.b", "A long title for a show that wraps over two lines of the hero", null, 0.4f, 5),
            ShowEntry("2", "a.b", "Two", null, null, 9),
        )
        val opened = ArrayList<String>()
        val dropped = ArrayList<String>()
        val focused = ArrayList<String>()
        val row = ShelfRowView(ctx, { opened.add(it) }, { dropped.add(it) })
        row.bind(shows)
        row.onFocusShow = { focused.add(it.id) }
        lay(row)
        assertEquals(View.VISIBLE, row.visibility)
        assertTrue(row.cardViews[0].hasBar)
        assertFalse(row.cardViews[1].hasBar)
        press(row, KeyEvent.KEYCODE_DPAD_RIGHT)
        press(row, KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("2"), opened)
        // hold OK dismisses and the card leaves
        val t = android.os.SystemClock.uptimeMillis()
        row.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, 0))
        row.dispatchKeyEvent(KeyEvent(t, t + 500, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, 1, 0, 0, 0, KeyEvent.FLAG_LONG_PRESS))
        row.dispatchKeyEvent(KeyEvent(t, t + 800, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER, 0))
        assertEquals(listOf("2"), dropped)
        assertEquals(listOf("1"), row.shows.map { it.id })
        assertEquals("1", focused.last())   // the card that took the focus is announced
        row.bind(emptyList())
        assertEquals(View.GONE, row.visibility)
    }

    @Test fun topShelfRestsThenShows() {
        val top = TopShelfView(ctx)
        val shows = listOf(
            ShowEntry("1", "a.b", "Old", "/nope", null, 5),
            ShowEntry("2", "a.b", "New", "/nope", null, 9),
            ShowEntry("3", "c.d", "Other", "/nope", null, 1),
        )
        top.rest("a.b", shows)
        assertFalse(top.showing)                                  // not before the rest delay
        org.robolectric.shadows.ShadowLooper.idleMainLooper(TopShelfView.REST_MS - 50, java.util.concurrent.TimeUnit.MILLISECONDS)
        assertFalse(top.showing)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(100, java.util.concurrent.TimeUnit.MILLISECONDS)
        assertEquals("2", top.current?.id)                        // the newest show of that app
        lay(top)
        top.rest(null, shows)                                     // leaving the Dock ends it at once
        assertFalse(top.showing)
    }
}
