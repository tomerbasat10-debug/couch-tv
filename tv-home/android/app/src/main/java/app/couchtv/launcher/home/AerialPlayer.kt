package app.couchtv.launcher.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.StatFs
import android.view.PixelCopy
import android.view.SurfaceView
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import kotlin.random.Random

/**
 * The aerial cache: one SimpleCache in cacheDir/aerials for the whole process (a second instance on the
 * same folder throws), made on first use off the main thread and never released (it lives as long as the
 * process). LRU at min(1 GB, 25% of the free space on /data, counting what the cache already holds).
 */
@OptIn(markerClass = [UnstableApi::class])
internal object AerialCache {
    private var cache: SimpleCache? = null

    @Synchronized fun get(c: Context): SimpleCache = cache ?: run {
        val app = c.applicationContext
        val dir = File(app.cacheDir, "aerials")
        val held = runCatching { dir.walkTopDown().filter { it.isFile }.sumOf { it.length() } }.getOrDefault(0L)
        val free = runCatching { StatFs(Environment.getDataDirectory().path).availableBytes }.getOrNull()
        SimpleCache(dir, LeastRecentlyUsedCacheEvictor(AerialPolicy.cacheBytes(free, held)), StandaloneDatabaseProvider(app)).also { cache = it }
    }

    /** True only when the whole file of an aerial (its [Aerial.cacheKey]) is on disk. */
    fun isFullyCached(c: Context, id: String): Boolean = runCatching {
        val cache = get(c)
        val len = ContentMetadata.getContentLength(cache.getContentMetadata(id))
        len > 0 && cache.isCached(id, 0, len)
    }.getOrDefault(false)

    /** Streaming: through the cache to Apple (writes what it reads). Not streaming: the cache alone, read only. */
    fun dataSource(c: Context, stream: Boolean): DataSource.Factory {
        val f = CacheDataSource.Factory().setCache(get(c)).setFlags(CacheDataSource.FLAG_BLOCK_ON_CACHE)
        return if (stream) {
            f.setUpstreamDataSourceFactory(
                DefaultHttpDataSource.Factory().setConnectTimeoutMs(10_000).setReadTimeoutMs(10_000).setUserAgent("couch-tv"),
            )
        } else {
            f.setUpstreamDataSourceFactory(null).setCacheWriteDataSinkFactory(null)
        }
    }
}

/**
 * Plays aerials into [surface], one after another (REPEAT_MODE_OFF; the next one is chosen at STATE_ENDED),
 * video only, no audio decoder. [stop] pauses and keeps the decoder; [release] frees it (call it while an app
 * is in front), and [start] after it builds a new player. Choosing what to play (network check, cache lookups)
 * runs off the main thread. While playing, the picture is saved every 60 s and on [stop] as a 1920x1080 JPEG
 * (cacheDir/home/last.jpg), which [lastFrame] returns for the still the home draws first.
 */
@OptIn(markerClass = [UnstableApi::class])
class AerialPlayer(c: Context, private val surface: SurfaceView) {
    private val app: Context = c.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val lastFile = File(app.cacheDir, "home/last.jpg")
    private var player: ExoPlayer? = null
    private var current: Aerial? = null
    private var gen = 0          // bumped by stop/release: a pick still on its way for an older gen is dropped
    private var wanted = false   // start() was called and stop()/release() has not been since
    private var framed = false   // a frame of the current player is on the surface, so a copy is not black
    private var errors = 0
    private var idle = false     // gave up, or nothing to play: the still is back, and the tick looks again each minute
    @Volatile private var capturing = false  // one PixelCopy at a time (~8 MB at 1920×1080)

    /** Play the 4K copies (Home settings, Look, Video quality); from the next aerial on. */
    @Volatile var uhd: Boolean = false

    /** When a key was last pressed (epoch ms); after 15 minutes without one only cached aerials play. */
    @Volatile var lastKey: Long = System.currentTimeMillis()

    /** Called on the main thread each time a new aerial's first frame is on screen. */
    var onFirstFrame: (() -> Unit)? = null

    /**
     * Called on the main thread when the video stops covering the screen for good: three errors in a row, or
     * nothing to play (offline or idle with nothing cached). The view puts its still back. Every minute after
     * that the player looks again, and the next first frame fades the still out.
     */
    var onIdle: (() -> Unit)? = null

