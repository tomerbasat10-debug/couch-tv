package app.couchtv.launcher.home

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import app.couchtv.launcher.MainActivity
import app.couchtv.launcher.R
import app.couchtv.launcher.Updater
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * The native home (spec 5.2): every part built in the earlier tasks, put together over the whole screen.
 *
 * Bottom to top: [background] (aerials or silk, night dim), the Shabbat glow, Top Shelf, the date and the glass clock,
 * the top bar (people, weather, quick buttons), the cards (Shabbat, Now playing, reminder chips), Keep watching, the
 * Dock, the sleep timer menu; More apps opens over all of it. MainActivity puts a web screen's WebView above this view.
 *
 * Instant-on: the constructor draws only from [HomeCache] (apps, Watch Next, weather, Shabbat, what the TV can do) and
 * the saved still: no package query, network or Watch Next read. MainActivity calls [refresh] after the first frame
 * (root.post), which reads them for real off the main thread and saves them for the next cold start.
 *
 * Keys: Up and Down walk top bar, cards, Keep watching and the Dock; each view handles its own Left, Right and OK.
 * Every key notes the background ([noteKey]), so streaming goes on while someone is there.
 */
class HomeView(private val a: MainActivity) : FrameLayout(a) {
    internal val u = homeUnit(a)
    internal val cache = HomeCache(File(a.cacheDir, "home"))
    private val main = Handler(Looper.getMainLooper())
    private val tz: TimeZone get() = TimeZone.getDefault()

    internal var settings: HomeSettings = HomeSettings.read(a)
        private set
    internal var apps: List<AppEntry> = emptyList()
        private set
    internal var shows: List<ShowEntry> = emptyList()
        private set
    private var weather: Now? = null
    private var shabbat: ShabbatTimes? = null
    private var playing: Playing? = null
    private var caps = Caps(inputs = false, screensaver = false)
    private var resumed = false
    private var firstDone = false
    /** A web screen is over the home: the aerial stays stopped under it. */
    private var covered = false
    private var unlisten: (() -> Unit)? = null
    private var dockKey: Any? = null
    private var topKey: Any? = null
    private var lastMinute = -1L
    /** The view that had the keys at the last press: it gets them back when a web screen closes. */
    private var lastZone: View? = null
    /** Screen off (the quick button): the next key wakes the screen and does nothing else. */
    internal var screenOff = false
        private set
    /** The apps must be read again (first refresh, or the package receiver fired); else only after [APPS_STALE_MS]. */
    private var appsDirty = true
    private var appsAt = Long.MIN_VALUE / 2
    /** How many times the apps were read (tests). */
    internal var appReads = 0
        private set
    /** How many times [refresh] ran (tests). */
    internal var refreshes = 0
        private set
    /** [release] ran: the activity is going, nothing is drawn or posted any more. */
    private var released = false
    private fun alive() = !released && !a.isDestroyed

