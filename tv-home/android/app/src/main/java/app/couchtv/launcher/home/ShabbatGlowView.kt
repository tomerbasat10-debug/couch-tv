package app.couchtv.launcher.home

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View

/**
 * The candlelight over the home on Shabbat: app.css `.shabbat-glow` as a still, translucent overlay (no filter on
 * the video). A warm glow from below, a soft gold glow at the top and a purple-to-brown wash down the screen.
 * Hidden unless CardsView's look is on. HomeView puts it right above BackgroundView.
 */
class ShabbatGlowView(c: Context) : View(c) {
    private val wash = Paint()
    private val bottom = Paint()
    private val top = Paint()
    private var kBottom = 1f
    private var kTop = 1f

    init {
        isClickable = false
        isFocusable = false
        visibility = GONE
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val wf = w.toFloat()
        val hf = h.toFloat()
        if (w <= 0 || h <= 0) return
        kBottom = (0.6f * hf) / (0.75f * wf)   // vertical squash of the circle to the ellipse
        kTop = (0.3f * hf) / (0.4f * wf)
        // linear-gradient(180deg, rgba(48,20,72,.34) 0%, rgba(84,36,10,.24) 55%, rgba(34,14,4,.48) 100%)
        wash.shader = LinearGradient(
            0f, 0f, 0f, hf,
            intArrayOf(Color.argb(87, 48, 20, 72), Color.argb(61, 84, 36, 10), Color.argb(122, 34, 14, 4)),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP,
        )
        // radial-gradient(ellipse 75% 60% at 50% 110%, rgba(255,168,64,.55), rgba(255,136,40,.18) 55%, transparent 78%)
        // drawn as a circle of the wide radius squashed to the ellipse by scaling the canvas
        bottom.shader = RadialGradient(
            wf * 0.5f, hf * 1.1f / kBottom, wf * 0.75f,
            intArrayOf(Color.argb(140, 255, 168, 64), Color.argb(46, 255, 136, 40), Color.argb(0, 255, 136, 40)),
            floatArrayOf(0f, 0.55f, 0.78f), Shader.TileMode.CLAMP,
        )
        // radial-gradient(ellipse 40% 30% at 50% 4%, rgba(255,200,120,.22), transparent 70%)
        top.shader = RadialGradient(
            wf * 0.5f, hf * 0.04f / kTop, wf * 0.4f,
            intArrayOf(Color.argb(56, 255, 200, 120), Color.argb(0, 255, 200, 120)),
            floatArrayOf(0f, 0.7f), Shader.TileMode.CLAMP,
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        canvas.drawRect(0f, 0f, w, h, wash)
        canvas.save()
        canvas.scale(1f, kBottom)
        canvas.drawRect(0f, 0f, w, h / kBottom, bottom)
        canvas.restore()
        canvas.save()
        canvas.scale(1f, kTop)
        canvas.drawRect(0f, 0f, w, h / kTop, top)
        canvas.restore()
    }
}
