package app.couchtv.launcher.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.SurfaceView
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import app.couchtv.launcher.R
import java.io.File
import java.util.TimeZone

/** What the still under (then over, until the video's first frame) the home shows. */
sealed class StillSource {
    data class Frame(val file: File) : StillSource()
    data class Silk(val res: Int) : StillSource()
}

/**
 * The home's full-screen background. Bottom to top: the aerial video (a SurfaceView), the still (the last
 * frame, else a silk scene), and the night dim; the home's foreground goes above this view. The still is
 * drawn at once on [show] and [resume], and fades out over 400 ms when the video's first frame is on screen,
 * so there is never a black screen: with nothing playable (offline, nothing cached) the still stays.
 */
class BackgroundView(c: Context) : FrameLayout(c) {
    internal val surface = SurfaceView(c)
    internal val still = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    internal val dim = View(c).apply {
        setBackgroundColor(Color.BLACK)
        alpha = DIM_ALPHA
        visibility = View.GONE
    }
    internal val player = AerialPlayer(c, surface)
    internal var stillSource: StillSource? = null
        private set

    private var settings: HomeSettings? = null
    private var paused = false

    /** The last decoded still and what it was decoded from (silk id, or last.jpg's path and mtime). */
    private class Decoded(val key: Any, val bmp: Bitmap)
    @Volatile private var decoded: Decoded? = null
    /** Bumped to cancel an in-flight fadeStill end-action (pause / cover). */
    private var fadeGen = 0

