package app.couchtv.launcher.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LightingColorFilter
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.couchtv.launcher.R
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/** rem of the web home, in pixels: 100vw / 120 (a 1080p screen is 16 px). */
internal fun homeUnit(c: Context): Float = maxOf(1f, c.resources.displayMetrics.widthPixels / 120f)

/** The Dock's icons: memory, then HomeCache on disk, then PackageManager; all off the main thread. */
internal object DockIcons {
    internal var executor: Executor = Executors.newFixedThreadPool(2)
    private val mem = object : LruCache<String, Bitmap>(48) {}
    private val main = Handler(Looper.getMainLooper())

    fun peek(pkg: String): Bitmap? = mem.get(pkg)
    internal fun cachePut(pkg: String, b: Bitmap) { mem.put(pkg, b) }
    /** Drops the icons kept in memory; they come back from HomeCache on disk (HomeMemory.trim). */
    internal fun clear() = mem.evictAll()

    /** [done] runs on the main thread with the icon, or null (the tile then keeps its name on a plain tile). */
    fun load(c: Context, cache: HomeCache, pkg: String, done: (Bitmap?) -> Unit) {
        val app = c.applicationContext
        val gen = HomeMemory.generation
        executor.execute {
            val b = runCatching {
                cache.icon(pkg) ?: render(app, pkg)?.also { cache.putIcon(pkg, it) }
            }.getOrNull()
            if (b != null && gen == HomeMemory.generation) mem.put(pkg, b)
            main.post { runCatching { done(b) } }
        }
    }

    private fun render(c: Context, pkg: String): Bitmap? = runCatching {
        val d = c.packageManager.getApplicationIcon(pkg)
        val px = HomeCache.ICON_PX
        val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, px, px)
        d.draw(Canvas(b))
        b
    }.getOrNull()

    internal fun resetForTest() { mem.evictAll(); executor = Executors.newFixedThreadPool(2) }
}

/** OK pressed and held (KeyEvent.isLongPress, or 500 ms): the click comes on key up, only if the hold did not fire. */
internal class OkPress(private val onLong: () -> Unit) {
    private val h = Handler(Looper.getMainLooper())
    private val timer = Runnable { fire() }
    var active = false
        private set
    private var long = false

    private fun fire() {
        if (long) return
        long = true
        h.removeCallbacks(timer)
        runCatching { onLong() }
    }

    fun down(e: KeyEvent) {
        if (e.repeatCount == 0 && !active) { active = true; long = false; h.postDelayed(timer, 500) }
        if (active && (e.isLongPress || e.repeatCount > 0)) fire()
    }

    /** True when this release is a plain click. */
    fun up(): Boolean {
        h.removeCallbacks(timer)
        val click = active && !long
        active = false; long = false
        return click
    }
}

/**
 * One Night tile: 7rem, Apple-style rounded face, a white 0.25rem ring and a label under it when focused.
 * Focus lifts it (scale 1.16, up 0.625rem) with the web's spring; the face leans one way on a press and settles
 * (the tvOS lean of commit c3ece5a). All with ViewPropertyAnimator, and nothing moves at rest.
 */
internal class AppTile(c: Context, private val u: Float, val key: String, label: String, kind: Kind) : FrameLayout(c) {
    var label: String = label
        private set
    enum class Kind { APP, GEAR, MORE }

