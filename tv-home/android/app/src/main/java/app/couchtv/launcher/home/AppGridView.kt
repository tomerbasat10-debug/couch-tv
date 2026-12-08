package app.couchtv.launcher.home

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

/**
 * More apps: every shown app in the Dock's tile style, 12 to a row (the Night grid: 7rem tiles, 1.625rem between
 * them, 3rem between rows) on the same glass panel, scrolling by rows. Arrows move the focus, OK opens, holding OK
 * shows the app menu, Back closes ([onClose]). Added over the Dock's parent by [DockView]; never animates at rest.
 */
class AppGridView(
    c: Context,
    private val u: Float,
    private val cache: HomeCache,
    private val onOpen: (String) -> Unit,
    private val onMenu: (String) -> Unit,
    private val onClose: () -> Unit,
) : FrameLayout(c) {
    /** Called on every key (the background's noteKey()). */
    var onKey: (() -> Unit)? = null
    /** A menu item picked for a package: the Dock does the work (it owns the saved order and the hidden list). */
    var onAct: ((Act, String) -> Unit)? = null

    private val cols = 12
    private val rowsBox = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        clipChildren = false
        setPadding(0, (1.2f * u).toInt(), 0, (3.2f * u).toInt())
    }
    private val scroll = ScrollView(c).apply {
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        isFocusable = false
        clipChildren = false
        addView(rowsBox, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }
    private val panel = FrameLayout(c).apply {
        clipChildren = false
        val px = (1.75f * u).toInt()
        setPadding(px, 0, px, 0)
        background = GradientDrawable().apply {
            setColor(Color.argb(82, 30, 20, 28))
            cornerRadius = 2.875f * u
            setStroke(maxOf(1, (0.0625f * u).toInt()), Color.argb(41, 255, 210, 220))
        }
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }
    private val menu = AppMenu(c, u)
    private val okPress = OkPress { longOk() }
    private var entries: List<AppEntry> = emptyList()
    private var tiles: List<AppTile> = emptyList()

    var focusIndex = 0
        private set
    val focusedKey: String get() = entries.getOrNull(focusIndex)?.pkg ?: ""
    val menuShowing: Boolean get() = menu.isShowing
    internal val menuView: AppMenu get() = menu

    init {
        clipChildren = false
        isFocusable = true
        isFocusableInTouchMode = true
        val w = (cols * 7f * u + (cols - 1) * 1.625f * u + 3.5f * u).toInt()
        val h = (1.2f * u + 3 * 7f * u + 2 * 3f * u + 3.2f * u).toInt()
        addView(panel, LayoutParams(w, h, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = (2.875f * u).toInt() })
        addView(menu, LayoutParams(menu.wantedWidth(), LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START))
        menu.onPick = { act -> val p = focusedKey; if (p.isNotEmpty()) runCatching { onAct?.invoke(act, p) } }
    }

    /** All the apps, Dock first (HomeData.arrange's items). Keeps the focus on the same app when it can. */
    fun rebind(apps: List<AppEntry>) {
        val keep = focusedKey
        entries = apps
        focusIndex = apps.indexOfFirst { it.pkg == keep }.takeIf { it >= 0 } ?: focusIndex.coerceIn(0, maxOf(0, apps.size - 1))
        rowsBox.removeAllViews()
        val made = ArrayList<AppTile>()
        val gap = (1.625f * u).toInt()
        val rowGap = (3f * u).toInt()
        apps.chunked(cols).forEachIndexed { r, chunk ->
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false }
            chunk.forEachIndexed { i, a ->
                val t = AppTile(context, u, a.pkg, a.label, AppTile.Kind.APP)
                made.add(t)
                row.addView(t, LinearLayout.LayoutParams((7f * u).toInt(), (7f * u).toInt()).apply { if (i > 0) marginStart = gap })
                DockIcons.peek(a.pkg)?.let { t.setIcon(it) } ?: DockIcons.load(context, cache, a.pkg) { b -> t.setIcon(b) }
            }
            rowsBox.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { if (r > 0) topMargin = rowGap })
        }
        tiles = made
        paint(false)
    }

    private fun paint(animate: Boolean) {
        tiles.forEachIndexed { i, t -> t.setFocusLook(i == focusIndex, false, animate) }
        scrollToFocus()
    }

    private fun scrollToFocus() {
        val t = tiles.getOrNull(focusIndex) ?: return
        val row = t.parent as? View ?: return
        val top = row.top - (1.2f * u).toInt()
        val bottom = row.bottom + (3.2f * u).toInt()
        if (scroll.height <= 0) return
        if (top < scroll.scrollY) scroll.smoothScrollTo(0, maxOf(0, top))
        else if (bottom > scroll.scrollY + scroll.height) scroll.smoothScrollTo(0, bottom - scroll.height)
    }

    private fun focusTo(i: Int, dx: Int, dy: Int) {
        if (i == focusIndex || i !in tiles.indices) return
        focusIndex = i
        paint(true)
        tiles[i].nudge(dx, dy)
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        runCatching { onKey?.invoke() }
        return try { handle(e) } catch (t: Throwable) { true }
    }

    private fun isOk(k: Int) = k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER

    private fun handle(e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        if (isOk(e.keyCode)) {
            if (down) { if (menu.isShowing) return menu.handle(e); okPress.down(e); return true }
            if (okPress.active) { if (okPress.up()) focusedKey.takeIf { it.isNotEmpty() }?.let { runCatching { onOpen(it) } }; return true }
            return if (menu.isShowing) menu.handle(e) else true
        }
        if (menu.isShowing) return menu.handle(e)
        if (!down) return true
        when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> focusTo(focusIndex - 1, -1, 0)
            KeyEvent.KEYCODE_DPAD_RIGHT -> focusTo(focusIndex + 1, 1, 0)
            KeyEvent.KEYCODE_DPAD_UP -> focusTo(focusIndex - cols, 0, -1)
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                val n = focusIndex + cols
                // a short last row: Down from above it lands on its last app
                focusTo(if (n < tiles.size) n else if (focusIndex / cols < (tiles.size - 1) / cols) tiles.size - 1 else focusIndex, 0, 1)
            }
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> runCatching { onClose() }
        }
        return true
    }

    private fun longOk() {
        val p = focusedKey
        val t = tiles.getOrNull(focusIndex) ?: return
        if (p.isEmpty()) return
        runCatching { onMenu(p) }
        menu.show()
        var x = 0
        var y = 0
        var v: View = t
        while (v !== this) {
            x += v.left
            y += v.top
            val par = v.parent as? View ?: break
            x -= par.scrollX
            y -= par.scrollY
            v = par
        }
        val m = menu.wantedWidth()
        val lp = menu.layoutParams as LayoutParams
        lp.leftMargin = (x + t.width / 2 - m / 2).coerceIn(0, maxOf(0, width - m))
        val above = y - menu.wantedHeight() - (2.25f * u).toInt()
        lp.topMargin = if (above >= 0) above else y + t.height + (3.5f * u).toInt()
        menu.layoutParams = lp
    }
}
