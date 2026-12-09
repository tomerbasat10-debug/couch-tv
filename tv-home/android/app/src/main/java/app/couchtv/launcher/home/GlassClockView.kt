package app.couchtv.launcher.home

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import android.text.format.DateFormat
import android.view.View
import android.view.animation.PathInterpolator
import java.io.File
import app.couchtv.launcher.R
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Pure clock text, the same strings the web home builds in app.js clock(). */
object ClockText {
    /** 24h "02:08"; 12h "2:08" with no AM/PM (the web puts that in a small tag, the native home drops it). */
    fun format(now: Long, h24: Boolean, tz: TimeZone): String {
        val c = Calendar.getInstance(tz).apply { timeInMillis = now }
        val h = c.get(Calendar.HOUR_OF_DAY)
        val m = c.get(Calendar.MINUTE)
        val mm = (if (m < 10) "0" else "") + m
        return if (h24) (if (h < 10) "0" else "") + h + ":" + mm
        else ((h % 12).let { if (it == 0) 12 else it }).toString() + ":" + mm
    }

    /** Which characters of [new] must roll. Different lengths: all of them, as the web does. */
    fun changed(old: String, new: String): BooleanArray =
        BooleanArray(new.length) { old.length != new.length || old[it] != new[it] }

    /** "Saturday 5 December": weekday long, day numeric, month long, no comma, first letter upper case. */
    fun date(now: Long, language: String?, tz: TimeZone): String {
        val loc = if (language.isNullOrBlank()) Locale.getDefault() else Locale.forLanguageTag(language.replace('_', '-'))
        val pattern = try { DateFormat.getBestDateTimePattern(loc, "EEEEdMMMM") } catch (e: Throwable) { "EEEE d MMMM" }
        val f = SimpleDateFormat(pattern, loc).apply { timeZone = tz }
        val s = f.format(Date(now)).replace(",", "")
        return if (s.isEmpty()) s else s.substring(0, 1).uppercase(loc) + s.substring(1)
    }
}

// Inter Display 600 (res/font/inter_clock_600.ttf). Resources.getFont is API 26; below that the raw file is copied out.
private fun loadFace(c: Context): Typeface = try {
    if (android.os.Build.VERSION.SDK_INT >= 26) c.resources.getFont(R.font.inter_clock_600)
    else {
        val f = File(c.cacheDir, "inter_clock_600.ttf")
        if (!f.exists() || f.length() == 0L) c.resources.openRawResource(R.font.inter_clock_600).use { i -> f.outputStream().use { o -> i.copyTo(o) } }
        Typeface.createFromFile(f)
    }
} catch (e: Throwable) { Typeface.DEFAULT_BOLD }

/**
 * The home's clock, in one of two styles. Liquid Glass (the default; app.css .clock-liquid over a video): clear
 * glass digits the background shows through, a soft dark edge just outside the outline so they read on a bright
 * picture, a bright rim and a sheen from the top left. Frosted ("bright glass", ST.clock_style "frosted"): (app.css .gclock .fill/.rim/.sheen with .f-inter.f-clock, Lighter mode) drawn on a
 * on a Canvas. Both with Apple's soft roll for the digits that change. Draws to its own bounds; the parent sizes and places it.
 */
class GlassClockView(c: Context) : View(c) {
    private var h24 = true
    var tz: TimeZone = TimeZone.getDefault()
    private var text = ""
    private var oldText = ""
    private var mask = BooleanArray(0)
    private var progress = 1f
    private var anim: ValueAnimator? = null
    private var dim = false
    private var started = false
    private var tickPosted = false

    private val face: Typeface = loadFace(c)

