package app.couchtv.launcher.home

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Top Shelf, as on an Apple TV (commit 579778e). When the Dock has rested on an app for [REST_MS], the newest show
 * that person was watching in that app fills the top of the screen: its picture, a dark scrim at the top behind the
 * title and at the bottom behind the cards, the title (up to 2 lines) and the app's name. Moving to another app keeps
 * the picture until that app's is ready; an app with no show, or leaving the Dock, ends it (leaving at once).
 *
 * HomeView calls [rest] on every Dock focus change (and [rest]`(null, ...)` when the focus leaves the Dock), and
 * puts this view above the background and below the cards. [show] is the immediate form (a show, or null to hide).
 */
class TopShelfView(
    c: Context,
    internal val u: Float = homeUnit(c),
    private val handler: Handler = Handler(Looper.getMainLooper()),
) : FrameLayout(c) {
    private val art = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val scrim = View(c).apply {
        // linear-gradient(to bottom, .62 0%, .18 38%, 0 55%) over linear-gradient(to top, .7 0%, 0 50%): the two summed
        background = TopShelfScrim()
    }
    private val title = TextView(c).apply {
        setTextColor(Color.WHITE)
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 3.25f * u)
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        setLineSpacing(0f, 1f)
        maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.END
        setShadowLayer(1.25f * u, 0f, 0.125f * u, Color.argb(89, 0, 0, 0))
    }
    private val sub = TextView(c).apply {
        setTextColor(Color.argb(204, 255, 255, 255))
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 1.8125f * u)
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    private val words = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        addView(title, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        addView(sub, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = (0.75f * u).toInt() })
    }
    /** Bumped by every show/hide: a picture that comes back for an older one is dropped. */
    private var generation = 0
    /** The show whose picture is in the view (tests, HomeView). */
    var artFor: String? = null
        private set
    private var pending: Runnable? = null
    private var pendingPkg: String? = null

    /** The show on screen, or null. */
    var current: ShowEntry? = null
        private set
    /** True while the picture and title are up (or fading in). */
    val showing: Boolean get() = current != null

    init {
        isClickable = false
        isFocusable = false
        alpha = 0f
        visibility = View.GONE
        addView(art, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(scrim, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        // the hero's place in the web's top-left: under the people, at the safe margin
        addView(words, LayoutParams((62f * u).toInt(), LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
            marginStart = (4f * u).toInt()
            topMargin = (9f * u).toInt()
        })
    }

    /**
     * The Dock's focus is on [pkg] (null: it left the Dock). The show comes after [REST_MS] without a change; leaving
     * hides at once. [shows] are the Keep watching cards (HomeData.watchNext).
     */
    fun rest(pkg: String?, shows: List<ShowEntry>) {
        if (pkg == null) { cancel(); hide(); return }
        if (pkg == pendingPkg && pending != null) return
        if (pkg == current?.pkg && pending == null) return
        cancel()
        pendingPkg = pkg
        val r = Runnable {
            pending = null; pendingPkg = null
            show(HomeData.topShelf(shows, pkg)?.takeIf { it.poster != null })
        }
        pending = r
        handler.postDelayed(r, REST_MS)
    }

    private fun cancel() {
        pending?.let { handler.removeCallbacks(it) }
        pending = null; pendingPkg = null
    }

    /** Shows [e] now (its picture first, then fades in), or hides when null. */
    fun show(e: ShowEntry?) {
        if (e == null) { hide(); return }
        val same = current?.id == e.id
        current = e
        title.text = e.title
        sub.text = runCatching {
            context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(e.pkg, 0)).toString()
        }.getOrDefault("")
        sub.visibility = if (sub.text.isEmpty()) View.GONE else View.VISIBLE
        visibility = View.VISIBLE
        if (!same) {
            val url = e.poster
            val g = ++generation
            if (url != null) Posters.load(context, url, 1920, cache = false, onTop = true, live = { g == generation && current?.id == e.id }) { b ->
                if (b != null) { art.setImageBitmap(b); artFor = e.id }
            }
        }
        animate().cancel()
        animate().alpha(1f).setDuration(400).start()
    }

    private fun hide() {
        if (current == null && visibility == View.GONE) return
        current = null
        generation++
        animate().cancel()
        animate().alpha(0f).setDuration(200).withEndAction { if (current == null) { visibility = View.GONE; art.setImageDrawable(null); artFor = null } }.start()
    }

    override fun onDetachedFromWindow() {
        cancel()
        super.onDetachedFromWindow()
    }

    companion object {
        /** 579778e used 650 ms; the native home rests 700 ms so running along the Dock never flashes a picture. */
        const val REST_MS = 700L
    }
}

/** The two scrims of app.css `.top-shelf .bg::after`, drawn as one: dark behind the title, dark behind the cards. */
internal class TopShelfScrim : android.graphics.drawable.Drawable() {
    private val top = android.graphics.Paint()
    private val bottom = android.graphics.Paint()

    override fun onBoundsChange(b: android.graphics.Rect) {
        val h = b.height().toFloat()
        top.shader = android.graphics.LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(Color.argb(158, 0, 0, 0), Color.argb(46, 0, 0, 0), Color.argb(0, 0, 0, 0)),
            floatArrayOf(0f, 0.38f, 0.55f), android.graphics.Shader.TileMode.CLAMP,
        )
        bottom.shader = android.graphics.LinearGradient(
            0f, h, 0f, 0f,
            intArrayOf(Color.argb(179, 0, 0, 0), Color.argb(0, 0, 0, 0)),
            floatArrayOf(0f, 0.5f), android.graphics.Shader.TileMode.CLAMP,
        )
    }

    override fun draw(canvas: android.graphics.Canvas) {
        canvas.drawRect(bounds, top)
        canvas.drawRect(bounds, bottom)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: android.graphics.ColorFilter?) {}
    @Suppress("OVERRIDE_DEPRECATION") override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
}
