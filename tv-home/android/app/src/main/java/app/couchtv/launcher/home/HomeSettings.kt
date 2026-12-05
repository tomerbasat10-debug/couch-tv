package app.couchtv.launcher.home

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

enum class Background { AERIALS, SILK }

/** The quick buttons the native home draws. The web's other ids (look, picture, ...) have no native twin and are dropped. */
enum class Quick { SLEEP, INPUTS, SCREENSAVER, SCREEN_OFF }

data class Place(val lat: Double, val lon: Double, val name: String, val tz: String)

/**
 * What the web page keeps, read natively. Sources: SharedPreferences "page" (the web's TV.keep) and the
 * "home" file's "config" key (config.json from apply.sh). Settings (ST) override config, as app.js does.
 * Every read tolerates missing or garbled JSON and gives defaults.
 */
data class HomeSettings(
    val clock24: Boolean,
    val background: Background,
    val quick: List<Quick>,
    val shabbat: Boolean,
    val shabbatLook: Boolean,
    val hidden: Set<String>,
    val language: String?,
    val weather: Place?,
) {
    companion object {
        val DEFAULT = HomeSettings(
            clock24 = false, background = Background.AERIALS, quick = listOf(Quick.SLEEP),
            shabbat = false, shabbatLook = true, hidden = emptySet(), language = null, weather = null,
        )

        private const val PAGE = "page"
        private const val HOME = "home"

        private fun pageRaw(c: Context, key: String): String? =
            runCatching { c.getSharedPreferences(PAGE, Context.MODE_PRIVATE).getString(key, null) }.getOrNull()

        /** A page value as the web's keep() stored it: a JSON string, parsed as an object, or null. */
        private fun pageObj(c: Context, key: String): JSONObject? =
            runCatching { JSONObject(pageRaw(c, key) ?: return null) }.getOrNull()

        /** app.js loadSettings: the "s" object of tvhome.settings, else empty. */
        private fun st(c: Context): JSONObject = pageObj(c, "tvhome.settings")?.optJSONObject("s") ?: JSONObject()

        private fun config(c: Context): JSONObject = runCatching {
            JSONObject(c.getSharedPreferences(HOME, Context.MODE_PRIVATE).getString("config", null) ?: return@runCatching JSONObject())
        }.getOrDefault(JSONObject())

        private fun strings(a: JSONArray?): List<String> =
            if (a == null) emptyList() else (0 until a.length()).mapNotNull { (a.opt(it) as? String)?.takeIf { s -> s.isNotEmpty() } }

        private fun bool(o: JSONObject, key: String): Boolean? = (o.opt(key) as? Boolean)

        private fun nonEmpty(o: JSONObject?, key: String): String? = (o?.opt(key) as? String)?.takeIf { it.isNotEmpty() }

        fun read(c: Context): HomeSettings = runCatching {
            val st = st(c)
            val cfg = config(c)
            val home = cfg.optJSONObject("home") ?: JSONObject()

            // app.js clock24(): ST.clock || HOME.clock, else the system's own
            val clock = nonEmpty(st, "clock") ?: nonEmpty(home, "clock")
            val clock24 = if (clock != null) clock == "24h"
            else runCatching { android.text.format.DateFormat.is24HourFormat(c) }.getOrDefault(false)

            // chosen by this port: ST.background "silk" = scenes/silk; anything else (or nothing) = aerials
            val background = if (st.opt("background") == "silk") Background.SILK else Background.AERIALS

            // app.js: QUICK = ST.quick if an array, else TVCFG.quick, else ["sleep", "picture"]
            val tvs = cfg.optJSONArray("tvs")
            val mine = nonEmpty(cfg, "default_tv")
            var tv: JSONObject? = null
            if (tvs != null) {
                for (i in 0 until tvs.length()) {
                    val t = tvs.optJSONObject(i) ?: continue
                    if (tv == null) tv = t
                    if (mine != null && t.opt("id") == mine) { tv = t; break }
                }
            }
            val quickIds = st.optJSONArray("quick") ?: tv?.optJSONArray("quick")
            val quick = if (quickIds == null) DEFAULT.quick else strings(quickIds).mapNotNull {
                when (it) {
                    "sleep" -> Quick.SLEEP
                    "input" -> Quick.INPUTS
                    "screensaver" -> Quick.SCREENSAVER
                    "screen_off" -> Quick.SCREEN_OFF
                    else -> null
                }
            }.distinct()

            val hidden = (strings(home.optJSONArray("hide_packages")) + strings(st.optJSONArray("hidden_apps"))).toSet()

            val place = st.optJSONObject("place")
            val weather = if (place != null && place.opt("lat") is Number && place.opt("lon") is Number) {
                Place(
                    place.getDouble("lat"), place.getDouble("lon"),
                    listOfNotNull(nonEmpty(place, "name"), nonEmpty(place, "area")).joinToString(", "),
                    nonEmpty(place, "timezone") ?: "auto",
                )
            } else cfg.optJSONObject("weather")?.takeIf { it.opt("lat") is Number && it.opt("lon") is Number }?.let {
                Place(it.getDouble("lat"), it.getDouble("lon"), nonEmpty(it, "place") ?: "", nonEmpty(it, "timezone") ?: "auto")
            }

            HomeSettings(
                clock24 = clock24,
                background = background,
                quick = quick,
                shabbat = bool(st, "shabbat") ?: (home.opt("shabbat") == true),
                shabbatLook = bool(st, "shabbat_look") ?: (home.opt("shabbat_look") != false),
                hidden = hidden,
                language = nonEmpty(st, "lang") ?: nonEmpty(home, "language"),
                weather = weather,
            )
        }.getOrDefault(DEFAULT)

        /** The Dock's package order the person saved (tvhome.order.tv: {"packages": [...]}); empty when none. */
        fun dockOrder(c: Context): List<String> =
            runCatching { strings(pageObj(c, "tvhome.order.tv")?.optJSONArray("packages")) }.getOrDefault(emptyList())

        /** People's names: the list kept on this TV (tvhome.people.list {"people": [{id, name}]}), else config.json's people. */
        fun people(c: Context): List<String> = runCatching {
            val kept = pageObj(c, "tvhome.people.list")?.optJSONArray("people")
            val arr = kept ?: config(c).optJSONArray("people")
            if (arr == null) emptyList() else (0 until arr.length()).mapNotNull { nonEmpty(arr.optJSONObject(it), "name") }
        }.getOrDefault(emptyList())

        /** Who is watching: tvhome.who is a plain name (the web keeps the same plain string in localStorage). */
        fun who(c: Context): String? = pageRaw(c, "tvhome.who")?.takeIf { it.isNotEmpty() }

        fun setWho(c: Context, name: String) {
            runCatching { c.getSharedPreferences(PAGE, Context.MODE_PRIVATE).edit().putString("tvhome.who", name).apply() }
        }
    }
}
