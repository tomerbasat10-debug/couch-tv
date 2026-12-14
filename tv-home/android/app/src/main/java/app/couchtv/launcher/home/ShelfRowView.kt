package app.couchtv.launcher.home

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** The thin progress bar under a card's title (the web's .nbar): a pale track and a white fill. */
internal class ShelfBar(c: Context, val fraction: Float) : View(c) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(canvas: Canvas) {
        val r = height / 2f
        paint.color = Color.argb(64, 255, 255, 255)
        canvas.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), r, r, paint)
        paint.color = Color.WHITE
        canvas.drawRoundRect(RectF(0f, 0f, width * fraction, height.toFloat()), r, r, paint)
    }
}

/** One Night glass card of Keep watching (the web's .ncard): picture left, app name, title and a progress bar. */
internal class ShowCard(c: Context, private val u: Float, val show: ShowEntry, appLabel: String) : FrameLayout(c) {
    private val ringOn = GradientDrawable().apply {
        setColor(Color.TRANSPARENT)
        cornerRadius = 1.875f * u
        setStroke((0.1875f * u).toInt().coerceAtLeast(1), Color.WHITE)
    }
    private val thumb = ImageView(c).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = GradientDrawable().apply { setColor(Color.argb(20, 255, 255, 255)); cornerRadius = 1f * u }
        clipToOutline = true
        outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(v: View, o: android.graphics.Outline) = o.setRoundRect(0, 0, v.width, v.height, 1f * u)
        }
    }
    var picture = false
        private set
    var hasBar = false
        private set

    init {
        background = glass(u, 1.875f * u)
        val pad = (1f * u).toInt()
        val row = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setPadding(pad, pad, pad, pad)
        }
        row.addView(thumb, LinearLayout.LayoutParams((10.5f * u).toInt(), (5.9375f * u).toInt()))
        val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        fun label(s: String, px: Float, bold: Boolean, alpha: Int, lines: Int) = TextView(c).apply {
            text = s
            setTextColor(Color.argb(alpha, 255, 255, 255))
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px * u)
            typeface = Typeface.create("sans-serif-medium", if (bold) Typeface.BOLD else Typeface.NORMAL)
            maxLines = lines
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        col.addView(label(appLabel.uppercase(), 1.1875f, false, 148, 1))
        col.addView(label(show.title, 1.8125f, true, 255, 2).apply { setPadding(0, (0.375f * u).toInt(), 0, 0) })
        show.progress?.takeIf { it > 0f }?.let { p ->
            hasBar = true
            col.addView(
                ShelfBar(c, p.coerceIn(0f, 1f)),
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (0.3125f * u).toInt().coerceAtLeast(2)).apply { topMargin = (0.625f * u).toInt() },
            )
        }
        row.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = (1.25f * u).toInt() })
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    fun setPicture(b: android.graphics.Bitmap?) {
        if (b != null) { thumb.setImageBitmap(b); picture = true }
    }

    fun setFocusLook(on: Boolean, animate: Boolean = true) {
        foreground = if (on) ringOn else null
        elevation = if (on) 2f else 0f
        val s = if (on) 1.05f else 1f
        animate().cancel()
        if (!animate) { scaleX = s; scaleY = s; return }
        animate().scaleX(s).scaleY(s).setDuration(240).start()
    }
}

/**
 * Keep watching on the native home: a row of glass cards. Left/Right move, OK calls [onOpen] with the show's id
 * (the caller maps it to MainActivity.openWatchNextItem), holding OK calls [onDismiss] (dismissWatchNextItem) and the
 * card leaves the row. An empty list hides the row. [onKey] fires on every key so the background can noteKey().
 */
class ShelfRowView(
    c: Context,
    private val onOpen: (String) -> Unit,
    private val onDismiss: (String) -> Unit,
    internal val u: Float = homeUnit(c),
) : FrameLayout(c) {
    var onKey: (() -> Unit)? = null
    /** The focus moved to another card. */
    var onFocusShow: ((ShowEntry) -> Unit)? = null

    private val scroll = HorizontalScrollView(c).apply {
        isHorizontalScrollBarEnabled = false
        isFocusable = false
        isFocusableInTouchMode = false
        clipChildren = false
        clipToPadding = false
        overScrollMode = View.OVER_SCROLL_NEVER
        val p = (1f * u).toInt()
        setPadding(0, p, 0, p)
    }
    private val track = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        clipChildren = false
        clipToPadding = false
        showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        dividerDrawable = GradientDrawable().apply { setSize((1.5f * u).toInt(), 1) }
    }
    private val okPress = OkPress { longOk() }
    private var cards: List<ShowCard> = emptyList()
    private var list: List<ShowEntry> = emptyList()

    var focusIndex = 0
        private set
    val shows: List<ShowEntry> get() = list
    internal val cardViews: List<ShowCard> get() = cards

    init {
        clipChildren = false
        clipToPadding = false
        isFocusable = true
        isFocusableInTouchMode = true
        scroll.addView(track, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        visibility = View.GONE
    }

    private fun appLabel(pkg: String): String = runCatching {
        context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault("")

    fun bind(shows: List<ShowEntry>) {
        list = shows
        focusIndex = focusIndex.coerceIn(0, maxOf(0, shows.size - 1))
        track.removeAllViews()
        cards = shows.map { s ->
            ShowCard(context, u, s, appLabel(s.pkg)).also { card ->
                track.addView(card, LinearLayout.LayoutParams((32.5f * u).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT))
                s.poster?.let { url -> Posters.load(context, url, 512) { b -> if (card.parent != null) card.setPicture(b) } }
            }
        }
        visibility = if (shows.isEmpty()) View.GONE else View.VISIBLE
        paint(false)
    }

    private fun paint(animate: Boolean) {
        cards.forEachIndexed { i, c -> c.setFocusLook(i == focusIndex && hasFocus(), animate) }
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        paint(true)
        if (gainFocus) cards.getOrNull(focusIndex)?.let { reveal(it) }
    }

    private fun reveal(card: View) {
        scroll.post { scroll.smoothScrollTo((card.left - (2f * u).toInt()).coerceAtLeast(0), 0) }
    }

    private fun focusTo(i: Int) {
        if (cards.isEmpty()) return
        val n = i.coerceIn(0, cards.size - 1)
        if (n == focusIndex) return
        focusIndex = n
        paint(true)
        reveal(cards[n])
        runCatching { onFocusShow?.invoke(list[n]) }
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        runCatching { onKey?.invoke() }
        return try { handle(e) || super.dispatchKeyEvent(e) } catch (t: Throwable) { false }
    }

    private fun isOk(k: Int) = k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER

    private fun handle(e: KeyEvent): Boolean {
        if (list.isEmpty()) return false
        val down = e.action == KeyEvent.ACTION_DOWN
        if (isOk(e.keyCode)) {
            if (down) { okPress.down(e); return true }
            if (okPress.active) { if (okPress.up()) list.getOrNull(focusIndex)?.let { runCatching { onOpen(it.id) } }; return true }
            return true
        }
        if (!down) return e.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || e.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
        return when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> { focusTo(focusIndex - 1); true }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { focusTo(focusIndex + 1); true }
            else -> false
        }
    }

    private fun longOk() {
        val s = list.getOrNull(focusIndex) ?: return
        runCatching { onDismiss(s.id) }
        bind(list.filter { it.id != s.id })
        list.getOrNull(focusIndex)?.let { runCatching { onFocusShow?.invoke(it) } }
    }
}
