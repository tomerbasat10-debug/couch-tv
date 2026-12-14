package app.couchtv.launcher.home

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.couchtv.launcher.R

/**
 * The top bar of the native home: who is watching at the top left (none or one person: nothing; two: a pill switch;
 * three or more: a round head icon that opens a list), then the weather, the quick buttons and the "update available"
 * dot at the top right. All on Night glass. Left/Right walk the people and the buttons as one row; OK picks a person
 * ([onWho]; a person with kids mode also opens the web `kids` screen through [onOpenWeb]) or runs a button ([onQuick]).
 * Up/Down are left to the parent. [onKey] fires on every key so the background can noteKey().
 */
class TopBarView(
    c: Context,
    private val onWho: (String) -> Unit,
    private val onQuick: (Quick) -> Unit,
    private val onOpenWeb: (String) -> Unit,
    internal val u: Float = homeUnit(c),
) : FrameLayout(c) {
    var onKey: (() -> Unit)? = null

    private enum class Kind { PERSON, HEAD, QUICK }
    private class Entry(val kind: Kind, val key: String, val view: View, val look: (Boolean) -> Unit)

    private val left = FrameLayout(c).apply { clipChildren = false; layoutDirection = View.LAYOUT_DIRECTION_LTR }
    private val right = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        clipChildren = false
    }
    private val weatherBox = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        visibility = View.GONE
    }
    private val weatherIcon = ImageView(c)
    private val weatherText = TextView(c).apply {
        setTextColor(Color.argb(199, 255, 255, 255))
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 1.75f * u)
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        setShadowLayer(0.875f * u, 0f, 0.125f * u, Color.argb(140, 0, 0, 0))   // readable on a bright sky (V3)
    }
    private val quickRow = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        clipChildren = false
    }
    private val dot = View(c).apply {
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor("#ffb340")) }
        visibility = View.GONE
    }
    private val pop = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        // the settings card's dark glass: at 158 the date behind showed through the names (V2, walkthrough 11 Dec)
        background = glass(u, 2f * u, Color.argb(209, 28, 28, 34))
        val p = (0.625f * u).toInt()
        setPadding(p, p, p, p)
        visibility = View.GONE
    }

    private var entries: List<Entry> = emptyList()
    private var names: List<String> = emptyList()
    private var kids: Set<String> = emptySet()
    private var current: String? = null
    private var listRows: List<Pair<String, (Boolean) -> Unit>> = emptyList()
    private var lang: String? = null

    var focusIndex = 0
        private set
    /** The quick buttons showing, in order (after the can-it-run filter). */
    var quickButtons: List<Quick> = emptyList()
        private set
    /** The names in the people widget (empty when there is no switcher). */
    val peopleShown: List<String> get() = if (names.size >= 2) names else emptyList()
    val weatherShown: Boolean get() = weatherBox.visibility == View.VISIBLE
    val updateDotShown: Boolean get() = dot.visibility == View.VISIBLE
    /** The head icon's list is open. */
    var listOpen = false
        private set
    var listIndex = 0
        private set

    init {
        clipChildren = false
        clipToPadding = false
        isFocusable = true
        isFocusableInTouchMode = true
        right.addView(weatherBox, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = (2f * u).toInt() })
        weatherBox.addView(weatherIcon, LinearLayout.LayoutParams((2.25f * u).toInt(), (2.25f * u).toInt()).apply { marginEnd = (0.625f * u).toInt() })
        weatherBox.addView(weatherText, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        // who is watching sits on the right, before the quick buttons: on the left it covered the corner clock (V1,
        // walkthrough 11 Dec; Tomer chose this place from mock-ups)
        right.addView(left, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = (0.75f * u).toInt() })
        right.addView(quickRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        addView(right, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END))
        addView(dot, LayoutParams((1f * u).toInt(), (1f * u).toInt(), Gravity.TOP or Gravity.END))
        addView(pop, LayoutParams((24f * u).toInt(), LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply { topMargin = (6.5f * u).toInt() })
    }

    /** Where HomeView puts the bar: across the top, at the web's safe margins. */
    fun placement(): LayoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.TOP)
        .apply { marginStart = (4f * u).toInt(); marginEnd = (4f * u).toInt(); topMargin = (2f * u).toInt() }

    /**
     * Shows the bar. [people] and [who] are HomeSettings.people / who; [kidsPeople] are the people with kids mode set
     * (choosing one opens the web kids screen). [quick] is HomeSettings.quick: only the buttons that can run here show,
     * [canInputs] (the TV has an input screen) and [canScreensaver] (MainActivity.canStartScreensaver) gate two of them.
     * [weather] and [place] draw the temperature, its glyph and the town; [updateDot] is the Updater's "available" flag.
     */
    fun bind(
        people: List<String>,
        who: String?,
        quick: List<Quick>,
        weather: Now?,
        place: Place?,
        updateDot: Boolean,
        kidsPeople: Set<String> = emptySet(),
        canInputs: Boolean = true,
        canScreensaver: Boolean = false,
        fahrenheit: Boolean = false,
        lang: String? = null,
    ) {
        last = Args(people, who, quick, weather, place, updateDot, kidsPeople, canInputs, canScreensaver, fahrenheit, lang)
        render(last!!)
    }

    private class Args(
        val people: List<String>, val who: String?, val quick: List<Quick>, val weather: Now?, val place: Place?, val updateDot: Boolean,
        val kidsPeople: Set<String>, val canInputs: Boolean, val canScreensaver: Boolean, val fahrenheit: Boolean, val lang: String?,
    )
    private var last: Args? = null

    private fun render(a: Args) {
        val people = a.people; val who = a.who; val quick = a.quick; val weather = a.weather; val place = a.place
        val updateDot = a.updateDot; val kidsPeople = a.kidsPeople; val canInputs = a.canInputs
        val canScreensaver = a.canScreensaver; val fahrenheit = a.fahrenheit; val lang = a.lang
        runCatching {
            this.lang = lang
            val txt = localized(context, lang)
            val keepName = if (pop.visibility == View.VISIBLE) names.getOrNull(listIndex) else null
            names = people.distinct()
            kids = kidsPeople
            current = who?.takeIf { it in names } ?: names.firstOrNull()
            quickButtons = quick.filter {
                when (it) {
                    Quick.SLEEP, Quick.SCREEN_OFF -> true
                    Quick.INPUTS -> canInputs
                    Quick.SCREENSAVER -> canScreensaver
                }
            }.distinct()

            // Weather/update-dot refreshes must not dump people-list focus; keep the prior entry when still present.
            val keepKey = entries.getOrNull(focusIndex)?.let { it.kind to it.key }
            val listOpen = pop.visibility == View.VISIBLE

            val list = ArrayList<Entry>()
            left.removeAllViews()
            pop.removeAllViews()
            listRows = emptyList()
            when {
                names.size == 2 -> list += pill(names, txt)
                names.size >= 3 -> list += head(txt)
            }
            quickRow.removeAllViews()
            for (q in quickButtons) {
                val e = quickEntry(q, txt)
                list += e
                quickRow.addView(e.view, LinearLayout.LayoutParams((5.5f * u).toInt(), (5.5f * u).toInt()).apply { if (quickRow.childCount > 0) marginStart = (0.75f * u).toInt() })
            }
            entries = list
            val restored = keepKey?.let { (k, key) -> list.indexOfFirst { it.kind == k && it.key == key } }?.takeIf { it >= 0 }
            focusIndex = restored
                ?: list.indexOfFirst { it.kind == Kind.PERSON && it.key == current }.takeIf { it >= 0 }
                ?: 0
            if (!listOpen || listRows.isEmpty()) closeList()
            else listIndex = keepName?.let { n -> names.indexOf(n).takeIf { it in listRows.indices } } ?: listIndex.coerceIn(0, listRows.size - 1)

            weatherBox.visibility = if (weather == null) View.GONE else View.VISIBLE
            if (weather != null) {
                val tz = place?.tz ?: "auto"
                weatherIcon.setImageResource(WeatherGlyph.res(weather.code, WeatherGlyph.isDay(weather.at, tz)))
                val t = if (fahrenheit) Math.round(weather.tempC * 9f / 5f + 32f) else weather.tempC
                weatherText.text = listOfNotNull("$t°", place?.name?.takeIf { it.isNotEmpty() }).joinToString("  ·  ")
            }
            dot.visibility = if (updateDot) View.VISIBLE else View.GONE
            dot.contentDescription = txt.getString(R.string.top_update)
            if (updateDot) {
                (dot.layoutParams as LayoutParams).let { it.topMargin = (-0.25f * u).toInt(); it.marginEnd = (-0.25f * u).toInt() }
            }
            paint(false)
        }
    }

    // ---------------- the people ----------------

    private fun ring(on: Boolean) = if (on) (0.1875f * u).toInt().coerceAtLeast(1) else 0

    private fun pill(who: List<String>, txt: Context): List<Entry> {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            val p = (0.375f * u).toInt()
            setPadding(p, p, p, p)
            background = glass(u, 2f * u)
        }
        val out = ArrayList<Entry>()
        for ((i, n) in who.withIndex()) {
            val tv = TextView(context).apply {
                text = n
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 1.4375f * u)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                gravity = Gravity.CENTER
                setPadding((1.25f * u).toInt(), 0, (1.25f * u).toInt(), 0)
                maxLines = 1
            }
            box.addView(tv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, (2.25f * u).toInt()).apply { if (i > 0) marginStart = (0.5f * u).toInt() })
            out += Entry(Kind.PERSON, n, tv) { focused ->
                val selected = n == current
                tv.setTextColor(if (selected) Color.parseColor("#111111") else if (focused) Color.WHITE else Color.argb(199, 255, 255, 255))
                tv.background = GradientDrawable().apply {
                    cornerRadius = 1.5f * u
                    setColor(if (selected) Color.WHITE else if (focused) Color.argb(41, 255, 255, 255) else Color.TRANSPARENT)
                    if (focused && !selected) setStroke(ring(true), Color.WHITE)
                }
                tv.animate().cancel()
                tv.scaleX = if (focused) 1.08f else 1f; tv.scaleY = tv.scaleX
            }
        }
        left.addView(box, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        return out
    }

    private val palette = intArrayOf(0xffff9f0a.toInt(), 0xff30b350.toInt(), 0xff0a84ff.toInt(), 0xffbf5af2.toInt(), 0xffff375f.toInt(), 0xff00a5a8.toInt(), 0xff5e5ce6.toInt(), 0xffac8e68.toInt())

    private fun avatar(name: String, index: Int, size: Float, text: Float): TextView = TextView(context).apply {
        this.text = name.trim().take(1).uppercase()
        setTextColor(Color.WHITE)
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, text * u)
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        gravity = Gravity.CENTER
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(palette[index % palette.size]) }
        layoutParams = LinearLayout.LayoutParams((size * u).toInt(), (size * u).toInt())
    }

    private fun head(txt: Context): List<Entry> {
        val idx = names.indexOf(current).coerceAtLeast(0)
        val box = FrameLayout(context).apply {
            val p = (0.375f * u).toInt()
            setPadding(p, p, p, p)
            background = glass(u, 3.5f * u)
            addView(avatar(current ?: "", idx, 4.75f, 2.125f))
            contentDescription = txt.getString(R.string.top_who)
        }
        left.addView(box, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        // the list the head opens
        val rows = ArrayList<Pair<String, (Boolean) -> Unit>>()
        for ((i, n) in names.withIndex()) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((0.5f * u).toInt(), (0.5f * u).toInt(), (1.25f * u).toInt(), (0.5f * u).toInt())
                addView(avatar(n, i, 3f, 1.375f))
                addView(TextView(context).apply {
                    text = n
                    setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 1.6875f * u)
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    tag = "name"
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = (1f * u).toInt() })
            }
            pop.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { if (i > 0) topMargin = (0.25f * u).toInt() })
            rows += n to { focused: Boolean ->
                row.background = GradientDrawable().apply { cornerRadius = 1.5f * u; setColor(if (focused) Color.WHITE else Color.TRANSPARENT) }
                (row.findViewWithTag<TextView>("name")).setTextColor(if (focused) Color.parseColor("#111111") else Color.argb(224, 255, 255, 255))
            }
        }
        listRows = rows
        return listOf(Entry(Kind.HEAD, "head", box) { focused ->
            box.animate().cancel()
            box.scaleX = if (focused) 1.08f else 1f; box.scaleY = box.scaleX
            box.foreground = if (focused) GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.TRANSPARENT); setStroke(ring(true), Color.WHITE) } else null
        })
    }

    // ---------------- the quick buttons ----------------

    private fun quickEntry(q: Quick, txt: Context): Entry {
        val (icon, label) = when (q) {
            Quick.SLEEP -> R.drawable.ic_q_sleep to R.string.q_sleep
            Quick.INPUTS -> R.drawable.ic_q_input to R.string.q_input
            Quick.SCREENSAVER -> R.drawable.ic_q_screensaver to R.string.q_screensaver
            Quick.SCREEN_OFF -> R.drawable.ic_q_screen_off to R.string.q_screen_off
        }
        val img = ImageView(context).apply { setImageResource(icon); scaleType = ImageView.ScaleType.FIT_CENTER }
        val btn = FrameLayout(context).apply {
            contentDescription = txt.getString(label)
            background = glass(u, 2.75f * u)
            addView(img, LayoutParams((2.25f * u).toInt(), (2.25f * u).toInt(), Gravity.CENTER))
        }
        return Entry(Kind.QUICK, q.name, btn) { focused ->
            btn.background = glass(u, 2.75f * u, if (focused) Color.WHITE else Color.argb(82, 30, 20, 28))
            img.setColorFilter(if (focused) Color.parseColor("#111111") else Color.WHITE)
            btn.animate().cancel()
            btn.scaleX = if (focused) 1.08f else 1f; btn.scaleY = btn.scaleX
        }
    }

    // ---------------- focus and keys ----------------

    private fun paint(animate: Boolean) {
        val on = hasFocus() && !listOpen
        entries.forEachIndexed { i, e -> e.look(on && i == focusIndex) }
        val rowOn = hasFocus() && listOpen
        listRows.forEachIndexed { i, r -> r.second(rowOn && i == listIndex) }
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        if (!gainFocus) closeList()
        paint(true)
    }

    private fun openList() {
        if (listRows.isEmpty()) return
        listOpen = true
        listIndex = names.indexOf(current).coerceAtLeast(0)
        pop.visibility = View.VISIBLE
        paint(false)
    }

    private fun closeList() {
        listOpen = false
        pop.visibility = View.GONE
        paint(false)
    }

    /** Chooses [name]: remembered through [onWho]; a kids-mode person also opens the web kids screen. */
    internal fun pick(name: String) {
        current = name
        runCatching { onWho(name) }
        if (name in kids) runCatching { onOpenWeb("kids") }
        // redraw the pill / head for the new person, keeping the focus where it is
        val keep = focusIndex
        last?.let { render(Args(it.people, name, it.quick, it.weather, it.place, it.updateDot, it.kidsPeople, it.canInputs, it.canScreensaver, it.fahrenheit, it.lang)) }
        focusIndex = keep.coerceIn(0, maxOf(0, entries.size - 1))
        paint(false)
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        runCatching { onKey?.invoke() }
        return try { handle(e) || super.dispatchKeyEvent(e) } catch (t: Throwable) { false }
    }

    private fun isOk(k: Int) = k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER

    private fun handle(e: KeyEvent): Boolean {
        if (entries.isEmpty()) return false
        val down = e.action == KeyEvent.ACTION_DOWN
        val k = e.keyCode
        if (listOpen) {
            if (!down) return true
            when {
                k == KeyEvent.KEYCODE_DPAD_UP -> listIndex = (listIndex - 1).coerceAtLeast(0)
                k == KeyEvent.KEYCODE_DPAD_DOWN -> listIndex = (listIndex + 1).coerceAtMost(listRows.size - 1)
                isOk(k) -> { val n = names.getOrNull(listIndex); closeList(); if (n != null) pick(n); return true }
                k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_ESCAPE -> closeList()
                k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT -> {}
                else -> return false
            }
            paint(false)
            return true
        }
        if (isOk(k)) {
            if (down && e.repeatCount == 0) activate()
            return true
        }
        if (!down) return k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT
        return when (k) {
            KeyEvent.KEYCODE_DPAD_LEFT -> { focusTo(focusIndex - 1); true }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { focusTo(focusIndex + 1); true }
            else -> false
        }
    }

    private fun focusTo(i: Int) {
        val n = i.coerceIn(0, entries.size - 1)
        if (n == focusIndex) return
        focusIndex = n
        paint(true)
    }

    private fun activate() {
        val e = entries.getOrNull(focusIndex) ?: return
        when (e.kind) {
            Kind.PERSON -> pick(e.key)
            Kind.HEAD -> openList()
            Kind.QUICK -> runCatching { onQuick(Quick.valueOf(e.key)) }
        }
    }
}
