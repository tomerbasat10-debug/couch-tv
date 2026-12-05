package app.couchtv.launcher.home

import android.content.Context
import org.json.JSONArray

/** One reminder chip on the home: the reminder's own text, when it is due (epoch ms). */
data class Chip(val id: String, val text: String, val at: Long)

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
            out.add(Chip(r.optString("id", ""), text, at.toLong()))
        }
        out.sortedBy { it.at }.take(SHOWN)   // sortedBy is stable, like the web's sort
    }.getOrDefault(emptyList())
}
