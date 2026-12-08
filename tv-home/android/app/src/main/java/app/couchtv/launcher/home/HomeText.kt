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
 * Pictures by address (Keep watching posters, Top Shelf art, people): memory, then the network or a content/file uri,
 * always off the main thread. [maxPx] bounds the long side so a poster never costs a full-size bitmap.
 */
internal object Posters {
    internal var executor: Executor = Executors.newFixedThreadPool(2) { r -> Thread(r, "posters").apply { isDaemon = true } }
    private val mem = object : LruCache<String, Bitmap>(24) {}
    private val main = Handler(Looper.getMainLooper())

    fun peek(url: String): Bitmap? = mem.get(url)

    /** [done] runs on the main thread with the picture, or null when it cannot be had. */
    fun load(c: Context, url: String, maxPx: Int, done: (Bitmap?) -> Unit) {
        mem.get(url)?.let { done(it); return }
        val app = c.applicationContext
        executor.execute {
            val b = runCatching { fetch(app, url, maxPx) }.getOrNull()
            if (b != null) mem.put(url, b)
            main.post { runCatching { done(b) } }
        }
    }

    private fun open(c: Context, url: String): java.io.InputStream? = when {
        url.startsWith("http://") || url.startsWith("https://") ->
            (URL(url).openConnection() as HttpURLConnection).apply { connectTimeout = 6000; readTimeout = 8000 }.inputStream
        url.startsWith("content:") || url.startsWith("file:") || url.startsWith("android.resource:") ->
            c.contentResolver.openInputStream(android.net.Uri.parse(url))
        else -> java.io.File(url).takeIf { it.isFile }?.inputStream()
    }

    private fun fetch(c: Context, url: String, maxPx: Int): Bitmap? {
        val bytes = open(c, url)?.use { it.readBytes() } ?: return null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        var sample = 1
        while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= maxPx) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    internal fun resetForTest() { mem.evictAll(); executor = Executors.newFixedThreadPool(2) }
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
