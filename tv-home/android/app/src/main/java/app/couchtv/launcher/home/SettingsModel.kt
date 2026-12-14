package app.couchtv.launcher.home

import android.content.Context
import app.couchtv.launcher.R
import org.json.JSONObject

enum class Topic { LOOK, WEATHER, APPS, QUICK, SHABBAT, PEOPLE, LANGUAGE, TV }

/** OPTION: a row of a CHOICE or CHECK list (its id is the option's id). */
enum class Kind { TOPIC, TOGGLE, CHOICE, CHECK, ACTION, LINK, INFO, OPTION }

data class Row(val id: String, val kind: Kind, val label: String, val value: String = "", val checked: Boolean = false, val topic: Topic? = null)

sealed class Nav {
    object Stay : Nav()
    data class Page(val topic: Topic) : Nav()
    data class Sub(val rowId: String) : Nav()
    object Close : Nav()
}

/** What the settings do outside the stored settings: MainActivity's, faked in tests. */
interface SettingsEnv {
    fun apps(): List<Pair<String, String>>
    fun wakeOn(): Boolean
    fun setWakeOn(on: Boolean)
    fun updateState(): String
    fun checkUpdates()
    /** Updater.install: download the offered version, check it, and hand it to Android's installer. */
    fun installUpdate()
    fun setUpdatesAuto(on: Boolean)
    fun openWeb(screen: String)
    fun openAndroidSettings(): Boolean
    fun version(): String
    fun changed()
}

/**
 * The native settings (spec 2026-12-11-native-settings-design.md): pages of rows over the settings the web keeps
 * (HomeSettings.read / write, tvhome.settings), plus the few things only MainActivity can do ([SettingsEnv]).
 * Every write is followed by env.changed(), so the home behind redraws.
 */
class SettingsModel(private val c: Context, private val env: SettingsEnv) {
    private val st: HomeSettings get() = HomeSettings.read(c)
    private val t: Context get() = localized(c, st.language)
    private fun s(id: Int, vararg a: Any): String = t.getString(id, *a)
    private fun onOff(b: Boolean) = s(if (b) R.string.set_on else R.string.set_off)

    /**
     * Updates: "Check for updates", or "Update to X" once a version is on offer, with what the Updater is doing
     * (checking, the download's percent, Android's installer asking) or why the last try did not work.
     */
    private fun updatesRow(u: JSONObject): Row {
        val available = u.optBoolean("available")
        val latest = u.optString("latest")
        val title = if (available) s(R.string.set_update_install, latest) else s(R.string.set_updates)
        val value = when (u.optString("busy")) {
            "checking" -> s(R.string.set_update_checking)
            "downloading" -> s(R.string.set_update_downloading, u.optInt("progress"))
            "installing" -> s(R.string.set_update_confirm)
            else -> when (u.optString("error")) {
                "", "cancelled" -> if (!available && u.optLong("checked") > 0L) s(R.string.set_update_latest) else ""
                "allow" -> s(R.string.set_update_allow)
                "net" -> s(R.string.set_update_net)
                else -> s(R.string.set_update_failed)
            }
        }
        return Row("updates", Kind.ACTION, title, value)
    }

    private fun upd(): JSONObject = runCatching { JSONObject(env.updateState()) }.getOrDefault(JSONObject())
    private fun hiddenCount(n: Int) = if (n == 0) s(R.string.set_none) else s(R.string.set_hidden_count, n)
    private fun placeName(h: HomeSettings) = h.weather?.name?.takeIf { it.isNotEmpty() } ?: s(R.string.set_place_none)

    fun root(): List<Row> {
        val h = st
        val quickOn = QUICK.filter { it.second in h.quick }.map { s(quickLabel(it.second)) }
        return listOf(
            Row("look", Kind.TOPIC, s(R.string.set_look), bgLabel(shown(h.background)), topic = Topic.LOOK),
            Row("weather", Kind.TOPIC, s(R.string.set_weather), placeName(h), topic = Topic.WEATHER),
            Row("apps", Kind.TOPIC, s(R.string.set_apps), hiddenCount(HomeSettings.stList(c, "hidden_apps").size), topic = Topic.APPS),
            Row("quick", Kind.TOPIC, s(R.string.set_quick),
                quickOn.firstOrNull()?.let { if (quickOn.size > 1) "$it +${quickOn.size - 1}" else it } ?: s(R.string.set_none), topic = Topic.QUICK),
            Row("shabbat", Kind.TOPIC, s(R.string.set_shabbat), onOff(h.shabbat), topic = Topic.SHABBAT),
            Row("people", Kind.TOPIC, s(R.string.set_people), HomeSettings.people(c).size.toString(), topic = Topic.PEOPLE),
            Row("language", Kind.TOPIC, s(R.string.set_language), LANGS.firstOrNull { it.first == h.language }?.second ?: "", topic = Topic.LANGUAGE),
            Row("tv", Kind.TOPIC, s(R.string.set_tv), env.version(), topic = Topic.TV),
        )
    }

