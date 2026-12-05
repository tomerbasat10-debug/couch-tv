package app.couchtv.launcher.home

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.TimeZone
import kotlin.random.Random

/** One Apple TV aerial: a 1080p H.264 file on sylvan.apple.com (assets/aerials.json). Labels repeat; ids do not. */
data class Aerial(val id: String, val label: String, val category: String, val url: String)

/** The bundled list of aerials and the rule for which one plays next. */
object AerialCatalogue {
    @Volatile private var loaded: List<Aerial>? = null

    /** assets/aerials.json, read once per process. Empty if the asset is missing or garbled. */
    fun load(c: Context): List<Aerial> = loaded ?: runCatching {
        parse(c.applicationContext.assets.open("aerials.json").bufferedReader().use { it.readText() })
    }.getOrDefault(emptyList()).also { if (it.isNotEmpty()) loaded = it }

    /** The catalogue JSON (an array of {id, label, category, url}); entries missing a field, or not https, are skipped. */
    fun parse(json: String): List<Aerial> = runCatching {
        val a = JSONArray(json)
        (0 until a.length()).mapNotNull { i ->
            val o = a.opt(i) as? JSONObject ?: return@mapNotNull null
            fun s(k: String) = (o.opt(k) as? String)?.takeIf { it.isNotBlank() }
            val id = s("id") ?: return@mapNotNull null
            val url = s("url")?.takeIf { it.startsWith("https://") } ?: return@mapNotNull null
            Aerial(id, s("label") ?: return@mapNotNull null, s("category") ?: return@mapNotNull null, url)
        }.distinctBy { it.id }
    }.getOrDefault(emptyList())

    /**
     * A random aerial that is not one of the last five in [recent] (oldest first). When every one of [list]
     * is among them (a list of five or fewer), the one shown longest ago. [list] must not be empty.
     */
    fun next(list: List<Aerial>, recent: List<String>, rnd: Random): Aerial {
        require(list.isNotEmpty()) { "no aerials" }
        val avoid = recent.takeLast(5).toSet()
        val fresh = list.filter { it.id !in avoid }
        if (fresh.isNotEmpty()) return fresh[rnd.nextInt(fresh.size)]
        return list.minBy { recent.lastIndexOf(it.id) }
    }

    /**
     * What to play: when [stream] is true any aerial (by [next]); otherwise only one that [isCached] says is
     * fully on disk. Null when there is nothing to play, and the caller keeps the still on screen.
     */
    fun pick(list: List<Aerial>, recent: List<String>, rnd: Random, stream: Boolean, isCached: (Aerial) -> Boolean): Aerial? {
        val from = if (stream) list else list.filter(isCached)
        return if (from.isEmpty()) null else next(from, recent, rnd)
    }
}

/** When the background may use the network, and when the night dim is on. Pure, for tests. */
object AerialPolicy {
    const val IDLE_MS = 15 * 60_000L
    private const val DAY_MS = 86_400_000L

    /** Stream new aerials only until 15 minutes after the last key press; after that, only what is cached plays. */
    fun mayStream(now: Long, lastKey: Long): Boolean = now - lastKey < IDLE_MS

    /** 21:00 to 06:00 local time in [tz]. */
    fun isNight(now: Long, tz: TimeZone): Boolean {
        val h = Calendar.getInstance(tz).apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY)
        return h >= 21 || h < 6
    }

    /**
     * The aerial cache's LRU limit: min(1 GB, 25% of the free space on /data plus what the cache already
     * holds). [free] is null when the free space could not be read: then 256 MB.
     */
    fun cacheBytes(free: Long?, held: Long): Long =
        if (free == null) 256L shl 20 else minOf(1L shl 30, (free + held) / 4).coerceAtLeast(1L)

    /** Days since 1970-01-01 in [tz] (java.time needs API 26; minSdk is 23). */
    fun localDay(now: Long, tz: TimeZone): Long = (now + tz.getOffset(now)).floorDiv(DAY_MS)
}
