package app.couchtv.launcher.home

import android.content.Context
import org.json.JSONArray

/** One reminder chip on the home: the reminder's own text, when it is due (epoch ms). */
data class Chip(val id: String, val text: String, val at: Long, val allDay: Boolean = false, val who: String? = null)

/**
 * The reminder chips at the top right of the home. Same rule as web/reminders.js and app.js renderChips:
 * the web keeps the list as a JSON array under "tvhome.reminders" in SharedPreferences "page"; the chips are
 * the reminders not done, earliest first, at most 3. A snooze only moves a reminder's own time ahead
 * (now + SNOOZE_MIN), and an all-day one is stored at 09:00 (ALL_DAY_H) of its day, so both simply sort by
 * their stored time: nothing is filtered by day here, exactly as in the web. Garbled or missing data gives none.
 */
object Reminders {
    const val KEY = "tvhome.reminders"
    const val MAX = 60
    const val SNOOZE_MIN = 10
    const val ALL_DAY_H = 9
    const val SHOWN = 3

    @Suppress("UNUSED_PARAMETER")
    fun chips(c: Context, now: Long): List<Chip> = runCatching {
        val raw = c.getSharedPreferences("page", Context.MODE_PRIVATE).getString(KEY, null) ?: return emptyList()
        val arr = JSONArray(raw)
        val out = ArrayList<Chip>()
        for (i in 0 until arr.length()) {
            val r = arr.optJSONObject(i) ?: continue
            val text = r.opt("text") as? String ?: continue
            val at = (r.opt("at") as? Number)?.toDouble() ?: continue   // valid(): text string, at finite number
            if (at.isNaN() || at.isInfinite()) continue
            if (r.optBoolean("done", false)) continue
            val who = (r.opt("who") as? String)?.takeIf { it.isNotEmpty() }
            out.add(Chip(r.optString("id", ""), text, at.toLong(), r.optBoolean("allDay", false), who))
        }
        out.sortedBy { it.at }.take(SHOWN)   // sortedBy is stable, like the web's sort
    }.getOrDefault(emptyList())
}

/**
 * The chip's short "when" line, the words of reminders.js whenText(r, true): Today, Tomorrow, the weekday inside the
 * coming week, else "Mon 12 Jan"; then ", 9:30 AM" unless it is an all-day one (which says "All day" here). Hebrew
 * and English; other languages fall back to English wording with their own weekday and month names.
 */
object ReminderText {
    fun whenText(chip: Chip, now: Long, h24: Boolean, lang: String?, tz: java.util.TimeZone = java.util.TimeZone.getDefault()): String {
        val he = lang != null && (lang.startsWith("he") || lang.startsWith("iw"))
        val loc = if (he) java.util.Locale("he", "IL") else java.util.Locale.ENGLISH
        fun day0(t: Long): Long = java.util.Calendar.getInstance(tz).run {
            timeInMillis = t; set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0); timeInMillis
        }
        fun addDays(t: Long, n: Int): Long = java.util.Calendar.getInstance(tz).run { timeInMillis = t; add(java.util.Calendar.DAY_OF_YEAR, n); timeInMillis }
        fun fmt(p: String) = java.text.SimpleDateFormat(p, loc).also { it.timeZone = tz }.format(java.util.Date(chip.at))
        val today = day0(now)
        val dd = day0(chip.at)
        val label = when {
            dd == today -> if (he) "היום" else "Today"
            dd == day0(addDays(today, 1)) -> if (he) "מחר" else "Tomorrow"
            dd > today && dd < day0(addDays(today, 7)) -> fmt("EEEE")
            else -> fmt("EEE d MMM")
        }
        if (chip.allDay) return label + ", " + (if (he) "כל היום" else "All day")
        val clock = if (h24) fmt("HH:mm") else {
            val c = java.util.Calendar.getInstance(tz).also { it.timeInMillis = chip.at }
            val h = c.get(java.util.Calendar.HOUR_OF_DAY)
            val m = c.get(java.util.Calendar.MINUTE)
            "${if (h % 12 == 0) 12 else h % 12}:${if (m < 10) "0" else ""}$m ${if (h < 12) "AM" else "PM"}"
        }
        return "$label, $clock"
    }
}