    fun page(topic: Topic): List<Row> {
        val h = st
        return when (topic) {
            Topic.LOOK -> listOfNotNull(
                Row("background", Kind.CHOICE, s(R.string.set_background), bgLabel(shown(h.background))),
                // only with the aerials on: silk has no video
                Row("quality", Kind.TOGGLE, s(R.string.set_quality), s(if (h.aerials4k) R.string.set_quality_4k else R.string.set_quality_1080))
                    .takeIf { shown(h.background) == Background.AERIALS },
                Row("clock", Kind.TOGGLE, s(R.string.set_clock), s(if (h.clock24) R.string.set_clock_24 else R.string.set_clock_12)),
                Row("lighter", Kind.TOGGLE, s(R.string.set_lighter), h.lighterChosen?.let { onOff(it) } ?: s(R.string.set_auto)),
            )
            Topic.WEATHER -> listOf(
                Row("place", Kind.LINK, s(R.string.set_place), placeName(h)),
                Row("units", Kind.TOGGLE, s(R.string.set_units), s(if (h.fahrenheit) R.string.set_fahrenheit else R.string.set_celsius)),
            )
            Topic.APPS -> listOf(
                Row("hidden", Kind.CHECK, s(R.string.set_hidden), hiddenCount(HomeSettings.stList(c, "hidden_apps").size)),
                Row("howto", Kind.INFO, s(R.string.set_howto)),
            )
            Topic.QUICK -> sub("quick")
            Topic.SHABBAT -> listOf(
                Row("shabbat_mode", Kind.TOGGLE, s(R.string.set_shabbat_mode), onOff(h.shabbat)),
                Row("shabbat_look", Kind.TOGGLE, s(R.string.set_shabbat_look), onOff(h.shabbatLook)),
            )
            Topic.PEOPLE -> HomeSettings.people(c).map { Row("p:$it", Kind.INFO, it) } + Row("edit", Kind.LINK, s(R.string.set_people_edit))
            Topic.LANGUAGE -> sub("lang")
            Topic.TV -> {
                val u = upd()
                listOf(
                    Row("wake", Kind.TOGGLE, s(R.string.set_wake), onOff(env.wakeOn())),
                    updatesRow(u),
                    Row("updates_auto", Kind.TOGGLE, s(R.string.set_updates_auto), onOff(u.optBoolean("auto"))),
                    Row("phone", Kind.LINK, s(R.string.set_phone)),
                    Row("android", Kind.ACTION, s(R.string.set_android)),
                    Row("help", Kind.LINK, s(R.string.set_help)),
                    Row("designs", Kind.LINK, s(R.string.set_designs)),
                    Row("advanced", Kind.LINK, s(R.string.set_advanced)),
                    Row("version", Kind.INFO, s(R.string.set_version), env.version()),
                )
            }
        }
    }

    /** The options of a CHOICE / CHECK row (or a topic that is one list), checked = current. */
    fun sub(rowId: String): List<Row> {
        val h = st
        return when (rowId) {
            "background" -> listOfNotNull(
                Row("aerials", Kind.OPTION, s(R.string.set_bg_aerials), checked = shown(h.background) == Background.AERIALS)
                    .takeIf { BackgroundView.aerialsSupported() },   // Android 6: aerials cannot play there
                Row("silk", Kind.OPTION, s(R.string.set_bg_silk), checked = shown(h.background) == Background.SILK),
            )
            "quick" -> QUICK.map { (id, q) -> Row(id, Kind.OPTION, s(quickLabel(q)), checked = q in h.quick) }
            "hidden" -> {
                val labels = env.apps().toMap()
                HomeSettings.stList(c, "hidden_apps").map { Row(it, Kind.OPTION, labels[it] ?: it, checked = true) }
            }
            "lang" -> LANGS.map { (id, name) -> Row(id, Kind.OPTION, name, checked = id == h.language) }
            else -> emptyList()
        }
    }