    val background = BackgroundView(a)
    val cards = CardsView(a, onOpenPlaying = { pkg -> a.launchPackage(pkg) }, onOpenWeb = { s -> a.openWebScreen(s) })
    val topShelf = TopShelfView(a)
    val date = TextView(a).apply {
        setTextColor(Color.WHITE)
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 2.125f * u)   // .theme-night .date: 2.125rem, weight 500
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
        maxLines = 1
        setShadowLayer(1.125f * u, 0f, 0.125f * u, Color.argb(64, 0, 0, 0))
    }
    /** The screensaver's big clock (shown only in [saver]). */
    val clock = GlassClockView(a)
    /** The regular home's clock: small, in the top corner, with the date and the aerial's place under it. */
    val corner = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        gravity = Gravity.START
    }
    private fun cornerText(size: Float, alpha: Float, face: Typeface) = TextView(a).apply {
        setTextColor(Color.WHITE)
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size * u)
        typeface = face
        this.alpha = alpha
        maxLines = 1
        includeFontPadding = false
        setShadowLayer(0.875f * u, 0f, 0.125f * u, Color.argb(140, 0, 0, 0))   // V3: readable on a bright sky
    }
    /** A soft shade behind the top bar and the corner clock, so they stay readable on a bright sky (V3). */
    internal val topShade = View(a).apply {
        background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.argb(107, 0, 0, 0), Color.TRANSPARENT))
    }
    internal val cornerTime = cornerText(4.75f, 1f, clockFace(a)).apply { letterSpacing = -0.02f }
    internal val cornerDate = cornerText(1.5f, 0.92f, Typeface.create("sans-serif-medium", Typeface.NORMAL))
    internal val cornerPlace = cornerText(1.3f, 0.75f, Typeface.create("sans-serif", Typeface.NORMAL))

    /** The screensaver is on: only the aerial, the big clock and the date. */
    internal var saver = false
        private set
    /** The key that woke the screensaver: its other half (the key up) is swallowed too, so it does nothing else. */
    private var swallow = -1
    private val idle = Runnable { idleNow() }
    val topBar = TopBarView(a, onWho = { n -> HomeSettings.setWho(a, n) }, onQuick = { q -> quick(q) }, onOpenWeb = { s -> a.openWebScreen(s) })
    val shelf = ShelfRowView(a, onOpen = { id -> a.openWatchNextItem(id) }, onDismiss = { id -> dismiss(id) })
    val dock: DockView = DockView(a, onOpen = { p -> a.launchPackage(p) }, onFocus = { p -> dockFocus(p) }, onMenu = { })
    internal val sleep = SleepMenu(a, u) { m -> a.setNativeSleepTimer(m) }
    /** The gear's native settings (spec 2026-12-11): every key while it shows; the home behind redraws on each change. */
    internal val settingsPanel = SettingsPanel(a, u) { SettingsModel(a, a.settingsEnv) }

    private val tick = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            runCatching { cards.sync(now); dateColour() }
            if (now / 60_000L != lastMinute) runCatching { minute(now); bindCards(now); loadRemote() }
            main.postDelayed(this, SYNC_MS)
        }
    }

    init {
        clipChildren = false
        clipToPadding = false
        val full = { LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT) }
        addView(background, full())
        addView(cards.glowView, full())
        addView(topShelf, full())
        addView(topShade, LayoutParams(LayoutParams.MATCH_PARENT, (18.75f * u).toInt(), Gravity.TOP))
        addView(date, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        addView(clock, LayoutParams(LayoutParams.MATCH_PARENT, 0, Gravity.TOP))
        // WRAP_CONTENT, not the LinearLayout default MATCH_PARENT: a TextView without it keeps its width on setText (no
        // requestLayout), so a wider minute ("20:58" to "20:59") broke onto a second line that maxLines = 1 hid ("20:5").
        corner.addView(cornerTime, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        corner.addView(cornerDate, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = (0.5f * u).toInt() })
        corner.addView(cornerPlace, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = (0.25f * u).toInt() })
        addView(corner, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.LEFT).apply {
            topMargin = (3.25f * u).toInt(); leftMargin = (4f * u).toInt()
        })
        clock.visibility = View.GONE   // the regular home has the corner clock; the big one is the screensaver's
        date.visibility = View.GONE
        cornerPlace.visibility = View.GONE
        date.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 2.5f * u)
        background.onAerial = { place -> cornerPlace.text = place ?: ""; cornerPlace.visibility = if (place.isNullOrEmpty()) View.GONE else View.VISIBLE }
        addView(topBar, topBar.placement())
        addView(cards, full())
        addView(shelf, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply {
            bottomMargin = (SHELF_BOTTOM * u).toInt(); marginStart = (4f * u).toInt()
        })
        addView(dock, dock.placement())
        addView(sleep, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
            topMargin = (8.5f * u).toInt(); marginEnd = (4f * u).toInt()
        })
        addView(settingsPanel, full())
        settingsPanel.onClosed = { dock.requestFocus(); armIdle() }
        val dm = a.resources.displayMetrics
        place(dm.heightPixels)
        dock.cache = cache
        dock.onSettings = { openSettings() }
        // More apps covers the area above the Dock: the widgets there fade out under it, like the screensaver's
        // chrome (alpha only, so each keeps its own visibility rules), and come back when it closes (B2).
        dock.onMore = { open ->
            for (v in listOf(cards, shelf, topShelf, cards.glowView)) { v.animate().cancel(); v.animate().alpha(if (open) 0f else 1f).setDuration(150L).start() }
        }
        dock.onInfo = { p -> a.showAppInfo(p) }
        dock.onUninstall = { p -> a.uninstallApp(p) }
        // the still only, decoded once: the aerial starts with the first refresh, after the first frame
        background.showStill(settings)
        showCached()
    }

    // ---------------- lifecycle (MainActivity) ----------------

    /** The keys start on the Dock. */
    fun focusHome() {
        dock.requestFocus()
        post { if (!hasFocus()) dock.requestFocus() }
    }

    /** Back in front: the still at once, the video, Now playing, the ticks, and everything read again. */
    fun resume() {
        resumed = true
        unlisten?.invoke()
        unlisten = NowPlaying.listen { p -> if (alive()) { playing = p; runCatching { bindCards() } } }
        playing = NowPlaying.current()
        if (firstDone) {
            if (!covered) background.resume()
            refresh(warm = true)
        }
        main.removeCallbacks(tick)
        main.postDelayed(tick, SYNC_MS)
        armIdle()
    }

    /** An app is in front: the video stops and frees its decoder, the ticks and Now playing stop. */
    fun pause() {
        resumed = false
        main.removeCallbacks(idle)
        leaveSaver(animate = false)
        unlisten?.invoke(); unlisten = null
        main.removeCallbacks(tick)
        background.pause()
        sleep.hide()
        settingsPanel.close()
        screenOff = false
        runCatching { topShelf.rest(null, shows) }
    }

    /**
     * Reads everything again: the settings (a web screen may have changed them), Watch Next, and the apps and what the
     * TV can do when they may have changed (the package receiver fired, or [APPS_STALE_MS] went by), off the main
     * thread and saved to [HomeCache]; the weather and Shabbat times when due. The background is set again only when
     * its setting changed. [warm]: resume() already brought the background back.
     */
    fun refresh(warm: Boolean = false) {
        if (!alive()) return
        refreshes++
        val first = !firstDone
        firstDone = true
        val before = settings
        settings = HomeSettings.read(a)
        // the background or the video quality changed (Home settings, Look): the background takes the new settings
        if (settings.background != before.background || settings.aerials4k != before.aerials4k) runCatching { background.show(settings) }
        if (first && resumed && !covered && !warm) background.resume()
        bindAll(System.currentTimeMillis())
        loadRemote()
        loadLocal()
        // the TV was left on a kids profile: its kids screen, as the web home's kidSync did at start
        if (first) runCatching {
            val who = HomeSettings.who(a)
            if (who != null && who in HomeSettings.kidsPeople(a)) a.openWebScreen("kids")
        }
    }

    /** An app was installed, removed or changed (MainActivity's package receiver already read the list again). */
    fun refreshApps() {
        appsDirty = true
        loadLocal()
    }

    /** The activity is going (onDestroy): Now playing and the ticks stop, and nothing posted is drawn any more. */
    fun release() {
        released = true
        unlisten?.invoke(); unlisten = null
        main.removeCallbacks(tick)
        main.removeCallbacks(idle)
    }

    /** The network is back: the weather and Shabbat times, if they are due. */
    fun networkBack() = runCatching { loadRemote() }

    /** A web screen opened over the home: the aerial stops and frees its decoder until it closes. */
    fun webOpened() {
        covered = true
        main.removeCallbacks(idle)
        leaveSaver(animate = false)
        sleep.hide()
        settingsPanel.close()
        runCatching { topShelf.rest(null, shows) }
        background.pause()
    }

    /** A web screen closed: the settings it may have changed show now, the aerial plays again, and the keys come back. */
    fun webClosed() {
        if (!alive()) return
        covered = false
        if (resumed && firstDone) background.resume()
        refresh()
        armIdle()
        val z = lastZone?.takeIf { it.parent === this && it.visibility == View.VISIBLE } ?: dock
        z.requestFocus()
    }

    /** The gear (Dock tile, remote key): the native settings over the home. */
    fun openSettings() {
        if (!alive()) return
        leaveSaver(animate = false)
        sleep.hide()
        dock.closeMore()
        dock.closeMenu()
        main.removeCallbacks(idle)
        settingsPanel.open()
    }

    /** The Home key: More apps, the settings and the menus close, and the first Dock tile has the focus. */
    fun home() {
        leaveSaver(animate = true)
        sleep.hide()
        settingsPanel.close()
        dock.requestFocus()
        dock.focusFirst()
        runCatching { topShelf.rest(dock.focusedKey, shows) }
    }

    /** A key was pressed (MainActivity, on every key the home gets). */
    fun noteKey() {
        background.noteKey()
        armIdle()
    }

    // ---------------- the screensaver ----------------

    /** Counts [SAVER_MS] again from now, while the home is in front with nothing over it. */
    private fun armIdle() {
        main.removeCallbacks(idle)
        if (resumed && !covered && !released && !saver) main.postDelayed(idle, SAVER_MS)
    }

    /** No key for [SAVER_MS]: the screensaver, unless a menu, the grid or a move is in the way (then wait again). */
    internal fun idleNow() {
        if (!alive() || !resumed || covered || saver) return
        val busy = screenOff || sleep.isShowing || settingsPanel.isShowing || focusedChild is AppGridView || dock.menuShowing || dock.lifting != null
        if (busy) { armIdle(); return }
        enterSaver()
    }

    /** Everything but the aerial fades out; the big clock and the date fade in, in see-through white (a Mac's Lock Screen). */
    private fun enterSaver() {
        saver = true
        runCatching { topShelf.rest(null, shows) }
        date.setTextColor(GlassClockView.DATE_COLOUR)
        clock.tz = tz
        clock.setTime(System.currentTimeMillis(), settings.clock24)
        for (v in chrome()) { v.animate().cancel(); v.animate().alpha(0f).setDuration(SAVER_FADE_MS).start() }
        for (v in listOf(clock, date)) {
            v.animate().cancel()
            v.alpha = 0f
            v.visibility = View.VISIBLE
            v.animate().alpha(1f).setStartDelay(SAVER_FADE_MS / 2).setDuration(SAVER_FADE_MS).start()
        }
    }

    /** Back to the regular home: the big clock goes, everything else comes back. */
    private fun leaveSaver(animate: Boolean) {
        if (!saver) return
        saver = false
        dateColour()
        for (v in listOf(clock, date)) {
            v.animate().cancel()
            if (animate) v.animate().alpha(0f).setStartDelay(0).setDuration(200L).withEndAction { if (!saver) v.visibility = View.GONE }.start()
            else { v.alpha = 0f; v.visibility = View.GONE }
        }
        for (v in chrome()) {
            v.animate().cancel()
            if (animate) v.animate().alpha(1f).setDuration(250L).start() else v.alpha = 1f
        }
        armIdle()
    }

    /** What the screensaver hides. Only faded (alpha), never hidden, so the focus stays where it was. */
    private fun chrome(): List<View> = listOf(topBar, cards, shelf, dock, topShelf, corner, cards.glowView, topShade)

    // ---------------- drawing ----------------

    private fun place(h: Int) {
        if (h <= 0) return
        val top = (h * CLOCK_TOP).toInt()   // the screensaver clock; the date sits right on top of it
        val clp = clock.layoutParams as LayoutParams
        val dlp = date.layoutParams as LayoutParams
        val ch = (h * CLOCK_HEIGHT).toInt()
        if (clp.height == ch && clp.topMargin == top && dlp.bottomMargin == h - top) return
        clp.height = ch; clp.topMargin = top
        dlp.bottomMargin = h - top   // the date sits right on top of the clock
        clock.layoutParams = clp
        date.layoutParams = dlp
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (h != oldh) post { place(h) }
    }

    private fun showCached() {
        apps = appsFrom(cache.get(APPS))
        shows = showsFrom(cache.get(WATCH_NEXT))
        caps = capsFrom(cache.get(CAPS))
        val p = settings.weather
        weather = p?.let { runCatching { Weather.cached(it, cache) }.getOrNull() }
        shabbat = if (settings.shabbat && p != null) runCatching { Shabbat.cached(p, cache) }.getOrNull() else null
        playing = NowPlaying.current()
        bindAll(System.currentTimeMillis())
    }

    private fun bindAll(now: Long) {
        runCatching { bindDock() }
        runCatching { if (shelf.shows != shows) shelf.bind(shows) }
        runCatching { bindTop() }
        runCatching { bindCards(now) }
        runCatching { minute(now) }
    }

    private fun bindDock() {
        val saved = DockPrefs.readOrder(a)
        // Fresh prefs: hide() writes hidden_apps; a stale settings.hidden would put the tile back on loadLocal.
        val fresh = HomeSettings.read(a)
        val hidden = fresh.hidden
        val key = listOf(apps, hidden, saved, settings.language, fresh.lighter)
        if (key == dockKey) return
        dockKey = key
        dock.bind(apps, saved, hidden, lighter = fresh.lighter)
    }

    private fun bindTop() {
        val updateDot = runCatching { JSONObject(Updater.state(a)).optBoolean("available") }.getOrDefault(false)
        val args = listOf(HomeSettings.people(a), HomeSettings.who(a), settings.quick, weather, settings.weather, updateDot,
            HomeSettings.kidsPeople(a), caps.inputs, caps.screensaver, settings.fahrenheit, settings.language)
        if (args == topKey) return
        topKey = args
        @Suppress("UNCHECKED_CAST")
        topBar.bind(
            people = args[0] as List<String>, who = args[1] as String?, quick = settings.quick, weather = weather, place = settings.weather,
            updateDot = updateDot, kidsPeople = args[6] as Set<String>, canInputs = caps.inputs, canScreensaver = caps.screensaver,
            fahrenheit = settings.fahrenheit, lang = settings.language,
        )
    }

    private fun bindCards(now: Long = System.currentTimeMillis()) {
        cards.bind(if (settings.shabbat) shabbat else null, settings.shabbatLook, playing, Reminders.chips(a, now),
            settings.clock24, settings.language, now, tz)
        dateColour()
    }

    /** The date's colour follows the Shabbat look (CardsView.shabbatLook: warm when on, white when off). */
    private fun dateColour() {
        val c = cards.shabbatLook(cards.lookOn)
        cornerDate.setTextColor(c)
        if (!saver) date.setTextColor(c)
    }

    /** The minute's work: the date, the night dim on the video and the clock, the clock itself. */
    private fun minute(now: Long) {
        lastMinute = now / 60_000L
        date.text = ClockText.date(now, localeTag(settings.language), tz)
        cornerTime.text = ClockText.format(now, settings.clock24, tz)
        cornerDate.text = date.text
        val night = AerialPolicy.isNight(now, tz)
        background.setNightDim(night)
        clock.setDim(night)
        clock.tz = tz
        clock.setTime(now, settings.clock24)
    }

    /** Weather and Shabbat times: the cache at once, a refresh in the background when due (posted back here). */
    private fun loadRemote() {
        val p = settings.weather
        if (p == null) { weather = null; shabbat = null; return }
        weather = Weather.load(a, p, cache, onFresh = { n -> main.post { if (alive()) { weather = n; runCatching { bindTop() } } } })
        shabbat = if (settings.shabbat) Shabbat.load(p, cache, onFresh = { t -> main.post { if (alive()) { shabbat = t; runCatching { bindCards() } } } }) else null
        runCatching { bindTop() }
    }

    /** The apps, Watch Next and what the TV can do, read off the main thread and saved for the next cold start. */
    private fun loadLocal() {
        val now = android.os.SystemClock.elapsedRealtime()
        val withApps = appsDirty || now - appsAt >= APPS_STALE_MS
        if (withApps) { appsDirty = false; appsAt = now; appReads++ }
        executor.execute {
            val fresh = if (withApps) runCatching { HomeData.apps(a) }.getOrNull() else null
            val wn = runCatching { HomeData.watchNext(a) }.getOrNull()
            val c = if (withApps) a.Native().let { tvos ->
                Caps(runCatching { tvos.canOpenInputs() }.getOrDefault(false), runCatching { tvos.canStartScreensaver() }.getOrDefault(false))
            } else null
            fresh?.let { cache.put(APPS, appsJson(it)) }
            wn?.let { cache.put(WATCH_NEXT, showsJson(it)) }
            c?.let { cache.put(CAPS, capsJson(it)) }
            main.post {
                if (!alive()) return@post
                if (fresh != null) apps = fresh
                if (wn != null) shows = wn
                if (c != null) caps = c
                bindAll(System.currentTimeMillis())
            }
        }
    }

    // ---------------- actions ----------------

    private fun quick(q: Quick) {
        val tvos = a.Native()
        when (q) {
            Quick.SLEEP -> { sleep.show(a.getNativeSleepMinutes()); sleep.requestFocus() }
            Quick.INPUTS -> tvos.openInputs()
            Quick.SCREENSAVER -> tvos.startScreensaver()
            Quick.SCREEN_OFF -> { screenOff = true; tvos.setScreenOff(true) }
        }
    }

    /** The Dock's focus moved to [pkg]: Top Shelf rests on it, only while the Dock has the keys. */
    private fun dockFocus(pkg: String) {
        if (dock.hasFocus()) topShelf.rest(pkg, shows)
    }

    private fun dismiss(id: String) {
        val s = shows.firstOrNull { it.id == id } ?: return
        a.dismissWatchNextItem(id, s.pkg, s.title)
        shows = shows.filter { it.id != id }
        val keep = shows
        executor.execute { cache.put(WATCH_NEXT, showsJson(keep)) }
    }

    // ---------------- keys ----------------

    /** Top to bottom: the zones that can take the keys now. */
    private fun zones(): List<View> = listOfNotNull(
        topBar,
        cards.takeIf { it.canFocus },
        shelf.takeIf { it.visibility == View.VISIBLE && it.shows.isNotEmpty() },
        dock,
    )

    private fun zoneOf(v: View?): View? = zones().firstOrNull { it === v }

    private fun go(v: View) {
        v.requestFocus()
        runCatching { topShelf.rest(if (v === dock) dock.focusedKey else null, shows) }
    }

    private fun step(dir: Int): Boolean {
        val z = zones()
        val i = z.indexOfFirst { it === focusedChild }
        if (i < 0) { go(dock); return true }
        val j = i + dir
        if (j in z.indices) go(z[j])
        return true
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        noteKey()
        // the screensaver: the first key only wakes the home, down and up both
        if (saver) {
            if (e.action == KeyEvent.ACTION_DOWN) { swallow = e.keyCode; leaveSaver(animate = true) }
            return true
        }
        if (e.keyCode == swallow) {
            if (e.action == KeyEvent.ACTION_UP) swallow = -1
            return true
        }
        if (screenOff) {
            if (e.action == KeyEvent.ACTION_DOWN) { screenOff = false; runCatching { a.Native().setScreenOff(false) } }
            return true
        }
        if (sleep.isShowing) return sleep.handle(e)
        if (settingsPanel.isShowing) return settingsPanel.handle(e)
        zoneOf(focusedChild)?.let { lastZone = it }
        // More apps (over everything) has every key; it closes itself on Back
        if (focusedChild is AppGridView) return super.dispatchKeyEvent(e) || true
        val k = e.keyCode
        val down = e.action == KeyEvent.ACTION_DOWN
        // the Dock keeps Up for itself: out of it here, unless its menu is open or an app is being moved
        if (k == KeyEvent.KEYCODE_DPAD_UP && focusedChild === dock && !dock.menuShowing && dock.lifting == null) {
            return if (down) step(-1) else true
        }
        if (super.dispatchKeyEvent(e)) return true
        if (!down) return k in NAV
        return when (k) {
            KeyEvent.KEYCODE_DPAD_UP -> step(-1)
            KeyEvent.KEYCODE_DPAD_DOWN -> step(1)
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> true
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> { if (focusedChild !== dock) go(dock); true }
            else -> false
        }
    }

    // ---------------- the sleep timer menu ----------------

    /** The web's sleep menu (app.js openMenu): Off, 15, 30, 60 and 90 minutes; OK sets MainActivity's sleep timer. */
    internal class SleepMenu(c: Context, private val u: Float, private val onPick: (Int) -> Unit) : FrameLayout(c) {
        private val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; layoutDirection = View.LAYOUT_DIRECTION_LTR }
        private val rows = ArrayList<TextView>()
        var index = 0
            private set
        val isShowing: Boolean get() = visibility == View.VISIBLE

        init {
            visibility = View.GONE
            isFocusable = true
            isFocusableInTouchMode = true
            background = glass(u, 2f * u, Color.argb(166, 30, 20, 28))
            val pad = (0.75f * u).toInt()
            setPadding(pad, pad, pad, pad)
            addView(col, LayoutParams((18f * u).toInt(), LayoutParams.WRAP_CONTENT))
            for (m in MINUTES) {
                val t = TextView(c).apply {
                    text = if (m == 0) c.getString(R.string.sleep_off) else c.getString(R.string.sleep_minutes, m)
                    setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 1.5f * u)
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding((1.25f * u).toInt(), 0, (1.25f * u).toInt(), 0)
                    maxLines = 1
                }
                rows.add(t)
                col.addView(t, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (4.25f * u).toInt()))
            }
        }

        /** Opens on the row nearest the time left ([left] minutes; 0: Off). */
        fun show(left: Int) {
            index = if (left <= 0) 0 else MINUTES.indices.drop(1).minByOrNull { kotlin.math.abs(MINUTES[it] - left) } ?: 0
            armed = false
            paint()
            visibility = View.VISIBLE
        }

        fun hide() {
            if (visibility != View.GONE) visibility = View.GONE
        }

        private fun paint() {
            rows.forEachIndexed { i, t ->
                val on = i == index
                t.setTextColor(if (on) Color.parseColor("#111111") else Color.WHITE)
                t.background = if (on) GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = 1.25f * u } else null
            }
        }

        /** An OK went down while this menu was open: only its release picks, never the release of the OK that opened it. */
        private var armed = false

        /** Every key while open; Back closes, OK picks. */
        fun handle(e: KeyEvent): Boolean {
            val k = e.keyCode
            val ok = k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER
            if (e.action == KeyEvent.ACTION_DOWN) {
                when {
                    ok -> if (e.repeatCount == 0) armed = true
                    k == KeyEvent.KEYCODE_DPAD_UP -> if (index > 0) { index--; paint() }
                    k == KeyEvent.KEYCODE_DPAD_DOWN -> if (index < rows.size - 1) { index++; paint() }
                    k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_ESCAPE -> close()
                }
            } else if (e.action == KeyEvent.ACTION_UP && ok && armed) {
                armed = false
                val m = MINUTES[index]
                close()
                runCatching { onPick(m) }
            }
            return true
        }

        private fun close() {
            hide()
            (parent as? HomeView)?.let { it.topBar.requestFocus() }
        }

        companion object { val MINUTES = intArrayOf(0, 15, 30, 60, 90) }
    }

    private data class Caps(val inputs: Boolean, val screensaver: Boolean)

    companion object {
        /** The web home's clock box: 30% of the screen high, its top at 15%. */
        /** The screensaver clock's box: 40% of the screen high, its top at 14%. */
        const val CLOCK_HEIGHT = 0.235f
        const val CLOCK_TOP = 0.165f
        /** No key for this long: the screensaver (Apple TV's default is 5 minutes too). */
        const val SAVER_MS = 5 * 60_000L
        private const val SAVER_FADE_MS = 700L
        /** Keep watching sits above the Dock (2.875rem up, 9.75rem high) with 1.5rem between. */
        private const val SHELF_BOTTOM = 14.125f
        /** cards.sync() about every 15 s while in front; the minute's work when the minute turns. */
        const val SYNC_MS = 15_000L
        /** A return to the home reads the apps again only this long after the last read (the package receiver aside). */
        const val APPS_STALE_MS = 10 * 60_000L
        const val APPS = "apps"
        const val WATCH_NEXT = "watchnext"
        const val CAPS = "caps"
        private val NAV = setOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)

        /** The background reads (apps, Watch Next, the TV's input and screensaver screens). Tests swap in a direct one. */
        internal var executor: Executor = Executors.newSingleThreadExecutor { r -> Thread(r, "home").apply { isDaemon = true } }

        /** app.js I18N.locale(): the language's own locale ("he" → he-IL, "en" → en-AU), "iw" read as "he". */
        fun localeTag(language: String?): String {
            val l = (language?.takeIf { it.isNotBlank() } ?: Locale.getDefault().language).replace('_', '-')
            val base = l.substringBefore('-').lowercase(Locale.ROOT).let { if (it == "iw") "he" else it }
            return when (base) {
                "he" -> "he-IL"
                "en" -> if (l.contains('-')) l else "en-AU"
                else -> if (base == l.lowercase(Locale.ROOT)) base else l
            }
        }

        fun appsJson(list: List<AppEntry>): String = JSONArray().apply {
            for (x in list) put(JSONObject().put("pkg", x.pkg).put("label", x.label).put("banner", x.hasBanner))
        }.toString()

        fun appsFrom(json: String?): List<AppEntry> = runCatching {
            val arr = JSONArray(json ?: return emptyList())
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val p = o.optString("pkg").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                AppEntry(p, o.optString("label", p), o.optBoolean("banner", false))
            }
        }.getOrDefault(emptyList())

        fun showsJson(list: List<ShowEntry>): String = JSONArray().apply {
            for (s in list) put(JSONObject().put("id", s.id).put("pkg", s.pkg).put("title", s.title)
                .put("poster", s.poster ?: JSONObject.NULL).put("progress", s.progress?.toDouble() ?: JSONObject.NULL).put("at", s.lastWatched))
        }.toString()

        fun showsFrom(json: String?): List<ShowEntry> = runCatching {
            val arr = JSONArray(json ?: return emptyList())
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val p = o.optString("pkg").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                ShowEntry(o.optString("id"), p, o.optString("title"), if (o.isNull("poster")) null else o.optString("poster"),
                    if (o.isNull("progress")) null else o.optDouble("progress").toFloat(), o.optLong("at"))
            }
        }.getOrDefault(emptyList())

        private fun capsJson(c: Caps): String = JSONObject().put("inputs", c.inputs).put("screensaver", c.screensaver).toString()
        private fun capsFrom(json: String?): Caps = runCatching {
            val o = JSONObject(json ?: return Caps(false, false))
            Caps(o.optBoolean("inputs"), o.optBoolean("screensaver"))
        }.getOrDefault(Caps(false, false))
    }
}
