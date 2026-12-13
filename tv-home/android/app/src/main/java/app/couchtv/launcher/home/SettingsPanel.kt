package app.couchtv.launcher.home

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.couchtv.launcher.R

/**
 * The native settings (spec 2026-12-11-native-settings-design.md, look "option 1"): a dark glass card on the right of
 * the home, which keeps playing behind it, over a scrim that fades in from that side. A root list of topics; OK opens
 * a topic's page or an option list in the same card, Back goes back a level and closes it from the root.
 *
 * A press acts on OK released after OK went down here (never the release of the OK that opened the panel), once
 * however long OK is held. Every key goes to [handle] while the panel shows.
 */
class SettingsPanel(c: Context, private val u: Float, private val model: () -> SettingsModel) : FrameLayout(c) {

    /** One level: the root (no topic, no list), a topic's page, or the option list [sub] opened from row [opener]. */
    private data class Screen(val topic: Topic? = null, val sub: String? = null, val opener: String? = null, var focus: String = "")

    private val stack = ArrayList<Screen>()
    private var rows: List<Row> = emptyList()
    private var index = 0
    private var armed = false

    var onClosed: (() -> Unit)? = null
    val isShowing: Boolean get() = visibility == View.VISIBLE

    private val scrim = View(c).apply {
        background = GradientDrawable(GradientDrawable.Orientation.RIGHT_LEFT, intArrayOf(Color.argb(140, 0, 0, 0), Color.argb(38, 0, 0, 0), Color.TRANSPARENT))
    }
    internal val card = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        // 92%: with no blur behind it, the Dock's tiles showed through at 82%
        background = glass(u, 2.75f * u, Color.argb(235, 28, 28, 34)).apply { setStroke(1, Color.argb(36, 255, 255, 255)) }
        setPadding((2.25f * u).toInt(), (3f * u).toInt(), (2.25f * u).toInt(), (2.5f * u).toInt())
        elevation = 1.5f * u
    }
    private val titleView = TextView(c).apply {
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_PX, 2.75f * u)
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        setPadding((1.25f * u).toInt(), 0, (1.25f * u).toInt(), (1.625f * u).toInt())
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    private val list = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false }
    private val scroll = ScrollView(c).apply {
        isVerticalScrollBarEnabled = false
        isFocusable = false
        clipChildren = false
        clipToPadding = false
        overScrollMode = View.OVER_SCROLL_NEVER
        setPadding(0, (0.5f * u).toInt(), 0, (0.5f * u).toInt())
        addView(list, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }
    private val hint = TextView(c).apply {
        setTextColor(Color.argb(140, 255, 255, 255))
        setTextSize(TypedValue.COMPLEX_UNIT_PX, 1.25f * u)
        setPadding((1.125f * u).toInt(), (1f * u).toInt(), (1.125f * u).toInt(), 0)
    }

    init {
        visibility = View.GONE
        isFocusable = true
        isFocusableInTouchMode = true
        layoutDirection = View.LAYOUT_DIRECTION_LTR   // the card stays on the right in every language
        clipChildren = false
        addView(scrim, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        card.addView(titleView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        card.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        card.addView(hint, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        val m = (2.5f * u).toInt()
        addView(card, LayoutParams((41.25f * u).toInt(), LayoutParams.MATCH_PARENT, Gravity.RIGHT or Gravity.TOP).apply { setMargins(m, m, m, m) })
    }

    // ---- for tests ----
    internal val title: String get() = titleView.text.toString()
    internal val rowIds: List<String> get() = rows.map { it.id }
    internal val focusedId: String get() = rows.getOrNull(index)?.id ?: ""
    internal fun rowView(id: String): View? = rows.indexOfFirst { it.id == id }.takeIf { it >= 0 }?.let { list.getChildAt(it) }

    /** Redraws Updates when a check started here finishes (Updater runs it on another thread). */
    private val updates: (String) -> Unit = { refreshIfShowing() }

    fun open() {
        stack.clear()
        stack.add(Screen())
        index = 0
        armed = false
        visibility = View.VISIBLE
        render(slide = 0)
        requestFocus()
        app.couchtv.launcher.Updater.nativeListener = updates
    }

    /** Rebuilds the card in place, keeping the focused row: the values may have changed while it was open. */
    fun refreshIfShowing() {
        if (visibility != View.VISIBLE || stack.isEmpty()) return
        rows.getOrNull(index)?.let { stack.last().focus = it.id }
        render(slide = 0)
    }

    fun close() {
        if (visibility == View.GONE) return
        visibility = View.GONE
        armed = false
        if (app.couchtv.launcher.Updater.nativeListener === updates) app.couchtv.launcher.Updater.nativeListener = null
        runCatching { onClosed?.invoke() }
    }

    fun handle(e: KeyEvent): Boolean {
        val k = e.keyCode
        val ok = k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER
        if (e.action == KeyEvent.ACTION_DOWN) {
            when {
                ok -> if (e.repeatCount == 0) armed = true
                k == KeyEvent.KEYCODE_DPAD_UP -> move(-1)
                k == KeyEvent.KEYCODE_DPAD_DOWN -> move(1)
                k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_ESCAPE -> back()
            }
        } else if (e.action == KeyEvent.ACTION_UP && ok && armed) {
            armed = false
            activate()
        }
        return true
    }

    private fun move(d: Int) {
        val n = (index + d).coerceIn(0, maxOf(0, rows.size - 1))
        if (n == index) return
        index = n
        paint()
        reveal()
    }

    private fun back() {
        if (stack.size <= 1) { close(); return }
        stack.removeAt(stack.size - 1)
        render(slide = -1)
    }

    private fun activate() {
        val row = rows.getOrNull(index) ?: return
        val here = stack.last()
        here.focus = row.id
        val m = model()
        val nav = runCatching { if (here.sub != null) m.pick(here.sub, row.id) else m.press(row.id) }.getOrDefault(Nav.Stay)
        when (nav) {
            Nav.Stay -> render(slide = 0)
            Nav.Close -> close()
            is Nav.Sub -> { stack.add(Screen(sub = nav.rowId, opener = row.id)); render(slide = 1) }
            is Nav.Page -> {
                // a pick that ends its list returns to the page that opened it; otherwise the page opens
                val at = stack.indexOfLast { it.topic == nav.topic && it.sub == null }
                if (at >= 0) { while (stack.size > at + 1) stack.removeAt(stack.size - 1); render(slide = -1) }
                else { stack.add(Screen(topic = nav.topic, opener = row.id)); render(slide = 1) }
            }
        }
    }

    private fun rowsOf(s: Screen, m: SettingsModel): List<Row> = when {
        s.sub != null -> m.sub(s.sub)
        s.topic != null -> m.page(s.topic)
        else -> m.root()
    }

    /** Rebuilds the card for the top screen (labels may have changed: a write, a new language). */
    private fun render(slide: Int) {
        val m = model()
        val here = stack.last()
        rows = runCatching { rowsOf(here, m) }.getOrDefault(emptyList())
        index = rows.indexOfFirst { it.id == here.focus }.takeIf { it >= 0 } ?: 0
        val text = localized(context, HomeSettings.read(context).language)
        val rtl = text.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        card.layoutDirection = if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        titleView.textDirection = View.TEXT_DIRECTION_LOCALE
        titleView.text = if (stack.size == 1) text.getString(R.string.set_title) else {
            val parent = stack[stack.size - 2]
            runCatching { rowsOf(parent, m).firstOrNull { it.id == here.opener }?.label }.getOrNull() ?: ""
        }
        hint.text = text.getString(R.string.set_hint)
        list.removeAllViews()
        rows.forEachIndexed { i, r -> list.addView(rowView(r, root = here.topic == null && here.sub == null, rtl = rtl), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (5.25f * u).toInt()).apply { if (i > 0) topMargin = (0.375f * u).toInt() }) }
        paint()
        if (slide != 0) {
            list.animate().cancel()
            list.alpha = 0f
            list.translationX = slide * 2f * u * (if (rtl) -1 else 1)
            list.animate().alpha(1f).translationX(0f).setDuration(150L).start()
        }
        scroll.scrollTo(0, 0)
        reveal()
    }

    private class Holder(val label: TextView, val value: TextView, val tails: List<ImageView>)

    private fun rowView(r: Row, root: Boolean, rtl: Boolean): View {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((1.375f * u).toInt(), 0, (1.375f * u).toInt(), 0)
        }
        if (root && r.topic != null) {
            val (icon, colour) = TOPIC_LOOK.getValue(r.topic)
            box.addView(ImageView(context).apply {
                setImageResource(icon)
                setColorFilter(Color.WHITE)
                val p = (0.75f * u).toInt(); setPadding(p, p, p, p)
                background = GradientDrawable().apply { setColor(colour); cornerRadius = 0.875f * u }
            }, LinearLayout.LayoutParams((3.25f * u).toInt(), (3.25f * u).toInt()).apply { marginEnd = (1.375f * u).toInt() })
        }
        val label = TextView(context).apply {
            text = r.label
            setTextSize(TypedValue.COMPLEX_UNIT_PX, (if (r.kind == Kind.INFO && r.value.isEmpty()) 1.5f else 1.875f) * u)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 2   // a long label ("Open Couch TV when the TV comes on") wraps instead of being cut
            setLineSpacing(0f, 0.92f)
            ellipsize = TextUtils.TruncateAt.END
            // absolute side, so "עברית" in an English list lines up with the rest (the text's own direction would
            // push it to the far edge)
            gravity = (if (rtl) Gravity.RIGHT else Gravity.LEFT) or Gravity.CENTER_VERTICAL
        }
        box.addView(label, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val value = TextView(context).apply {
            text = r.value
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 1.5f * u)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            visibility = if (r.value.isEmpty()) View.GONE else View.VISIBLE
        }
        box.addView(value, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = u.toInt() })
        val tails = ArrayList<ImageView>()
        val tail = when {
            r.kind == Kind.OPTION -> if (r.checked) R.drawable.ic_set_check else 0
            r.kind in setOf(Kind.TOPIC, Kind.CHOICE, Kind.CHECK, Kind.LINK) -> R.drawable.ic_set_chevron
            else -> 0
        }
        if (tail != 0) {
            val iv = ImageView(context).apply { setImageResource(tail) }
            tails += iv
            val sz = (if (r.kind == Kind.OPTION) 1.75f else 1.375f) * u
            box.addView(iv, LinearLayout.LayoutParams(sz.toInt(), sz.toInt()).apply { marginStart = (0.75f * u).toInt() })
        }
        box.tag = Holder(label, value, tails)
        return box
    }

    private fun paint() {
        for (i in 0 until list.childCount) {
            val v = list.getChildAt(i)
            val h = v.tag as? Holder ?: continue
            val on = i == index
            v.background = if (on) GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = 1.375f * u } else null
            val fg = if (on) Color.parseColor("#111111") else Color.WHITE
            h.label.setTextColor(fg)
            h.value.setTextColor(if (on) Color.argb(178, 17, 17, 17) else Color.argb(153, 255, 255, 255))
            h.tails.forEach { it.setColorFilter(if (on) Color.argb(140, 17, 17, 17) else Color.argb(128, 255, 255, 255)) }
            v.scaleX = if (on) 1.03f else 1f; v.scaleY = v.scaleX
            v.elevation = if (on) 0.5f * u else 0f
        }
    }

    /** Keeps the focused row in view. */
    private fun reveal() {
        val v = list.getChildAt(index) ?: return
        scroll.post {
            val top = v.top - (0.5f * u).toInt()
            val bottom = v.bottom + (0.5f * u).toInt()
            if (top < scroll.scrollY) scroll.smoothScrollTo(0, top)
            else if (bottom > scroll.scrollY + scroll.height) scroll.smoothScrollTo(0, bottom - scroll.height)
        }
    }

    companion object {
        /** Each topic's icon and its square's colour (option-1.png). */
        private val TOPIC_LOOK = mapOf(
            Topic.LOOK to (R.drawable.ic_set_look to Color.parseColor("#5e5ce6")),
            Topic.WEATHER to (R.drawable.ic_set_weather to Color.parseColor("#0a84ff")),
            Topic.APPS to (R.drawable.ic_set_apps to Color.parseColor("#30b350")),
            Topic.QUICK to (R.drawable.ic_set_quick to Color.parseColor("#bf5af2")),
            Topic.SHABBAT to (R.drawable.ic_set_shabbat to Color.parseColor("#ac8e68")),
            Topic.PEOPLE to (R.drawable.ic_set_people to Color.parseColor("#ff375f")),
            Topic.LANGUAGE to (R.drawable.ic_set_language to Color.parseColor("#00a5a8")),
            Topic.TV to (R.drawable.ic_set_tv to Color.parseColor("#636366")),
        )
    }
}