    init {
        setBackgroundColor(Color.BLACK)
        val full = { LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT) }
        addView(surface, full())
        addView(still, full())
        addView(dim, full())
        player.onFirstFrame = { fadeStill(); runCatching { onAerial?.invoke(player.currentLabel) } }
        player.onIdle = { stillBack(); runCatching { onAerial?.invoke(null) } }
        player.onCover = { frame -> cover(frame) }
    }

    /** The place of the aerial now on screen, each time one starts; null when none is (the still, or silk). */
    var onAerial: ((String?) -> Unit)? = null

    private val silk: Boolean get() = settings?.background == Background.SILK || !aerialsSupported()

    /**
     * The first frame of a cold start: the settings and the still only (one decode: the saved last frame, else a silk
     * scene), paused, so nothing streams until [resume]. Use instead of [pause] + [show], which decode it twice.
     */
    fun showStill(s: HomeSettings) {
        settings = s
        player.uhd = s.aerials4k
        paused = true
        surface.visibility = if (silk) View.GONE else View.VISIBLE
        drawStill()
    }

    /** Applies the settings: silk shows a silk still and never streams; aerials draw the still, then play. */
    fun show(s: HomeSettings) {
        val changed = settings?.background != s.background
        // Video quality changed: the aerial on screen is the other copy, so start again with the new one.
        val quality = settings != null && settings?.aerials4k != s.aerials4k
        settings = s
        player.uhd = s.aerials4k
        if (quality && !silk) player.release()
        // Over live video the still stays hidden: start() below does nothing then, so nothing would fade it out.
        if (changed || !player.showing) drawStill()
        if (silk) {
            player.release()
            surface.visibility = View.GONE
            // release() reports nothing: without this the last aerial's place stayed under the date until a restart
            if (changed) runCatching { onAerial?.invoke(null) }
        } else {
            surface.visibility = View.VISIBLE
            if (!paused) player.start()
        }
    }

    /**
     * An app is in front: stop and free the decoder (the last frame is saved first). The still for the return
     * is decoded now on the frame thread, after that save, so resume() does not decode on the main thread.
     */
    fun pause() {
        paused = true
        fadeGen++   // a fadeStill end-action must not wipe the still after we leave
        still.animate().cancel()
        player.release()
        val silkNow = silk
        runCatching { AerialPlayer.frameExecutor.execute { runCatching { bitmapFor(stillSource(silkNow)) } } }
    }

    /** Back home (a key was pressed): the still at once, then the video. */
    fun resume() {
        paused = false
        noteKey()
        if (!player.showing) drawStill()
        if (settings != null && !silk) player.start()
    }

    /** A key was pressed: aerials stream again (after 15 idle minutes only cached ones play). */
    fun noteKey(at: Long = System.currentTimeMillis()) {
        player.lastKey = at
    }

    /** The 28% black between the video and the foreground; the caller decides the hours (AerialPolicy.isNight). */
    fun setNightDim(on: Boolean) {
        dim.visibility = if (on) View.VISIBLE else View.GONE
    }

    override fun onDetachedFromWindow() {
        player.release()
        super.onDetachedFromWindow()
    }

    private fun today(): Int = AerialPolicy.localDay(System.currentTimeMillis(), TimeZone.getDefault()).toInt()

    private fun stillSource(silk: Boolean): StillSource = chooseStill(if (silk) null else player.lastFrame(), today())

    /** The still for [src]: the kept bitmap when its source is unchanged, else decoded now and kept. Any thread. */
    private fun bitmapFor(src: StillSource): Bitmap? {
        val key: Any = when (src) {
            is StillSource.Frame -> src.file.path to runCatching { src.file.lastModified() }.getOrDefault(0L)
            is StillSource.Silk -> src.res
        }
        decoded?.takeIf { it.key == key }?.let { return it.bmp }
        val b = decode(src) ?: return null
        decoded = Decoded(key, b)
        return b
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * Between aerials or on an error retry: [frame] is the end of the aerial just copied, shown as it is; without one,
     * the still, decoded off the main thread (a 1080p JPEG costs a visible stutter there). A queued fade is stopped
     * first so it cannot hide what covers.
     */
    private fun cover(frame: Bitmap?) {
        fadeGen++
        still.animate().cancel()
        if (paused || silk) { frame?.recycle(); return }
        if (frame != null) {
            decoded = null
            still.setImageBitmap(frame)
            still.alpha = 1f
            still.visibility = View.VISIBLE
            stillSource = player.lastFrame()?.let { StillSource.Frame(it) } ?: stillSource
            return
        }
        if (still.visibility == View.VISIBLE && still.alpha == 1f && still.drawable != null) return
        val silkNow = silk
        runCatching {
            AerialPlayer.frameExecutor.execute {
                runCatching { bitmapFor(stillSource(silkNow)) }
                mainHandler.post { if (!paused && !player.showing) drawStill() }
            }
        }.onFailure { drawStill() }
    }

    /** Playback gave up or has nothing to play: the still again, unless it is already fully on screen. */
    private fun stillBack() {
        // A fade that started but has not ticked yet still reads alpha 1: stop it first, or it hides the still.
        fadeGen++
        still.animate().cancel()
        if (still.visibility == View.VISIBLE && still.alpha == 1f && still.drawable != null) return
        drawStill()
    }

    private fun drawStill() {
        var src = stillSource(silk)
        var bmp = bitmapFor(src)
        if (bmp == null && src is StillSource.Frame) {
            src = chooseStill(null, today())
            bmp = bitmapFor(src)
        }
        fadeGen++
        still.animate().cancel()
        if (bmp != null) still.setImageBitmap(bmp) else still.setImageDrawable(null)
        still.alpha = 1f
        still.visibility = View.VISIBLE
        stillSource = src
    }

    private fun decode(src: StillSource): Bitmap? = runCatching {
        // The silk scenes are soft gradients, and RGB_565 bands them: ARGB_8888. A saved aerial frame (1920x1080,
        // decoded on the main thread on every return) is a photo: RGB_565, half the memory and quicker to decode.
        fun opts(c: Bitmap.Config) = BitmapFactory.Options().apply { inPreferredConfig = c; inScaled = false }
        when (src) {
            is StillSource.Frame -> BitmapFactory.decodeFile(src.file.path, opts(Bitmap.Config.RGB_565))
            is StillSource.Silk -> BitmapFactory.decodeResource(resources, src.res, opts(Bitmap.Config.ARGB_8888))
        }
    }.getOrNull()

    private fun fadeStill() {
        if (silk || paused || still.visibility != View.VISIBLE) return
        val gen = ++fadeGen
        still.animate().alpha(0f).setDuration(FADE_MS).withEndAction {
            // Dropped only while video still covers: pause/cover bumps fadeGen so a late end-action cannot wipe.
            if (gen != fadeGen || paused || silk || !player.showing) return@withEndAction
            still.visibility = View.GONE
            still.setImageDrawable(null)
            decoded = null
        }.start()
    }

    companion object {
        /**
         * Android 6 (API 23) ignores network_security_config, so Apple Root CA (sylvan.apple.com) is never trusted
         * there and every aerial fails its TLS handshake. Such a TV shows silk and never streams (review 13 Dec).
         */
        internal var aerialsSupported: () -> Boolean = { android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N }

        const val DIM_ALPHA = 0.28f
        const val FADE_MS = 400L
        private val SILKS = intArrayOf(R.drawable.silk_blue, R.drawable.silk_ember, R.drawable.silk_layers)

        /** The last frame when there is one (a non-empty file), else one silk scene per local [day]. */
        fun chooseStill(lastFrame: File?, day: Int): StillSource {
            val f = lastFrame?.takeIf { runCatching { it.isFile && it.length() > 0 }.getOrDefault(false) }
            return if (f != null) StillSource.Frame(f) else StillSource.Silk(SILKS[day.mod(SILKS.size)])
        }
    }
}
