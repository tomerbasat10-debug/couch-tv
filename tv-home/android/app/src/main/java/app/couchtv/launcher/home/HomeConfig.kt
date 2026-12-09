package app.couchtv.launcher.home

import android.content.Context
import org.json.JSONObject

/**
 * The home's settings from config.json, as the web page sees them: what apply.sh handed the app
 * (SharedPreferences "home", key "config"), else the copy built into the app at build time
 * (assets www/tv/config.js, "window.COUCH_CONFIG = {...};"). Without the second, a TV that was set up
 * by installing the APK alone got the defaults on the native home (a 12-hour clock, for one) while
 * its web screens had the real settings.
 */
object HomeConfig {
    private const val BUILT_IN = "www/tv/config.js"

    private val fromAssets: (Context) -> String? = { c ->
        runCatching { c.assets.open(BUILT_IN).bufferedReader(Charsets.UTF_8).use { it.readText() } }.getOrNull()
    }

    /** Reads the built-in config.js; replaced in tests. */
    internal var bundledText: (Context) -> String? = fromAssets

    /** The built-in copy never changes while the app runs: read it once. */
    @Volatile private var builtIn: String? = null

    /** The JSON object out of config.js's one line, or null when there is none. */
    internal fun fromJs(text: String): String? {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        return if (start < 0 || end < start) null else text.substring(start, end + 1)
    }

    /** config.json as text: apply.sh's copy first, else the built-in one, else null. */
    fun raw(c: Context): String? =
        c.getSharedPreferences("home", Context.MODE_PRIVATE).getString("config", null)
            ?: builtIn
            ?: bundledText(c)?.let(::fromJs)?.also { builtIn = it }

    /** config.json as an object; an empty one when there is none or it does not parse. */
    fun json(c: Context): JSONObject = runCatching { raw(c)?.let(::JSONObject) }.getOrNull() ?: JSONObject()

    internal fun resetForTest() {
        builtIn = null
        bundledText = fromAssets
    }
}
