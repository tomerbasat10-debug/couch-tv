package app.couchtv.launcher.home

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.GregorianCalendar
import java.util.TimeZone
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * This week's Shabbat as instants (epoch ms): candle lighting, havdalah, and the parasha name
 * (or the major holiday's name when the week has no parasha; null when neither).
 */
data class ShabbatTimes(val candles: Long, val havdalah: Long, val parasha: String?)

/** Port of tv-home/web/shabbat.js (Hebcal's Shabbat API) and app.js shabbatSync(). Data only: the view draws the words. */
object Shabbat {
    const val EVERY_MS = 60 * 60_000L
    private const val KEY = "shabbat"
    private const val MAX_JSON = 262144
    private const val DAY_MS = 86_400_000L
    private val TZ_RE = Regex("^([A-Z][A-Za-z_]{1,30}(/[A-Z][A-Za-z_-]{1,30}){1,2}|Etc/GMT[+-]\\d{1,2}|UTC|GMT)$")
    private val ISO_RE = Regex("^(\\d{4})-(\\d{2})-(\\d{2})T(\\d{2}):(\\d{2})(?::(\\d{2}))?(Z|[+-]\\d{2}:\\d{2})$")
    private val CTRL_RE = Regex("[\\x00-\\x1f\\x7f]+")

    private val io: Executor = Executors.newSingleThreadExecutor { r -> Thread(r, "shabbat").apply { isDaemon = true } }
    @Volatile private var inFlight = false
    /** Tests swap in a direct executor so refreshes finish before load() returns. */
    internal var executor: Executor = io

    internal fun resetForTest() { executor = io; inFlight = false }

    private fun num(d: Double): String =
        java.math.BigDecimal.valueOf(Math.round(d * 10000) / 10000.0).stripTrailingZeros().toPlainString()

    /** Hebcal's Shabbat link for the place, or "" when the place is off the map. Candle lighting 18 minutes, as the web asks. */
    fun url(p: Place): String {
        if (!p.lat.isFinite() || !p.lon.isFinite() || Math.abs(p.lat) > 90 || Math.abs(p.lon) > 180) return ""
        var q = "cfg=json&latitude=${num(p.lat)}&longitude=${num(p.lon)}&M=on"
        if (TZ_RE.matches(p.tz)) q += "&tzid=" + java.net.URLEncoder.encode(p.tz, "UTF-8")
        return "https://www.hebcal.com/shabbat?$q&b=18"
    }

    /** Hebcal's ISO time with its offset to epoch ms, or null (the offset is required, as on the web). */
    private fun msOf(iso: Any?): Long? {
        val m = ISO_RE.matchEntire(iso as? String ?: return null) ?: return null
        val g = m.groupValues
        val cal = GregorianCalendar(TimeZone.getTimeZone("UTC"))
        cal.isLenient = false
        cal.clear()
        val t = runCatching {
            cal.set(g[1].toInt(), g[2].toInt() - 1, g[3].toInt(), g[4].toInt(), g[5].toInt(), g[6].ifEmpty { "0" }.toInt())
            cal.timeInMillis
        }.getOrNull() ?: return null
        val off = g[7]
        if (off == "Z") return t
        val sign = if (off[0] == '-') -1 else 1
        return t - sign * (off.substring(1, 3).toLong() * 60 + off.substring(4, 6).toLong()) * 60_000L
    }

    private fun text(v: Any?, most: Int): String? {
        val s = (v as? String ?: return null).replace(CTRL_RE, " ").trim().take(most).trim()
        return s.ifEmpty { null }
    }

    /**
     * Hebcal's answer as [ShabbatTimes], or null when it is not Hebcal's shape or has no candle lighting
     * followed by a havdalah within four days (the web's span() rule). Deviation from the web card, which
     * still showed candles alone: the native model needs both instants.
     */
    fun read(json: String): ShabbatTimes? = runCatching {
        if (json.length > MAX_JSON) return null
        val items = JSONObject(json).getJSONArray("items")
        var from: Long? = null
        var to: Long? = null
        var parasha: String? = null
        var holiday: String? = null
        for (i in 0 until minOf(items.length(), 60)) {
            val it = items.optJSONObject(i) ?: continue
            when (it.opt("category")) {
                "candles" -> if (from == null) from = msOf(it.opt("date")) ?: Long.MIN_VALUE
                "havdalah" -> if (from != null && to == null) to = msOf(it.opt("date")) ?: Long.MIN_VALUE
                "parashat" -> if (parasha == null) parasha = text(it.opt("title"), 40)
                "holiday" -> if (it.opt("subcat") == "major" && holiday == null) holiday = text(it.opt("title"), 40)
            }
        }
        val f = from ?: return null
        val t = to ?: return null
        if (f == Long.MIN_VALUE || t == Long.MIN_VALUE || t <= f || t - f > 4 * DAY_MS) return null
        ShabbatTimes(f, t, parasha ?: holiday)
    }.getOrNull()

    /**
     * Whether the Shabbat card shows: while the times are for an upcoming (at most a week ahead) or running
     * Shabbat, until havdalah. The web shows the card whenever it holds one; Hebcal then moves on to next
     * week, which the hourly refresh brings in, so times that have ended are not shown.
     * [tz] is the home's zone; both instants are absolute, so it does not change the answer.
     */
    @Suppress("UNUSED_PARAMETER")
    fun showCard(now: Long, t: ShabbatTimes, tz: String): Boolean = now < t.havdalah && t.candles - now <= 7 * DAY_MS

    /** The Shabbat look: candle lighting up to, not including, havdalah (the web's during()). Combine with settings.shabbat && shabbatLook. */
    fun lookOn(now: Long, t: ShabbatTimes): Boolean = now >= t.candles && now < t.havdalah

    internal fun toCache(p: Place, t: ShabbatTimes, at: Long): String =
        JSONObject().put("lat", p.lat).put("lon", p.lon).put("candles", t.candles).put("havdalah", t.havdalah)
            .put("parasha", t.parasha ?: JSONObject.NULL).put("at", at).toString()

    /** The saved times for [p] only, never a refresh (the native home's first frame). */
    fun cached(p: Place, cache: HomeCache): ShabbatTimes? = fromCache(p, cache.get(KEY))?.first

    private fun fromCache(p: Place, json: String?): Pair<ShabbatTimes, Long>? = runCatching {
        val o = JSONObject(json ?: return null)
        if (o.getDouble("lat") != p.lat || o.getDouble("lon") != p.lon) null
        else ShabbatTimes(o.getLong("candles"), o.getLong("havdalah"), if (o.isNull("parasha")) null else o.getString("parasha")) to o.getLong("at")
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
     * Never blocks on the network: returns the cached times at once (null if none for this place) and, when
     * they are older than 60 minutes, missing, or already past havdalah, refreshes in the background, saves,
     * and calls [onFresh] from that thread. A failed or unusable refresh keeps the cache and calls nothing.
     */
    fun load(
        p: Place, cache: HomeCache,
        onFresh: ((ShabbatTimes) -> Unit)? = null,
        fetch: (String) -> String = ::httpGet,
        now: () -> Long = System::currentTimeMillis,
    ): ShabbatTimes? {
        val hit = fromCache(p, cache.get(KEY))
        val cached = hit?.first
        if (hit != null && now() - hit.second in 0 until EVERY_MS && now() < hit.first.havdalah) return cached
        val u = url(p)
        if (u.isEmpty()) return cached
        synchronized(this) { if (inFlight) return cached; inFlight = true }
        executor.execute {
            try {
                val fresh = runCatching { read(fetch(u)) }.getOrNull()
                if (fresh != null) {
                    cache.put(KEY, toCache(p, fresh, now()))
                    runCatching { onFresh?.invoke(fresh) }
                }
            } finally { inFlight = false }
        }
        return cached
    }
}
