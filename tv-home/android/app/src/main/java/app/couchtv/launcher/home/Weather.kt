package app.couchtv.launcher.home

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/** The weather reading: whole degrees C, the WMO code, and when it was read (epoch ms). */
data class Now(val tempC: Int, val code: Int, val at: Long)

/** Open-Meteo, the same call the web makes (app.js weatherDirect), without the forecast part. */
object Weather {
    const val EVERY_MS = 30 * 60_000L
    private const val KEY = "weather"
    private val io: Executor = Executors.newSingleThreadExecutor { r -> Thread(r, "weather").apply { isDaemon = true } }
    @Volatile private var inFlight = false
    /** Tests swap in a direct executor so refreshes finish before load() returns. */
    internal var executor: Executor = io

    internal fun resetForTest() { executor = io; inFlight = false }

    fun url(p: Place): String =
        "https://api.open-meteo.com/v1/forecast?latitude=${p.lat}&longitude=${p.lon}" +
            "&current=temperature_2m,weather_code,is_day&timezone=" +
            URLEncoder.encode(p.tz.ifBlank { "auto" }, "UTF-8") + "&forecast_days=1"

    /** Open-Meteo's answer as a [Now] stamped [at], or null when it is not the expected shape. */
    fun parse(json: String, at: Long = System.currentTimeMillis()): Now? = runCatching {
        val c = JSONObject(json).getJSONObject("current")
        val t = c.getDouble("temperature_2m")
        val code = c.getDouble("weather_code")
        if (t.isNaN() || code.isNaN()) null else Now(Math.round(t).toInt(), Math.round(code).toInt(), at)
    }.getOrNull()

    internal fun toCache(p: Place, n: Now): String =
        JSONObject().put("lat", p.lat).put("lon", p.lon).put("tempC", n.tempC).put("code", n.code).put("at", n.at).toString()

    /** The saved reading for [p] only, never a refresh (the native home's first frame). */
    fun cached(p: Place, cache: HomeCache): Now? = fromCache(p, cache.get(KEY))

    private fun fromCache(p: Place, json: String?): Now? = runCatching {
        val o = JSONObject(json ?: return null)
        if (o.getDouble("lat") != p.lat || o.getDouble("lon") != p.lon) null
        else Now(o.getInt("tempC"), o.getInt("code"), o.getLong("at"))
    }.getOrNull()

    private fun httpGet(u: String): String {
        val cn = URL(u).openConnection() as HttpURLConnection
        try {
            cn.connectTimeout = 5000
            cn.readTimeout = 5000
            if (cn.responseCode != 200) throw java.io.IOException("HTTP ${cn.responseCode}")
            return cn.inputStream.bufferedReader().use { it.readText() }
        } finally { cn.disconnect() }
    }

    /**
     * Never blocks on the network: returns the cached reading at once (null if none), and when it is
     * older than 30 minutes (or missing) refreshes on a background thread, saves it, and calls [onFresh]
     * from that thread. A failed refresh keeps the cache and calls nothing. [fetch] and [now] are for tests.
     */
    fun load(
        @Suppress("UNUSED_PARAMETER") c: Context, p: Place, cache: HomeCache,
        onFresh: ((Now) -> Unit)? = null,
        fetch: (String) -> String = ::httpGet,
        now: () -> Long = System::currentTimeMillis,
    ): Now? {
        val cached = fromCache(p, cache.get(KEY))
        if (cached != null && now() - cached.at in 0 until EVERY_MS) return cached
        synchronized(this) { if (inFlight) return cached; inFlight = true }
        executor.execute {
            try {
                val fresh = runCatching { parse(fetch(url(p)), now()) }.getOrNull()
                if (fresh != null) {
                    cache.put(KEY, toCache(p, fresh))
                    // The callback is the view's; whatever it throws must not reach the thread's uncaught handler.
                    runCatching { onFresh?.invoke(fresh) }
                }
            } finally { inFlight = false }
        }
        return cached
    }
}
