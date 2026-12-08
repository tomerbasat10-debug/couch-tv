package app.couchtv.launcher.home

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import app.couchtv.launcher.CrashGuard
import app.couchtv.launcher.MainActivity
import org.json.JSONObject

/**
 * The web screens the native home still opens: Home settings, Couch TV Studio (its Designs section), Ask, the kids
 * screen and the reminders panel. One WebView at most, made only when one of them is asked for ([open]); it loads the
 * same page as the old web home with `screen=<name>` added, and app.js opens that screen and calls TVOS.closeWeb()
 * when it is closed ([close]). Closing hides it at once; it is destroyed [GRACE_MS] later unless opened again first,
 * so a quick second visit does not start a WebView again.
 *
 * The page itself is loaded by MainActivity's own loader (showWeb / showOffline, makeWebView with its JS interfaces),
 * unchanged, through [Loader]; tests pass a fake one.
 */
class WebScreens(private val loader: Loader, private val handler: Handler = Handler(Looper.getMainLooper())) {
    constructor(a: MainActivity) : this(a.webScreensLoader())

    /** What WebScreens needs from the activity. All calls on the main thread. */
    interface Loader {
        /** Makes the WebView on top of the native home (null when the TV's WebView cannot start). */
        fun create(): View?
        /** Loads the page with screen=[screen] into [web], which is showing. */
        fun load(web: View, screen: String)
        /** [web] was hidden ([close]): its page may pause. */
        fun hidden(web: View) {}
        /** Frees [web] for good (removed from the screen, WebView.destroy). */
        fun destroy(web: View)
        /** A screen was closed: the native home takes the keys again and re-reads the settings. */
        fun closed() {}
    }

    /** The WebView while it lives (open, or inside the grace period after closing). */
    var web: View? = null
        private set
    var isOpen = false
        private set
    /** The screen showing, or null. */
    var screen: String? = null
        private set

    private val destroyLater = Runnable { destroyNow() }

    /** Shows [screen] ("settings", "studio", "ask", "kids", "reminders"); any other name is ignored. */
    fun open(screen: String) {
        if (screen !in SCREENS) return
        handler.removeCallbacks(destroyLater)
        isOpen = true
        this.screen = screen
        val w = web ?: runCatching { loader.create() }.getOrNull()?.also { web = it }
        if (w == null) { isOpen = false; this.screen = null; return }
        w.visibility = View.VISIBLE
        runCatching { loader.load(w, screen) }
        w.requestFocus()
    }

    /** Hides the web screen at once and destroys it [GRACE_MS] later, unless [open] comes first. */
    fun close() {
        if (!isOpen) return
        isOpen = false
        screen = null
        web?.let { w ->
            w.visibility = View.GONE
            runCatching { loader.hidden(w) }
        }
        handler.removeCallbacks(destroyLater)
        handler.postDelayed(destroyLater, GRACE_MS)
        runCatching { loader.closed() }
    }

    /** The WebView is freed now (the grace period ran out, or the activity is going). */
    fun destroyNow() {
        handler.removeCallbacks(destroyLater)
        val w = web ?: return
        web = null
        if (isOpen) { isOpen = false; screen = null; runCatching { loader.closed() } }
        runCatching { loader.destroy(w) }
    }

    /** The page's renderer died and the activity already dropped [w]: forget it, and give the home back. */
    fun lost(w: View) {
        if (web !== w) return
        handler.removeCallbacks(destroyLater)
        web = null
        if (isOpen) { isOpen = false; screen = null; runCatching { loader.closed() } }
    }

    companion object {
        /** How long a closed web screen's WebView is kept for a quick return (spec 5.4: 30 s). */
        const val GRACE_MS = 30_000L
        val SCREENS = setOf("settings", "studio", "ask", "kids", "reminders")
    }
}

/**
 * Which home this start shows. The native home is the default; the old web home (MainActivity's showWeb path,
 * unchanged) is used when it is switched off, by config.json `home.native: false` or the page key `native.off`
 * set to "true", or when CrashGuard found the native home crashing ([CrashGuard.nativeFailed]).
 */
object HomeMode {
    /** The hidden switch: config.json home.native == false, or SharedPreferences "page" native.off == "true". */
    fun switchedOff(c: Context): Boolean {
        val cfg = runCatching {
            val raw = c.getSharedPreferences("home", Context.MODE_PRIVATE).getString("config", null)
            raw != null && JSONObject(raw).optJSONObject("home")?.opt("native") == false
        }.getOrDefault(false)
        if (cfg) return true
        val off = runCatching { c.getSharedPreferences("page", Context.MODE_PRIVATE).getString("native.off", null) }.getOrNull()
        return off?.trim()?.removeSurrounding("\"") == "true"
    }

    fun useNative(c: Context): Boolean = !switchedOff(c) && !CrashGuard.nativeFailed(c)
}
