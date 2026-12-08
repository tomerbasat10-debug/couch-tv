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
 * so a quick second visit does not start a WebView again. While a screen's page loads, a plain cover is over
 * everything ([Loader.cover]); the kids screen never falls back to the full home: if its page is lost or the WebView
 * cannot start, the cover stays and the page is tried again.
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
        /** Loads the page with screen=[screen] into [web]. */
        fun load(web: View, screen: String)
        /** [web] was hidden ([close]): its page may pause. */
        fun hidden(web: View) {}
        /** Frees [web] for good (removed from the screen, WebView.destroy). */
        fun destroy(web: View)
        /** A screen was closed: the native home takes the keys again and re-reads the settings. */
        fun closed() {}
        /**
         * The loading cover over everything (on) or gone (off): a plain full-screen panel that takes every key, shown
         * while a screen's page loads, and for the kids screen whenever its page is not there.
         */
        fun cover(on: Boolean) {}
    }

    /** The WebView while it lives (open, or inside the grace period after closing). */
    var web: View? = null
        private set
    var isOpen = false
        private set
    /** The screen showing, or null. */
    var screen: String? = null
        private set
    /** The screen is open but its page is not up yet ([shown] not called): the cover is over everything. */
    var loading = false
        private set
    /** Kids: tries to bring its page back since it was lost or could not start (the backoff step). */
    internal var kidsTries = 0
        private set

    /** The activity is in front (MainActivity's onResume / onPause): kids is tried again only then. */
    var active = true
        private set
    /** A kids retry is waiting: posted, or held until [resumed]. */
    var kidsPending = false
        private set

    private val destroyLater = Runnable { destroyNow() }
    private val kidsAgain = Runnable {
        kidsPending = false
        if (!isOpen || screen != KIDS) return@Runnable
        if (!active) { kidsPending = true; return@Runnable }   // never a new renderer behind the app in front
        open(KIDS)
    }

    /** Shows [screen] ("settings", "studio", "ask", "kids", "reminders"); any other name is ignored. */
    fun open(screen: String) {
        if (screen !in SCREENS) return
        handler.removeCallbacks(destroyLater)
        handler.removeCallbacks(kidsAgain)
        kidsPending = false
        isOpen = true
        this.screen = screen
        loading = true
        cover(true)
        val w = web ?: runCatching { loader.create() }.getOrNull()?.also { web = it }
        if (w == null) {
            // the kids screen never falls back to the full home: the cover stays and the page is tried again
            if (screen == KIDS) { kidsLater(); return }
            isOpen = false; this.screen = null; loading = false
            cover(false)
            return
        }
        // seen only once its page is up ([shown]): a kept WebView still holds the last page until the new one loads
        w.alpha = 0f
        w.visibility = View.VISIBLE
        runCatching { loader.load(w, screen) }
    }

    /** MainActivity's onPageFinished for [w]: the screen's page is up, the cover goes. */
    fun shown(w: View) {
        if (w !== web || !isOpen) return
        loading = false
        kidsTries = 0
        w.alpha = 1f
        cover(false)
    }

    /**
     * Home while the kids page is not up: asked for again now, but only when there is no page to wait for (it was lost
     * or could not start, a retry is pending). A page that is loading is left to load.
     */
    fun kidsNow() {
        if (!isOpen || screen != KIDS) return
        if (web != null && !kidsPending) return
        handler.removeCallbacks(kidsAgain)
        open(KIDS)
    }

    /** MainActivity's pageFailed: the page is hidden while it is loaded again, so the cover is back over everything. */
    fun pageFailed() {
        if (!isOpen) return
        loading = true
        cover(true)
    }

    /** MainActivity.onPause: kids retries wait until the home is in front again. */
    fun paused() {
        active = false
        if (kidsPending) handler.removeCallbacks(kidsAgain)
    }

    /** MainActivity.onResume: a kids retry that waited runs now. */
    fun resumed() {
        active = true
        if (kidsPending && isOpen && screen == KIDS) {
            handler.removeCallbacks(kidsAgain)
            kidsPending = false
            open(KIDS)
        }
    }

    /** Hides the web screen at once and destroys it [GRACE_MS] later, unless [open] comes first. */
    fun close() {
        if (!isOpen) return
        isOpen = false
        screen = null
        loading = false
        handler.removeCallbacks(kidsAgain)
        kidsPending = false
        web?.let { w ->
            w.visibility = View.GONE
            runCatching { loader.hidden(w) }
        }
        cover(false)
        handler.removeCallbacks(destroyLater)
        handler.postDelayed(destroyLater, GRACE_MS)
        runCatching { loader.closed() }
    }

    /** The WebView is freed now (the grace period ran out). [quiet]: the activity is going, the home is not told. */
    fun destroyNow(quiet: Boolean = false) {
        handler.removeCallbacks(destroyLater)
        handler.removeCallbacks(kidsAgain)
        kidsPending = false
        val w = web
        web = null
        if (isOpen || loading) {
            isOpen = false; screen = null; loading = false
            cover(false)
            if (!quiet) runCatching { loader.closed() }
        }
        if (w != null) runCatching { loader.destroy(w) }
    }

    /**
     * The page's renderer died and the activity already dropped [w]: forget it. The kids screen keeps its cover and is
     * loaded again (backoff); any other screen gives the home back.
     */
    fun lost(w: View) {
        if (web !== w) return
        handler.removeCallbacks(destroyLater)
        web = null
        if (!isOpen) return
        if (screen == KIDS) { loading = true; cover(true); kidsLater(); return }
        isOpen = false; screen = null; loading = false
        cover(false)
        runCatching { loader.closed() }
    }

    private fun kidsLater() {
        val wait = minOf(KIDS_FIRST_MS shl minOf(kidsTries, 5), KIDS_MAX_MS)
        kidsTries++
        handler.removeCallbacks(kidsAgain)
        kidsPending = true
        if (active) handler.postDelayed(kidsAgain, wait)   // in the background: held until resumed()
    }

    private fun cover(on: Boolean) = runCatching { loader.cover(on) }

    companion object {
        /** How long a closed web screen's WebView is kept for a quick return (spec 5.4: 30 s). */
        const val GRACE_MS = 30_000L
        const val KIDS = "kids"
        /** The kids page tried again after 1 s, 2 s, 4 s ... at most every 30 s, for as long as it is asked for. */
        const val KIDS_FIRST_MS = 1_000L
        const val KIDS_MAX_MS = 30_000L
        val SCREENS = setOf("settings", "studio", "ask", KIDS, "reminders")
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
