package app.couchtv.launcher.home

import android.app.Application
import android.content.Context
import org.junit.Assert.assertEquals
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
@Config(sdk = [34], application = Application::class)
class RemindersTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private val tz = TimeZone.getTimeZone("Asia/Jerusalem")
    private fun at(d: Int, h: Int, m: Int = 0): Long = Calendar.getInstance(tz).run {
        clear(); set(2026, Calendar.DECEMBER, d, h, m); timeInMillis
    }
    private val now = at(5, 12)

    @Before fun clean() { ctx.getSharedPreferences("page", Context.MODE_PRIVATE).edit().clear().commit() }

    private fun keep(json: String) =
        ctx.getSharedPreferences("page", Context.MODE_PRIVATE).edit().putString("tvhome.reminders", json).commit()

    private fun r(id: String, text: String, at: Long, done: Boolean = false, allDay: Boolean = false, who: String? = null): String {
        val w = if (who != null) ",\"who\":\"$who\"" else ""
        return "{\"id\":\"$id\",\"text\":\"$text\",\"at\":$at,\"allDay\":$allDay,\"done\":$done$w}"
    }

    @Test fun chipCarriesWho() {
        keep("[" + r("w", "Call Mom", at(5, 18), who = "Tomer") + "," + r("x", "Plain", at(5, 19)) + "]")
        val c = Reminders.chips(ctx, now)
        assertEquals("Tomer", c[0].who)
        assertEquals(null, c[1].who)
    }

    @Test fun chipsTodayOnlyNotDoneNotSnoozed() {
        // done ones never show; a snooze is just a later "at" (now + 10 min) and still shows, after earlier ones
        keep("[" + listOf(
            r("a", "Done one", at(5, 8), done = true),
            r("b", "Snoozed", now + Reminders.SNOOZE_MIN * 60000L),
            r("c", "Earlier", at(5, 9)),
            r("d", "Later today", at(5, 20)),
            r("e", "Fifth", at(9, 9)),
        ).joinToString(",") + "]")
        val c = Reminders.chips(ctx, now)
        assertEquals(listOf("c", "b", "d"), c.map { it.id })   // earliest first, at most 3
        assertEquals("Earlier", c[0].text)
        assertEquals(at(5, 9), c[0].at)
    }

    @Test fun allDayShowsFrom9() {
        // an all-day reminder is stored at 09:00 of its day and sorts by that
        keep("[" + listOf(
            r("t", "At eight", at(5, 8, 30)),
            r("ad", "All day", at(5, Reminders.ALL_DAY_H), allDay = true),
            r("n", "At ten", at(5, 10)),
        ).joinToString(",") + "]")
        val c = Reminders.chips(ctx, now)
        assertEquals(listOf("t", "ad", "n"), c.map { it.id })
        assertEquals(at(5, 9), c[1].at)
        assertTrue(c[1].allDay)
        assertEquals(false, c[0].allDay)
    }

    @Test fun corruptKeyGivesNone() {
        assertTrue(Reminders.chips(ctx, now).isEmpty())
        keep("{not json")
        assertTrue(Reminders.chips(ctx, now).isEmpty())
        keep("""{"a":1}""")
        assertTrue(Reminders.chips(ctx, now).isEmpty())
        keep("""[null, 5, {"text":1,"at":2}, {"text":"x"}, {"text":"ok","at":7,"id":"k"}]""")
        assertEquals(listOf("ok"), Reminders.chips(ctx, now).map { it.text })
    }
}