    /** OK on [rowId] of a root or topic page. */
    fun press(rowId: String): Nav {
        val h = st
        return when (rowId) {
            "look" -> Nav.Page(Topic.LOOK)
            "weather" -> Nav.Page(Topic.WEATHER)
            "apps" -> Nav.Page(Topic.APPS)
            "quick" -> Nav.Sub("quick")
            "shabbat" -> Nav.Page(Topic.SHABBAT)
            "people" -> Nav.Page(Topic.PEOPLE)
            "language" -> Nav.Sub("lang")
            "tv" -> Nav.Page(Topic.TV)
            "background", "hidden" -> Nav.Sub(rowId)
            "clock" -> write("clock", if (h.clock24) "12h" else "24h")
            "quality" -> write("aerial_4k", !h.aerials4k)
            // Automatic (the web decides) -> On -> Off -> Automatic: a press never silently drops the web's own choice
            "lighter" -> write("lighter", when (h.lighterChosen) { null -> true; true -> false; false -> null })
            "units" -> write("wx_unit", if (h.fahrenheit) "c" else "f")
            "shabbat_mode" -> write("shabbat", !h.shabbat)
            "shabbat_look" -> write("shabbat_look", !h.shabbatLook)
            "wake" -> { env.setWakeOn(!env.wakeOn()); env.changed(); Nav.Stay }
            "updates" -> {
                val u = upd()
                // a version on offer: OK installs it (as the web's "Update to"); otherwise OK looks again
                if (u.optString("busy").isEmpty()) { if (u.optBoolean("available")) env.installUpdate() else env.checkUpdates() }
                Nav.Stay
            }
            "updates_auto" -> { env.setUpdatesAuto(!upd().optBoolean("auto")); Nav.Stay }
            "android" -> { env.openAndroidSettings(); Nav.Stay }
            "place", "edit", "phone", "help", "designs", "advanced" -> { env.openWeb("settings"); Nav.Close }
            else -> Nav.Stay
        }
    }

    /** OK on option [optionId] of the list [rowId] opened. */
    fun pick(rowId: String, optionId: String): Nav = when (rowId) {
        "background" -> { write("background", if (optionId == "silk") "silk" else null); Nav.Page(Topic.LOOK) }
        "quick" -> {
            val on = st.quick.mapNotNull { q -> QUICK.firstOrNull { it.second == q }?.first }.toMutableSet()
            if (!on.add(optionId)) on.remove(optionId)
            write("quick", QUICK.map { it.first }.filter { it in on })
        }
        "hidden" -> write("hidden_apps", HomeSettings.stList(c, "hidden_apps").filter { it != optionId })
        "lang" -> write("lang", optionId)
        else -> Nav.Stay
    }

    private fun write(key: String, value: Any?): Nav {
        HomeSettings.write(c, key, value)
        env.changed()
        return Nav.Stay
    }

    /** What the TV really shows: silk where aerials cannot play (Android 6, BackgroundView.aerialsSupported). */
    private fun shown(b: Background) = if (BackgroundView.aerialsSupported()) b else Background.SILK
    private fun bgLabel(b: Background) = s(if (b == Background.SILK) R.string.set_bg_silk else R.string.set_bg_aerials)

    private fun quickLabel(q: Quick) = when (q) {
        Quick.SLEEP -> R.string.q_sleep
        Quick.INPUTS -> R.string.q_input
        Quick.SCREENSAVER -> R.string.q_screensaver
        Quick.SCREEN_OFF -> R.string.q_screen_off
    }

    companion object {
        /** The web's quick-button ids, in the order the top bar draws them. */
        val QUICK = listOf("sleep" to Quick.SLEEP, "input" to Quick.INPUTS, "screensaver" to Quick.SCREENSAVER, "screen_off" to Quick.SCREEN_OFF)

        /** web/i18n.js LANGS: the web's language ids and their own names. */
        val LANGS = listOf(
            "en" to "English", "es" to "Español", "es-MX" to "Español (México)", "it" to "Italiano", "de" to "Deutsch",
            "fr" to "Français", "tr" to "Türkçe", "sr-Latn-RS" to "Srpski (latinica)", "pl" to "Polski", "nl" to "Nederlands",
            "cs" to "Čeština", "he" to "עברית", "ar" to "العربية", "pt" to "Português (Brasil)", "ro" to "Română",
            "zh-CN" to "简体中文", "ko" to "한국어",
        )
    }
}