    private fun paint(style: Paint.Style = Paint.Style.FILL) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = face; textAlign = Paint.Align.LEFT; this.style = style
    }
    private val fill = paint()
    private val rimFill = paint()
    private val rim = paint(Paint.Style.STROKE)
    private val sheen = paint()
    // Liquid Glass layers
    private val edge = paint(Paint.Style.STROKE)
    private val glass = paint()
    private val lqSheen = paint()
    private val lqRim = paint(Paint.Style.STROKE)

    /** Liquid Glass (true) or the frosted bright glass (false). */
    var liquid = true
        set(v) { if (field == v) return; field = v; applyColors(); invalidate() }
    private var baseline = 0f
    private val ease = PathInterpolator(0.2f, 0.8f, 0.2f, 1f)   // the web's cubic-bezier(0.2, 0.8, 0.2, 1)
    private var fillShader: Shader? = null
    private var sheenGeom: FloatArray? = null

    // ---- public ----

    fun setTime(now: Long, h24: Boolean) {
        this.h24 = h24
        started = true
        val next = ClockText.format(now, h24, tz)
        if (next == text) { scheduleTick(); return }
        endRoll()
        if (text.isEmpty() || width == 0) {
            text = next   // first time, or nothing on screen yet: change in place
            invalidate(); scheduleTick(); return
        }
        oldText = text; text = next; mask = ClockText.changed(oldText, text)
        startRoll()
        scheduleTick()
    }

    /** Night look (app.css near line 1200): fill brightness 0.72 more, rim and sheen white 184/255. */
    fun setDim(on: Boolean) {
        if (dim == on) return
        dim = on
        applyColors()
        invalidate()
    }

    internal fun isRolling() = anim != null
    internal fun rollingMask(): BooleanArray = mask.copyOf()
    internal fun finishRollForTest() { endRoll() }

    // ---- roll ----

    private fun startRoll() {
        setLayerType(LAYER_TYPE_HARDWARE, null)   // only while moving
        progress = 0f
        val a = ValueAnimator.ofFloat(0f, 1f)
        a.duration = 350
        a.interpolator = ease
        a.addUpdateListener { progress = it.animatedValue as Float; invalidate() }
        a.addListener(object : AnimatorListenerAdapter() {
            private var cancelled = false
            override fun onAnimationCancel(animation: Animator) { cancelled = true }
            override fun onAnimationEnd(animation: Animator) { if (!cancelled) endRoll() }
        })
        anim = a
        a.start()
    }

    private fun endRoll() {
        val a = anim
        anim = null
        a?.cancel()
        progress = 1f
        oldText = ""
        mask = BooleanArray(0)
        if (layerType != LAYER_TYPE_NONE) setLayerType(LAYER_TYPE_NONE, null)
        invalidate()
    }

    // ---- ticking: to the next minute boundary, only while attached and visible ----

    private val tick = Runnable {
        tickPosted = false
        if (started) setTime(System.currentTimeMillis(), h24)
    }

    private fun scheduleTick() {
        if (tickPosted || !started || !isAttachedToWindow || windowVisibility != VISIBLE || visibility != VISIBLE) return
        tickPosted = true
        postDelayed(tick, 60_000L - System.currentTimeMillis() % 60_000L + 20L)
    }

    private fun cancelTick() { removeCallbacks(tick); tickPosted = false }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (started) setTime(System.currentTimeMillis(), h24)   // catch up after being away
    }

    override fun onDetachedFromWindow() { cancelTick(); endRoll(); super.onDetachedFromWindow() }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) { if (started) setTime(System.currentTimeMillis(), h24) } else cancelTick()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility != VISIBLE) cancelTick()
        else if (started && isAttachedToWindow) setTime(System.currentTimeMillis(), h24)
    }

    // ---- drawing ----

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        // 30% of 1080 = 324 px tall is 400 px of Inter (the web's 25rem); digits are centred in the box
        val size = h * 1.23f
        for (p in listOf(fill, rimFill, rim, sheen, edge, glass, lqSheen, lqRim)) { p.textSize = size; p.letterSpacing = -0.05f }
        // the web's rem at 1080p is 16 px (html font-size: 100vw / 120 on 1920 px); the rim is 0.14rem
        val rem = w / 120f
        rim.strokeWidth = rem * 0.14f
        // .clock-liquid: edge -webkit-text-stroke 0.7rem blurred 0.3rem; rim 0.16rem
        edge.strokeWidth = rem * 0.8f
        edge.strokeJoin = Paint.Join.ROUND
        edge.maskFilter = BlurMaskFilter(rem * 0.45f, BlurMaskFilter.Blur.NORMAL)
        lqRim.strokeWidth = rem * 0.18f
        lqRim.strokeJoin = Paint.Join.ROUND
        val r = Rect()
        fill.getTextBounds("0", 0, 1, r)
        val capTop = h / 2f - (r.bottom - r.top) / 2f
        baseline = capTop - r.top
        // Glass fill: stands in for the scene's glass photo (background-clip text), brightness 1.35 / saturate 1.15
        // of a light image, as a vertical white to pale blue gradient; opacity 0.85 is the paint alpha.
        fillShader = LinearGradient(
            0f, capTop, 0f, baseline,
            intArrayOf(0xFFFFFFFF.toInt(), 0xFFE4ECF5.toInt()), null, Shader.TileMode.CLAMP,
        )
        // CSS 160deg gradient line across the box
        val a = Math.toRadians(160.0)
        val dx = sin(a).toFloat(); val dy = (-cos(a)).toFloat()
        val len = abs(w * dx) + abs(h * dy)
        val cx = w / 2f; val cy = h / 2f
        sheenGeom = floatArrayOf(cx - dx * len / 2, cy - dy * len / 2, cx + dx * len / 2, cy + dy * len / 2)
        glassTop = capTop; glassBottom = baseline
        val b = Math.toRadians(165.0)
        val ex = sin(b).toFloat(); val ey = (-cos(b)).toFloat()
        val elen = abs(w * ex) + abs(h * ey)
        lqGeom = floatArrayOf(cx - ex * elen / 2, cy - ey * elen / 2, cx + ex * elen / 2, cy + ey * elen / 2)
        applyColors()
    }

    private var glassTop = 0f
    private var glassBottom = 0f
    private var lqGeom: FloatArray? = null

    private fun applyColors() {
        // Liquid Glass; night: everything x0.8 (.clock-liquid.night brightness(0.8))
        val k = if (dim) 0.8f else 1f
        fun white(a: Float) = Color.argb((255 * a * k).toInt().coerceIn(0, 255), 255, 255, 255)
        edge.color = Color.argb(70, 0, 0, 0)   // 0.27: between .has-video's 0.22 and the light scenes' 0.3
        glass.shader = LinearGradient(0f, glassTop, 0f, glassBottom, white(0.26f), white(0.10f), Shader.TileMode.CLAMP)
        lqGeom?.let {
            lqSheen.shader = LinearGradient(
                it[0], it[1], it[2], it[3],
                intArrayOf(white(0.62f), white(0.08f), white(0f), white(0f), white(0.30f)),
                floatArrayOf(0f, 0.26f, 0.55f, 0.76f, 1f), Shader.TileMode.CLAMP,
            )
            // the rim catches the light at the top left and again, fainter, at the bottom right
            lqRim.shader = LinearGradient(
                it[0], it[1], it[2], it[3],
                intArrayOf(white(1f), white(0.62f), white(0.78f)),
                floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP,
            )
        }

        fill.shader = fillShader
        // night: one more brightness 0.72 on the fill (multiplies the colour); the 0.85 opacity stays
        fill.colorFilter = if (dim) PorterDuffColorFilter(Color.rgb(184, 184, 184), PorterDuff.Mode.MULTIPLY) else null
        fill.alpha = 217
        val white = if (dim) 184 else 255   // 255 x 0.72 = 184
        rimFill.color = Color.argb(15, white, white, white)   // 0.06
        rim.color = Color.argb(217, white, white, white)      // 0.85
        sheenGeom?.let {
            sheen.shader = LinearGradient(
                it[0], it[1], it[2], it[3],
                intArrayOf(
                    Color.argb(140, white, white, white), Color.argb(0, white, white, white),
                    Color.argb(0, white, white, white), Color.argb(56, white, white, white),
                ),
                floatArrayOf(0f, 0.38f, 0.70f, 1f), Shader.TileMode.CLAMP,
            )
        }
    }

    private fun positions(s: String): FloatArray {
        val xs = FloatArray(s.length + 1)
        for (i in s.indices) xs[i + 1] = xs[i] + fill.measureText(s, i, i + 1)
        val off = (width - xs[s.length]) / 2f
        for (i in xs.indices) xs[i] += off
        return xs
    }

    private fun glyph(canvas: Canvas, s: String, i: Int, x: Float, dy: Float, alpha: Float) {
        if (liquid) { liquidGlyph(canvas, s, i, x, dy, alpha); return }
        canvas.save()
        canvas.translate(0f, dy)
        val fa = fill.alpha; val ra = rimFill.alpha; val sa = rim.alpha; val ha = sheen.alpha
        if (alpha < 1f) {
            fill.alpha = (fa * alpha).toInt(); rimFill.alpha = (ra * alpha).toInt()
            rim.alpha = (sa * alpha).toInt(); sheen.alpha = (ha * alpha).toInt()
        }
        canvas.drawText(s, i, i + 1, x, baseline, fill)
        canvas.drawText(s, i, i + 1, x, baseline, sheen)
        canvas.drawText(s, i, i + 1, x, baseline, rimFill)
        canvas.drawText(s, i, i + 1, x, baseline, rim)
        fill.alpha = fa; rimFill.alpha = ra; rim.alpha = sa; sheen.alpha = ha
        canvas.restore()
    }

    private fun liquidGlyph(canvas: Canvas, s: String, i: Int, x: Float, dy: Float, alpha: Float) {
        canvas.save()
        canvas.translate(0f, dy)
        val layers = arrayOf(edge, glass, lqSheen, lqRim)
        val was = IntArray(layers.size) { layers[it].alpha }
        if (alpha < 1f) layers.forEachIndexed { n, p -> p.alpha = (was[n] * alpha).toInt() }
        for (p in layers) canvas.drawText(s, i, i + 1, x, baseline, p)
        layers.forEachIndexed { n, p -> p.alpha = was[n] }
        canvas.restore()
    }

    override fun onDraw(canvas: Canvas) {
        if (text.isEmpty() || width == 0) return
        val xs = positions(text)
        val rolling = anim != null && mask.size == text.length
        val rise = height * 0.38f
        val p = progress
        for (i in text.indices) {
            if (rolling && mask[i]) glyph(canvas, text, i, xs[i], rise * (1f - p), p)   // new one rises from below
            else glyph(canvas, text, i, xs[i], 0f, 1f)
        }
        if (rolling) {
            val ox = positions(oldText)
            for (i in oldText.indices) {
                if (oldText.length != text.length || mask[i]) glyph(canvas, oldText, i, ox[i], -rise * p, 1f - p)   // old lifts and fades
            }
        }
    }
}
