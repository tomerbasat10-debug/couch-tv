package app.couchtv.launcher.home

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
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

/** The screensaver clock's colour: the picture's hue, very pale (as a phone tints its Lock Screen clock). */
object ClockTint {
    /** [avg]: the picture's average colour, or null for none (white). */
    fun from(avg: Int?): Int {
        if (avg == null) return Color.WHITE
        val hsv = FloatArray(3)
        Color.colorToHSV(avg, hsv)
        hsv[1] = (hsv[1] * 0.45f).coerceAtMost(0.16f)
        hsv[2] = 0.98f
        return Color.HSVToColor(hsv)
    }
}

// Inter Display 600 (res/font/inter_clock_600.ttf). Resources.getFont is API 26; below that the raw file is copied out.
internal fun clockFace(c: Context): Typeface = try {
    if (android.os.Build.VERSION.SDK_INT >= 26) c.resources.getFont(R.font.inter_clock_600)
    else {
        val f = File(c.cacheDir, "inter_clock_600.ttf")
        if (!f.exists() || f.length() == 0L) c.resources.openRawResource(R.font.inter_clock_600).use { i -> f.outputStream().use { o -> i.copyTo(o) } }
        Typeface.createFromFile(f)
    }
} catch (e: Throwable) { Typeface.DEFAULT_BOLD }

/**
 * The screensaver's big clock (a phone Lock Screen's tall clock): heavy digits drawn [TALL] times taller than the
 * font, in a pale [tint], with a soft shadow, and Apple's soft roll for the digits that change. Draws to its own
 * bounds, centred; the parent sizes and places it.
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

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = clockFace(c); textAlign = Paint.Align.LEFT; letterSpacing = -0.04f }
    private var baseline = 0f
    private val ease = PathInterpolator(0.2f, 0.8f, 0.2f, 1f)   // the web's cubic-bezier(0.2, 0.8, 0.2, 1)

    /** The digits' colour ([ClockTint.from] the picture); white until told. */
    var tint: Int = Color.WHITE
        set(v) { if (field == v) return; field = v; applyColors(); invalidate() }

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

    /** Night: the digits x0.8, as the rest of the home dims. */
    fun setDim(on: Boolean) {
        if (dim == on) return
        dim = on
        applyColors()
        invalidate()
    }

    internal fun isRolling() = anim != null
    internal fun rollingMask(): BooleanArray = mask.copyOf()
    internal fun finishRollForTest() { endRoll() }
    internal fun colourForTest() = fill.color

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
        // the digits' cap height times TALL fills 92% of the box
        val r = Rect()
        fill.textSize = 100f
        fill.getTextBounds("0", 0, 1, r)
        val capPer100 = (r.bottom - r.top).toFloat().coerceAtLeast(1f)
        fill.textSize = 100f * (h * 0.92f / TALL) / capPer100
        fill.getTextBounds("0", 0, 1, r)
        val cap = (r.bottom - r.top).toFloat()
        // the baseline in the unscaled space, so the scaled digits sit in the middle of the box
        baseline = (h - cap * TALL) / 2f / TALL + cap
        fill.setShadowLayer(h * 0.03f / TALL, 0f, h * 0.012f / TALL, Color.argb(80, 0, 0, 0))
        applyColors()
    }

    private fun applyColors() {
        val k = if (dim) 0.8f else 1f
        val a = fill.alpha
        fill.color = Color.rgb((Color.red(tint) * k).toInt(), (Color.green(tint) * k).toInt(), (Color.blue(tint) * k).toInt())
        fill.alpha = a
    }

    private fun positions(s: String): FloatArray {
        val xs = FloatArray(s.length + 1)
        for (i in s.indices) xs[i + 1] = xs[i] + fill.measureText(s, i, i + 1)
        val off = (width - xs[s.length]) / 2f
        for (i in xs.indices) xs[i] += off
        return xs
    }

    private fun glyph(canvas: Canvas, s: String, i: Int, x: Float, dy: Float, alpha: Float) {
        val a = fill.alpha
        if (alpha < 1f) fill.alpha = (a * alpha).toInt()
        canvas.drawText(s, i, i + 1, x, baseline + dy, fill)
        fill.alpha = a
    }

    override fun onDraw(canvas: Canvas) {
        if (text.isEmpty() || width == 0) return
        canvas.save()
        canvas.scale(1f, TALL)
        val xs = positions(text)
        val rolling = anim != null && mask.size == text.length
        val rise = height / TALL * 0.38f
        val p = progress
        for (i in text.indices) {
            if (rolling && mask[i]) glyph(canvas, text, i, xs[i], rise * (1f - p), p)   // the new one rises from below
            else glyph(canvas, text, i, xs[i], 0f, 1f)
        }
        if (rolling) {
            val ox = positions(oldText)
            for (i in oldText.indices) {
                if (oldText.length != text.length || mask[i]) glyph(canvas, oldText, i, ox[i], -rise * p, 1f - p)   // the old one lifts and fades
            }
        }
        canvas.restore()
    }

    companion object {
        /** How much taller than the font the digits are drawn. */
        const val TALL = 1.45f
    }
}