    private val size = (7f * u).toInt()
    private val ring = View(c).apply {
        background = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = 0.225f * size + 0.25f * u }
        alpha = 0f
    }
    private val face: View
    private val image: ImageView?
    private val name = TextView(c).apply {
        text = label
        setTextColor(Color.WHITE)
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 1.25f * u)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        alpha = 0f
    }
    var focused = false
        private set
    var lifted = false
        private set

    /** The Settings/More face: see-through glass at rest, solid when focused (the white ring sits behind it). */
    private var sysPlate: GradientDrawable? = null

    init {
        clipChildren = false
        clipToPadding = false
        val ringPad = (0.25f * u).toInt()
        addView(ring, LayoutParams(size + 2 * ringPad, size + 2 * ringPad).apply { setMargins(-ringPad, -ringPad, 0, 0) })
        when (kind) {
            Kind.APP -> {
                image = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP; background = plate(Color.parseColor("#2a2a30")) }
                face = image
            }
            else -> {
                image = null
                face = ImageView(c).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    val pad = ((7f - 2.75f) / 2f * u).toInt()
                    setPadding(pad, pad, pad, pad)
                    setImageResource(if (kind == Kind.GEAR) R.drawable.dock_gear else R.drawable.dock_more)
                    background = plate(SYS_REST).also { sysPlate = it }
                }
            }
        }
        val r = 0.225f * size
        face.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, r)
        }
        face.clipToOutline = true
        addView(face, LayoutParams(size, size))
        addView(name, LayoutParams((11f * u).toInt(), (1.75f * u).toInt()).apply {
            setMargins((-2f * u).toInt(), size + (0.75f * u).toInt(), 0, 0)
        })
        image?.setColorFilter(DIM)
    }

    private fun plate(color: Int) = GradientDrawable().apply { setColor(color); cornerRadius = 0.225f * size }

    /** A plain tile with the app's name, until its icon is loaded (the web's .face.word). */
    private val word: TextView? = if (kind == Kind.APP) TextView(context).apply {
        text = label
        setTextColor(Color.WHITE)
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 1.125f * u)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gravity = Gravity.CENTER
        setPadding((0.5f * u).toInt(), 0, (0.5f * u).toInt(), 0)
        maxLines = 3
        ellipsize = android.text.TextUtils.TruncateAt.END
    }.also { addView(it, LayoutParams(size, size)) } else null

    var hasIcon = false
        private set

    fun setIcon(b: Bitmap?) {
        val img = image ?: return
        if (b == null) return
        img.setImageBitmap(b)
        hasIcon = true
        word?.visibility = View.GONE
    }

    /** Gear/More after a language change: the tile is kept in byKey. */
    fun relabel(s: String) {
        if (s == label) return
        label = s
        name.text = s
    }

    /** Applies the focus look; [animate] false snaps (first paint, tests). [settled] drops elevation after idle. */
    fun setFocusLook(on: Boolean, lift: Boolean = false, animate: Boolean = true, settled: Boolean = false) {
        focused = on
        lifted = lift
        image?.setColorFilter(if (on) null else DIM)
        sysPlate?.setColor(if (on) SYS_FOCUSED else SYS_REST)
        word?.alpha = if (on) 1f else 0.82f
        val s = if (lift) 1.2f else if (on) 1.16f else 1f
        val ty = if (lift) -1.5f * u else if (on) -0.625f * u else 0f
        elevation = if (on && !settled) 2f else 0f   // above neighbours while moving; quiet when settled
        if (!animate) {
            animate().cancel()
            scaleX = s; scaleY = s; translationY = ty
            ring.alpha = if (on) 1f else 0f
            name.alpha = if (on) 1f else 0f
            return
        }
        animate().cancel()
        animate().scaleX(s).scaleY(s).translationY(ty).setDuration(if (on) 300L else 200L)
            .setInterpolator(if (on) SPRING else PathInterpolator(0.2f, 0.8f, 0.2f, 1f)).start()
        ring.animate().cancel()
        ring.animate().alpha(if (on) 1f else 0f).setDuration(200).start()
        name.animate().cancel()
        name.animate().alpha(if (on) 1f else 0f).setDuration(200).start()
    }

    /** The tvOS lean: the face tips the way the press went and springs back flat in 560 ms (damped, 3 steps). */
    fun nudge(dx: Int, dy: Int) {
        if (dx == 0 && dy == 0) return
        face.cameraDistance = 60f * u * 4
        val f = face
        fun pose(k: Float) { f.rotationX = -dy * 5f * k; f.rotationY = dx * 7f * k; f.translationX = dx * 0.375f * u * k; f.translationY = dy * 0.375f * u * k }
        fun to(k: Float, ms: Long, next: (() -> Unit)?) {
            val a = f.animate().rotationX(-dy * 5f * k).rotationY(dx * 7f * k)
                .translationX(dx * 0.375f * u * k).translationY(dy * 0.375f * u * k).setDuration(ms)
                .setInterpolator(android.view.animation.AccelerateDecelerateInterpolator())
            a.withEndAction { next?.invoke() }
            a.start()
        }
        f.animate().cancel()
        pose(1f)
        to(-0.28f, 235) { to(0.08f, 175) { to(0f, 146, null) } }
    }

    companion object {
        private val SYS_REST = Color.argb(36, 255, 255, 255)
        /** Opaque, so the white ring behind does not wash the white gear and dots out. */
        private val SYS_FOCUSED = Color.rgb(58, 58, 64)
        private val DIM = LightingColorFilter(0xFFD1D1D1.toInt(), 0)   // the web's brightness(0.82) on resting icons
        /** app.css --spring: cubic-bezier(0.3, 1.32, 0.55, 1), a little past, then back. */
        private val SPRING = PathInterpolator(0.3f, 1.32f, 0.55f, 1f)
    }
}