    /**
     * Called on the main thread when the surface may go black for a moment (between aerials, or an error
     * retry) so the still can cover until the next first frame.
     */
    var onCover: (() -> Unit)? = null

    internal val hasPlayer: Boolean get() = player != null

    /** The place the aerial on screen shows ("Liwa"), or null while none is. */
    val currentLabel: String? get() = if (showing) current?.label else null

    /** A video frame is on screen (started, rendered, not given up): the still is not needed over it. */
    val showing: Boolean get() = wanted && framed && !idle

    internal val listener: Player.Listener = object : Player.Listener {
        override fun onRenderedFirstFrame() {
            framed = true
            idle = false
            errors = 0
            runCatching { onFirstFrame?.invoke() }
        }

        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_ENDED && wanted) {
                capture()   // the end of this aerial, so the still is fresh if nothing follows
                // Exo clears the surface before the next prepare; keep the still over that gap.
                framed = false
                runCatching { onCover?.invoke() }
                chooseNext(gen)
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            // The decoder is gone and some boxes then show black. Cover with the still, try another (it may
            // be cached); after three in a row, give up and the tick tries again in a minute.
            framed = false
            if (!wanted) return
            if (++errors <= 3) {
                runCatching { onCover?.invoke() }
                chooseNext(gen)
            } else goIdle()
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!wanted) return
            if (idle) {
                idle = false
                errors = 0
                chooseNext(gen)   // the network may be back, or the user pressed a key
            } else {
                capture()
            }
            main.postDelayed(this, CAPTURE_MS)
        }
    }

    fun start() {
        if (wanted) return
        wanted = true
        val p = player
        if (p != null && current != null && p.playbackState != Player.STATE_ENDED && p.playbackState != Player.STATE_IDLE) {
            p.play()   // after stop(): carry on with the same aerial
            scheduleCapture()
        } else {
            chooseNext(gen)
        }
    }

    fun stop() {
        main.removeCallbacks(tick)
        if (wanted) capture()
        wanted = false
        gen++
        runCatching { player?.pause() }
    }

    fun release() {
        stop()
        framed = false
        idle = false
        errors = 0
        capturing = false
        val p = player ?: return
        player = null
        current = null
        runCatching { p.removeListener(listener); p.release() }
    }

    /** The saved picture of the last aerial, or null when there is none. Never throws. */
    fun lastFrame(): File? = runCatching { lastFile.takeIf { it.isFile && it.length() > 0 } }.getOrNull()

    private fun chooseNext(g: Int) {
        executor.execute {
            val pick = runCatching {
                val list = AerialCatalogue.load(app).map { it.at(uhd) }
                val stream = online(app) && AerialPolicy.mayStream(System.currentTimeMillis(), lastKey)
                val probe = cachedProbe
                val recent = recent(app)
                val a = AerialCatalogue.pick(list, recent, Random.Default, stream) { x ->
                    if (probe != null) probe(app, x) else AerialCache.isFullyCached(app, x.cacheKey)
                } ?: return@runCatching null
                remember(app, recent, a.id)
                AerialCache.get(app)   // made here, off the main thread, before play() needs it
                a to stream
            }.getOrNull()
            main.post { if (g == gen && wanted) { if (pick == null) goIdle() else play(pick.first, pick.second) } }
        }
    }

    private fun goIdle() {
        idle = true
        framed = false
        scheduleCapture()   // the tick looks again in a minute
        runCatching { onIdle?.invoke() }
    }

    private fun play(a: Aerial, stream: Boolean) {
        runCatching {
            val p = player ?: build().also { player = it }
            current = a
            idle = false
            val item = MediaItem.Builder().setUri(a.url).setCustomCacheKey(a.cacheKey).build()
            p.setMediaSource(ProgressiveMediaSource.Factory(AerialCache.dataSource(app, stream)).createMediaSource(item))
            p.prepare()
            p.play()
            scheduleCapture()
        }.onFailure { goIdle() }
    }

    private fun build(): ExoPlayer {
        // Video only: no audio, text or metadata renderers, so no audio decoder is held.
        val renderers = RenderersFactory { handler, video, _, _, _ ->
            arrayOf(MediaCodecVideoRenderer(app, MediaCodecSelector.DEFAULT, 5_000, handler, video, 50))
        }
        // A small buffer: the file is on disk (or being written there), and the box has 2 GB.
        val load = DefaultLoadControl.Builder()
            .setBufferDurationsMs(3_000, 10_000, 1_000, 2_000)
            .setTargetBufferBytes(8 * 1024 * 1024)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()
        return ExoPlayer.Builder(app, renderers).setLoadControl(load).build().apply {
            repeatMode = Player.REPEAT_MODE_OFF
            volume = 0f
            videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
            setVideoSurfaceView(surface)
            addListener(listener)
        }
    }

    private fun scheduleCapture() {
        main.removeCallbacks(tick)
        main.postDelayed(tick, CAPTURE_MS)
    }

    /**
     * Copies the surface into a 1920x1080 bitmap (the request is on the main thread) and saves it on the frame thread.
     * Full 1080p: the still is what the home shows first, and at 960x540 it looked soft on a 4K TV.
     */
    private fun capture() {
        if (Build.VERSION.SDK_INT < 24 || !framed || player == null || capturing) return
        runCatching {
            val s = surface.holder.surface
            if (s == null || !s.isValid) return
            val bmp = Bitmap.createBitmap(FRAME_W, FRAME_H, Bitmap.Config.ARGB_8888)
            try {
                capturing = true
                PixelCopy.request(surface, bmp, { result ->
                    capturing = false
                    runCatching { if (result == PixelCopy.SUCCESS && !looksBlack(bmp)) save(bmp, lastFile) }
                    bmp.recycle()
                }, frameHandler)
            } catch (t: Throwable) {
                capturing = false
                bmp.recycle()
            }
        }
    }

    companion object {
        private const val CAPTURE_MS = 60_000L
        private const val FRAME_W = 1920
        private const val FRAME_H = 1080
        private const val PREFS = "aerial"
        private const val RECENT = "recent"

        private val io: Executor = Executors.newSingleThreadExecutor { r -> Thread(r, "aerial").apply { isDaemon = true } }
        private val frameHandler: Handler by lazy { Handler(HandlerThread("aerial-frame").apply { start() }.looper) }

        /** Tests: a direct executor, an offline network, and a cache that says what is on disk. */
        internal var executor: Executor = io
        internal var online: (Context) -> Boolean = ::isOnline
        internal var cachedProbe: ((Context, Aerial) -> Boolean)? = null
        /** The thread that saves frames; work posted here runs after the saves already queued (the still's preload). */
        internal var frameExecutor: Executor = Executor { frameHandler.post(it) }

        internal fun resetForTest() {
            executor = io
            online = ::isOnline
            cachedProbe = null
            frameExecutor = Executor { frameHandler.post(it) }
        }

        /** A network that reaches the internet (validated, where the system checks). */
        fun isOnline(c: Context): Boolean = runCatching {
            val cm = c.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
            val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }.getOrDefault(false)

        private fun recent(c: Context): List<String> = runCatching {
            c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(RECENT, null)
                ?.split(',')?.filter { it.isNotEmpty() } ?: emptyList()
        }.getOrDefault(emptyList())

        private fun remember(c: Context, recent: List<String>, id: String) {
            runCatching {
                val next = (recent + id).takeLast(10).joinToString(",")
                c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(RECENT, next).apply()
            }
        }

        /** A copy taken before the decoder drew anything is all black; never keep that as the still. */
        internal fun looksBlack(b: Bitmap): Boolean {
            for (y in 0 until 9) for (x in 0 until 16) {
                val p = b.getPixel(x * b.width / 16 + b.width / 32, y * b.height / 9 + b.height / 18)
                if (Color.red(p) > 8 || Color.green(p) > 8 || Color.blue(p) > 8) return false
            }
            return true
        }

        /** Writes [b] as a JPEG to [to] through a temporary file and a rename, so a reader never sees half a file. */
        internal fun save(b: Bitmap, to: File) {
            runCatching {
                to.parentFile?.mkdirs()
                val tmp = File(to.parentFile, to.name + ".tmp")
                FileOutputStream(tmp).use { b.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                if (!tmp.renameTo(to)) { to.delete(); tmp.renameTo(to) }
            }
        }
    }
}
