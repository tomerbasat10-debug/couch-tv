package app.couchtv.launcher.home

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/** The Context whose resources speak [lang] ("he", "iw", "en"; null or anything else keeps the device's language). */
internal fun localized(c: Context, lang: String?): Context {
    val tag = lang?.takeIf { it.isNotBlank() } ?: return c
    return runCatching {
        val conf = Configuration(c.resources.configuration)
        conf.setLocale(Locale.forLanguageTag(if (tag == "iw") "he" else tag))
        c.createConfigurationContext(conf)
    }.getOrDefault(c)
}

/** Night glass: rgba(30, 20, 28, 0.32) with the web's thin pink-white edge (the web blurs behind it, this does not). */
internal fun glass(u: Float, radius: Float, tint: Int = Color.argb(82, 30, 20, 28)): GradientDrawable = GradientDrawable().apply {
    setColor(tint)
    cornerRadius = radius
    setStroke(maxOf(1, (0.0625f * u).toInt()), Color.argb(41, 255, 210, 220))
}

/**
 * Pictures by address (Keep watching posters, Top Shelf art): the network or a content/file uri, always off the main
 * thread. Posters are cached by bytes ([BUDGET] 24 MB); Top Shelf art is not cached and has its own single thread
 * ([topExecutor]) and a [live] check made before the work and before the delivery, so a stale request costs nothing.
 */
internal object Posters {
    const val BUDGET = 24 * 1024 * 1024
    const val MAX_BYTES = 8 * 1024 * 1024

    internal var executor: Executor = Executors.newFixedThreadPool(2) { r -> Thread(r, "posters").apply { isDaemon = true } }
    internal var topExecutor: Executor = Executors.newSingleThreadExecutor { r -> Thread(r, "topshelf").apply { isDaemon = true } }
    private val mem = object : LruCache<String, Bitmap>(BUDGET) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private val main = Handler(Looper.getMainLooper())

    fun peek(url: String): Bitmap? = mem.get(url)
    internal fun cachePut(url: String, b: Bitmap) { mem.put(url, b) }
    internal fun cacheBytes(): Int = mem.size()
    internal fun cached(url: String): Boolean = mem.get(url) != null
    /** Keeps the most recently used posters up to [bytes] (HomeMemory.trim). */
    internal fun trimTo(bytes: Int) = mem.trimToSize(bytes)

    /**
     * Smallest power-of-two sample size with long side / sample <= [maxPx], so the result never exceeds [maxPx]
     * (the old loop allowed up to twice that).
     */
    internal fun sampleFor(w: Int, h: Int, maxPx: Int): Int {
        var sample = 1
        while (maxOf(w, h) / sample > maxPx) sample *= 2
        return sample
    }

    /**
     * [done] runs on the main thread with the picture, or null when it cannot be had; it is not called at all when
     * [live] has turned false. [cache] false (Top Shelf art) keeps the bitmap out of the cache; [onTop] puts the work
     * on the Top Shelf thread.
     */
    fun load(c: Context, url: String, maxPx: Int, cache: Boolean = true, onTop: Boolean = false, live: () -> Boolean = { true }, done: (Bitmap?) -> Unit) {
        if (cache) mem.get(url)?.let { if (live()) done(it); return }
        val app = c.applicationContext
        val gen = HomeMemory.generation
        (if (onTop) topExecutor else executor).execute {
            if (!live()) return@execute
            val b = runCatching { fetch(app, url, maxPx, live) }.getOrNull()
            // A trim that ran while we decoded must not be undone by putting this bitmap back.
            if (b != null && cache && gen == HomeMemory.generation) mem.put(url, b)
            main.post { if (live()) runCatching { done(b) } }
        }
    }

    private fun open(c: Context, url: String): Pair<java.io.InputStream, HttpURLConnection?>? = when {
        url.startsWith("http://") || url.startsWith("https://") -> {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 6000; conn.readTimeout = 8000
            conn.inputStream to conn
        }
        url.startsWith("content:") || url.startsWith("file:") || url.startsWith("android.resource:") ->
            c.contentResolver.openInputStream(android.net.Uri.parse(url))?.let { it to null }
        else -> java.io.File(url).takeIf { it.isFile }?.inputStream()?.let { it to null }
    }

    /** At most [MAX_BYTES] are read; a longer answer gives null. */
    private fun readCapped(i: java.io.InputStream): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = i.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > MAX_BYTES) return null
        }
        return out.toByteArray()
    }

    private fun fetch(c: Context, url: String, maxPx: Int, live: () -> Boolean): Bitmap? {
        val (stream, conn) = open(c, url) ?: return null
        val bytes = try { stream.use { readCapped(it) } } finally { runCatching { conn?.disconnect() } } ?: return null
        if (!live()) return null   // checked again before the decode
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        val sample = sampleFor(o.outWidth, o.outHeight, maxPx)
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    internal fun resetForTest() {
        mem.evictAll()
        executor = Executors.newFixedThreadPool(2)
        topExecutor = Executors.newSingleThreadExecutor()
    }
}

/** The weather glyph by WMO code, as app.js wxIcon: storm 95+, rain 51+, cloud 3+/45/48, else sun by day or moon by night. */
object WeatherGlyph {
    fun res(code: Int, day: Boolean): Int = when {
        code >= 95 -> app.couchtv.launcher.R.drawable.ic_wx_storm
        code >= 51 -> app.couchtv.launcher.R.drawable.ic_wx_rain
        code >= 3 || code == 45 || code == 48 -> app.couchtv.launcher.R.drawable.ic_wx_cloud
        day -> app.couchtv.launcher.R.drawable.ic_wx_sun
        else -> app.couchtv.launcher.R.drawable.ic_wx_moon
    }

    /** Daytime at [at] in zone [tz] ("auto" or unknown = the device's): 06:00 to 18:59, a stand in for Open-Meteo's is_day. */
    fun isDay(at: Long, tz: String): Boolean {
        val zone = if (tz == "auto" || tz.isBlank()) java.util.TimeZone.getDefault() else java.util.TimeZone.getTimeZone(tz)
        val h = java.util.Calendar.getInstance(zone).also { it.timeInMillis = at }.get(java.util.Calendar.HOUR_OF_DAY)
        return h in 6..18
    }
}