/**
 * The native home's Dock: one row of the first 10 apps (small icons, glass panel), then the Settings and More tiles.
 * Left/Right move the focus, OK opens ([onOpen]), holding OK opens the app menu ([onMenu], then Move/Hide/App info/
 * Uninstall). More opens the full grid ([AppGridView]) over this view's parent; Back closes it.
 *
 * [onFocus] gets the focused app's package; "com.android.tv.settings" for Settings and [MORE] for the More tile.
 * [onKey] fires on every key so the background can noteKey(). The caller must not clip this view's parent (the
 * label and the menu sit outside the panel).
 */
class DockView(
    c: Context,
    private val onOpen: (String) -> Unit,
    private val onFocus: (String) -> Unit,
    private val onMenu: (String) -> Unit,
    internal val u: Float = homeUnit(c),
) : FrameLayout(c) {
    var onSettings: (() -> Unit)? = null
    /** More apps opened (true) or closed (false): HomeView hides the widgets the grid would cover (B2). */
    var onMore: ((open: Boolean) -> Unit)? = null
    var onKey: (() -> Unit)? = null
    /** MainActivity.showAppInfo / uninstallApp. */
    var onInfo: ((String) -> Unit)? = null
    var onUninstall: ((String) -> Unit)? = null
    internal var cache: HomeCache = HomeCache(File(c.cacheDir, "home"))

    private val maxDock = 10
    private val mainHandler = Handler(Looper.getMainLooper())
    private val panel = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        clipChildren = false
        clipToPadding = false
        gravity = Gravity.CENTER_VERTICAL
        val px = (1.75f * u).toInt()
        val py = (1.375f * u).toInt()
        setPadding(px, py, px, py)
        background = GradientDrawable().apply {
            setColor(Color.argb(82, 30, 20, 28))   // rgba(30, 20, 28, 0.32); the web blurs behind it, this does not
            cornerRadius = 2.875f * u
            setStroke(maxOf(1, (0.0625f * u).toInt()), Color.argb(41, 255, 210, 220))
        }
    }
    private val menu = AppMenu(c, u)
    private val okPress = OkPress { longOk() }
    private var tiles: List<AppTile> = emptyList()
    private val byKey = HashMap<String, AppTile>()
    private var all: MutableList<AppEntry> = ArrayList()
    private var line = 0
    private var apps: List<AppEntry> = emptyList()
    private var grid: AppGridView? = null

    /** Index of the focused tile (apps, then Settings, then More). */
    var focusIndex = 0
        private set
    /** The package (or [SETTINGS], [MORE]) of the focused tile; "" when there are none. */
    val focusedKey: String get() = tiles.getOrNull(focusIndex)?.key ?: ""
    /** The app being moved with the remote, or null. */
    var lifting: String? = null
        private set
    val menuShowing: Boolean get() = menu.isShowing
    internal val menuView: AppMenu get() = menu
    internal val dockPackages: List<String> get() = all.take(line).map { it.pkg }
    /** A tile is drawn focused (only while the Dock has the focus: B4). */
    internal val showsFocus: Boolean get() = tiles.any { it.focused }

    init {
        clipChildren = false
        clipToPadding = false
        isFocusable = true
        isFocusableInTouchMode = true
        addView(panel, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        addView(menu, LayoutParams(menu.wantedWidth(), LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START))
        menu.onPick = { act -> menuPicked(act) }
        menu.onClose = { if (lifting == null) paint(false) }
    }

    /** Where HomeView puts the Dock: bottom centre, 2.875rem up. */
    fun placement(): LayoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        .apply { bottomMargin = (2.875f * u).toInt() }

    /**
     * Shows the Dock for [apps] (HomeData.apps). The saved order and the hidden apps are read here (small JSON in
     * SharedPreferences) unless passed in; the first 10 untucked apps in order are the Dock.
     */
    /** Lighter home: quieter focus (no elevation beat). */
    var lighter: Boolean = false

    fun bind(apps: List<AppEntry>, saved: SavedOrder? = null, hidden: Set<String>? = null, lighter: Boolean? = null) {
        runCatching {
            if (lighter != null) this.lighter = lighter
            this.apps = apps.filter { it.pkg != SETTINGS }   // the gear tile is Settings, as in the web
            val so = saved ?: DockPrefs.readOrder(context)
            val hid = hidden ?: HomeSettings.read(context).hidden
            val arr = HomeData.arrange(this.apps, so.packages, hid, so.line, maxDock)
            all = arr.items.toMutableList()
            line = arr.line
            lifting = null
            render()
        }
    }

    private fun tileFor(a: AppEntry): AppTile = byKey[a.pkg]?.takeIf { it.label == a.label } ?: AppTile(context, u, a.pkg, a.label, AppTile.Kind.APP).also { byKey[a.pkg] = it }

    private fun render() {
        // Language can change under us: rebuild gear/More labels (tiles are getOrPut once).
        val gear = byKey.getOrPut(SETTINGS) { AppTile(context, u, SETTINGS, context.getString(R.string.dock_settings), AppTile.Kind.GEAR) }
            .also { it.relabel(context.getString(R.string.dock_settings)) }
        val more = byKey.getOrPut(MORE) { AppTile(context, u, MORE, context.getString(R.string.dock_more), AppTile.Kind.MORE) }
            .also { it.relabel(context.getString(R.string.dock_more)) }
        val list = all.take(line).map { tileFor(it) } + gear + more
        panel.removeAllViews()
        val gap = (1.625f * u).toInt()
        list.forEachIndexed { i, t ->
            (t.parent as? ViewGroup)?.removeView(t)
            panel.addView(t, LinearLayout.LayoutParams((7f * u).toInt(), (7f * u).toInt()).apply { if (i > 0) marginStart = gap })
        }
        tiles = list
        focusIndex = focusIndex.coerceIn(0, maxOf(0, tiles.size - 1))
        lifting?.let { p -> tiles.indexOfFirst { it.key == p }.takeIf { it >= 0 }?.let { focusIndex = it } }
        paint(false)
        list.forEach { t ->
            val a = all.firstOrNull { it.pkg == t.key }
            if (a != null && !t.hasIcon) {
                DockIcons.peek(a.pkg)?.let { t.setIcon(it) } ?: DockIcons.load(context, cache, a.pkg) { b -> t.setIcon(b) }
            }
        }
        runCatching { onFocus(focusedKey) }
    }

    private fun paint(animate: Boolean) {
        val on = grid == null && hasFocus()
        tiles.forEachIndexed { i, t ->
            t.setFocusLook(on && i == focusIndex, on && t.key == lifting && i == focusIndex, animate && !lighter, settled = lighter)
        }
        if (!lighter) armSettle()
    }

    /** Idle after focus moves: drop elevation on the hero tile so the Dock is quiet (web html.settled). */
    private val settle = Runnable {
        if (grid != null || lifting != null) return@Runnable
        tiles.getOrNull(focusIndex)?.setFocusLook(hasFocus(), lift = false, animate = true, settled = true)
    }

    private fun armSettle() {
        mainHandler.removeCallbacks(settle)
        if (grid == null && lifting == null) mainHandler.postDelayed(settle, SETTLE_MS)
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        if (!gainFocus) mainHandler.removeCallbacks(settle)
        paint(true)
    }

    private fun focusTo(i: Int, dx: Int) {
        if (i == focusIndex || i !in tiles.indices) return
        val prev = focusIndex
        focusIndex = i
        // Only the leaving and arriving tiles animate — not the whole row.
        val on = grid == null && hasFocus()
        val anim = !lighter
        tiles.getOrNull(prev)?.setFocusLook(false, false, anim, settled = lighter)
        tiles[i].setFocusLook(on, on && tiles[i].key == lifting, anim, settled = lighter)
        if (!lighter) armSettle()
        tiles[i].nudge(dx, 0)
        runCatching { onFocus(focusedKey) }
    }

    // ---- keys ----

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        runCatching { onKey?.invoke() }
        return try { handle(e) || super.dispatchKeyEvent(e) } catch (t: Throwable) { false }
    }

    private fun isOk(k: Int) = k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER

    private fun handle(e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        if (grid != null) return false   // the grid has the keys; its own dispatch is the focused view's
        if (isOk(e.keyCode)) {
            if (down) { if (menu.isShowing) return menu.handle(e); okPress.down(e); return true }
            if (okPress.active) { if (okPress.up()) activate(); return true }
            return if (menu.isShowing) menu.handle(e) else true
        }
        if (menu.isShowing) return menu.handle(e)
        if (!down) return e.keyCode in HANDLED
        when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> { if (lifting != null) moveLift(-1) else focusTo(focusIndex - 1, -1); return true }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { if (lifting != null) moveLift(1) else focusTo(focusIndex + 1, 1); return true }
            KeyEvent.KEYCODE_DPAD_DOWN -> { if (lifting != null) liftBehindMore(); return true }
            KeyEvent.KEYCODE_DPAD_UP -> return true
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> { if (lifting != null) { bind(apps); return true } }
        }
        return false
    }

    private fun activate() {
        if (lifting != null) { dropLift(); return }
        val k = focusedKey
        when (k) {
            "" -> {}
            SETTINGS -> runCatching { onSettings?.invoke() }
            MORE -> openMore()
            else -> runCatching { onOpen(k) }
        }
    }

    private fun longOk() {
        val k = focusedKey
        if (lifting != null || k == "" || k == SETTINGS || k == MORE) return   // Settings and More stay put
        runCatching { onMenu(k) }
        val t = tiles[focusIndex]
        menu.show()
        val m = menu.wantedWidth()
        val left = (t.left + panel.left + t.width / 2 - m / 2).coerceIn(0, maxOf(0, width - m))
        // Anchored to the Dock's bottom, 2.25rem above the tiles: the Dock grows taller while the menu shows, so a
        // position worked out from the layout before it showed left a gap of ~11rem (B3).
        val lp = menu.layoutParams as LayoutParams
        lp.gravity = Gravity.BOTTOM or Gravity.START
        lp.leftMargin = left
        lp.bottomMargin = panel.height + (2.25f * u).toInt()
        menu.layoutParams = lp
        menu.translationY = 0f
    }

    private fun menuPicked(act: Act) {
        val pkg = focusedKey
        if (pkg == "" || pkg == SETTINGS || pkg == MORE) return
        when (act) {
            Act.MOVE -> { lifting = pkg; paint(true) }
            Act.HIDE -> hide(pkg)
            Act.INFO -> runCatching { onInfo?.invoke(pkg) }
            Act.UNINSTALL -> runCatching { onUninstall?.invoke(pkg) }
        }
    }

    // ---- arranging (app.js moveLift, dropLift, doAppMenu hide, startMove from More) ----

    private fun moveLift(dx: Int) {
        val p = lifting ?: return
        val i = all.indexOfFirst { it.pkg == p }
        val j = i + dx
        if (i < 0 || j < 0 || j >= line) return
        val t = all[i]; all[i] = all[j]; all[j] = t
        render()
    }

    /** Down while lifted: first in line behind More apps. */
    private fun liftBehindMore() {
        val p = lifting ?: return
        val i = all.indexOfFirst { it.pkg == p }
        if (i < 0 || i >= line) return
        val a = all.removeAt(i)
        all.add(line - 1, a)
        line -= 1
        lifting = null
        persist()
        focusIndex = minOf(i, line + 1)
        render()
    }

    private fun dropLift() {
        lifting = null
        persist()
        paint(true)
    }

    private fun persist() = DockPrefs.writeOrder(context, all.map { it.pkg }, line)

    internal fun hide(pkg: String) {
        val i = all.indexOfFirst { it.pkg == pkg }
        if (i < 0) return
        all.removeAt(i)
        if (i < line) line -= 1
        DockPrefs.hide(context, pkg)
        persist()
        render()
        grid?.rebind(all)
    }

    /** From More apps: the app goes to the end of the Dock; a full Dock sends its last app behind More apps (app.js startMove). */
    internal fun moveToDock(pkg: String) {
        val i = all.indexOfFirst { it.pkg == pkg }
        if (i < 0 || i < line) return
        val a = all.removeAt(i)
        if (line < maxDock) { all.add(line, a); line += 1 } else all.add(line - 1, a)
        persist()
        closeMore()
        focusIndex = all.take(line).indexOfFirst { it.pkg == pkg }.coerceAtLeast(0)
        render()
    }

    // ---- More apps ----

    private fun openMore() {
        val host = parent as? ViewGroup ?: return
        if (grid != null) return
        val g = AppGridView(
            context, u, cache, onOpen = { p -> runCatching { onOpen(p) } },
            onMenu = { p -> runCatching { onMenu(p) } }, onClose = { closeMore() },
        )
        g.onKey = { runCatching { onKey?.invoke() } }
        g.onAct = { act, pkg ->
            when (act) {
                Act.MOVE -> moveToDock(pkg)
                Act.HIDE -> hide(pkg)
                Act.INFO -> runCatching { onInfo?.invoke(pkg) }
                Act.UNINSTALL -> runCatching { onUninstall?.invoke(pkg) }
            }
        }
        grid = g
        g.rebind(all)
        host.addView(g, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        panel.visibility = View.INVISIBLE
        paint(false)
        g.requestFocus()
        runCatching { onMore?.invoke(true) }
    }

    /**
     * The Home key (HomeView.home): More apps and the menu close, an app being moved is put back, and the focus goes to
     * the first tile.
     */
    internal fun focusFirst() {
        if (menu.isShowing) menu.hide()
        closeMore()
        if (lifting != null) bind(apps)
        focusIndex = 0
        paint(false)
        runCatching { onFocus(focusedKey) }
    }

    internal fun closeMore() {
        val g = grid ?: return
        grid = null
        (g.parent as? ViewGroup)?.removeView(g)
        panel.visibility = View.VISIBLE
        paint(false)
        requestFocus()
        runCatching { onMore?.invoke(false) }
    }

    /** Settings / Home: close the hold-OK menu and drop a lift without rebuilding the Dock. */
    internal fun closeMenu() {
        if (menu.isShowing) menu.close()
        if (lifting != null) dropLift()
    }

    companion object {
        /** The Settings tile's package, as in the web. */
        const val SETTINGS = "com.android.tv.settings"
        /** [onFocus] key of the More tile. */
        const val MORE = "more"
        /** After this idle, elevation drops (web html.settled ≈ 6 s). */
        private const val SETTLE_MS = 6_000L
        private val HANDLED = setOf(
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_UP,
        )
    }
}
