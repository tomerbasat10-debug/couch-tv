package app.couchtv.launcher.home

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject

data class AppEntry(val pkg: String, val label: String, val hasBanner: Boolean)

/** One Keep watching card. [poster] is the picture's own address (not the web's art route). */
data class ShowEntry(val id: String, val pkg: String, val title: String, val poster: String?, val progress: Float?, val lastWatched: Long)

/**
 * The TV's apps and Android's Watch Next rows, shared by the web bridge (MainActivity's Native.apps() and
 * Native.watchNext(), whose JSON is unchanged) and the native home. Moved out of MainActivity as it was.
 */
object HomeData {
    internal val WATCH_NEXT by lazy { android.net.Uri.parse("content://android.media.tv/watch_next_program") }
    internal const val READ_TV = "android.permission.READ_TV_LISTINGS"

    private fun home(ctx: Context) = ctx.getSharedPreferences("home", Context.MODE_PRIVATE)

    @Volatile private var appCache: List<Pair<ResolveInfo, String>>? = null
    internal fun hasAppCache(): Boolean = appCache != null

    /** The TV's apps with their labels. Cached: reading labels for 30 apps is slow on this TV. */
    internal fun appList(ctx: Context): List<Pair<ResolveInfo, String>> =
        appCache ?: synchronized(this) { appCache ?: buildAppList(ctx).also { appCache = it } }

    /** Rescans, then swaps the cached list in a single step (never emptied first). */
    internal fun refreshApps(ctx: Context): List<Pair<ResolveInfo, String>> = buildAppList(ctx).also { appCache = it }

    fun apps(ctx: Context): List<AppEntry> = appList(ctx).map { (ri, label) ->
        val ai = ri.activityInfo
        AppEntry(ai.packageName, label, ai.banner != 0 || ai.applicationInfo.banner != 0)
    }

    /** The web's apps() JSON, same keys as before: package, label, hasBanner. */
    fun appsJson(ctx: Context): String {
        val out = JSONArray()
        for (a in apps(ctx)) out.put(JSONObject().apply {
            put("package", a.pkg)
            put("label", a.label)
            put("hasBanner", a.hasBanner)
        })
        return out.toString()
    }

    // app.js's sortApps: APP_ORDER first, APP_LAST after everything (2000+), the rest in between, by name; HIDDEN dropped.
    private val APP_ORDER = listOf(
        "local.sky", "com.google.android.youtube.tv", "com.amazon.firetv.youtube", "com.netflix.ninja", "au.net.abc.iview", "com.disney.disneyplus",
        "au.com.stan.and", "au.com.streamotion.ares.tv", "com.amazon.amazonvideo.livingroom",
        "com.sbs.ondemand.tv", "com.apple.atve.androidtv.appletv", "com.cbs.ca", "au.com.ninenow.ctv",
        "com.swm.live", "au.com.tenplay", "au.com.kayosports.tv", "au.com.foxtel.atv", "com.wbd.stream",
        "com.spotify.tv.android", "com.google.android.youtube.tvmusic",
    )
    private val APP_LAST = listOf("com.mediatek.wwtv.tvcenter", "com.android.vending", "com.amazon.venezia", "com.android.tv.settings")
    private val ALWAYS_HIDDEN = setOf(
        "com.google.android.apps.tv.launcherx", "com.google.android.tvlauncher", "app.couchtv.launcher",
        "com.limelight", "com.google.android.play.games", "com.google.android.videos",
    )

    private fun rank(p: String): Int {
        val i = APP_ORDER.indexOf(p)
        if (i >= 0) return i
        val j = APP_LAST.indexOf(p)
        return if (j >= 0) 2000 + j else 1000
    }

    // app.js TUCKED / TUCKED_NAMES: tool apps kept behind More apps on every TV unless the person moved one to the Dock.
    private val TUCKED = setOf("com.mediatek.wwtv.tvcenter", "com.google.android.youtube.tvmusic", "com.spotify.tv.android", "com.android.vending", "com.amazon.venezia")
    private val TUCKED_NAMES = Regex("^(screen ?shar|live ?tv|usb|media ?cent|browser|device assistant)", RegexOption.IGNORE_CASE)
    fun isTucked(a: AppEntry): Boolean = a.pkg in TUCKED || TUCKED_NAMES.containsMatchIn(a.label)

    /** The whole arrangement (Dock first, then More apps) and how many of its first entries are the Dock. */
    data class Arranged(val items: List<AppEntry>, val line: Int)

    /**
     * app.js arrangeItems: the saved [order] first (tvhome.order.tv's packages), then the other installed apps in
     * the web's default order (sortApps), the tucked tool apps last. [line] is the saved order's own line (how many of
     * its entries are the Dock); without it the Dock is the saved apps plus the untucked rest. [hidden], the web's
     * always-hidden clutter and uninstalled packages are skipped. The Dock is at most [max].
     */
    fun arrange(apps: List<AppEntry>, order: List<String>, hidden: Set<String>, line: Int? = null, max: Int = 10): Arranged {
        val byPkg = apps.associateBy { it.pkg }
        val ordered = LinkedHashMap<String, AppEntry>()
        for (p in order) {
            if (p in hidden || p in ALWAYS_HIDDEN) continue
            byPkg[p]?.let { ordered.putIfAbsent(p, it) }
        }
        val rest = apps.filter { it.pkg !in ordered && it.pkg !in hidden && it.pkg !in ALWAYS_HIDDEN }
            .sortedWith(compareBy<AppEntry> { rank(it.pkg) }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.label })
        val (tucked, plain) = rest.partition(::isTucked)
        val items = ordered.values.toList() + plain + tucked
        val n = if (line != null && order.isNotEmpty()) order.take(maxOf(0, line)).filter { it in ordered }.distinct().size
        else ordered.size + plain.size
        return Arranged(items, n.coerceIn(0, minOf(max, items.size)))
    }

    /** The Dock's apps (see [arrange]). */
    fun dock(apps: List<AppEntry>, order: List<String>, hidden: Set<String>, max: Int = 10, line: Int? = null): List<AppEntry> =
        arrange(apps, order, hidden, line, max).let { it.items.take(it.line) }

    /** The most recently watched card of [pkg], or null. */
    fun topShelf(shows: List<ShowEntry>, pkg: String): ShowEntry? = shows.filter { it.pkg == pkg }.maxByOrNull { it.lastWatched }

    fun watchNext(ctx: Context): List<ShowEntry> {
        val arr = readWatchNext(ctx)
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val pkg = o.optString("package")
            if (pkg.isEmpty()) return@mapNotNull null
            ShowEntry(
                id = o.optString("id"), pkg = pkg, title = o.optString("title"),
                poster = artFromRoute(o.optString("backdrop")),
                progress = if (o.has("progress")) o.optDouble("progress").toFloat() else null,
                lastWatched = o.optLong("engaged"),
            )
        }
    }

    private const val ART_PREFIX = "http://tvos.invalid/art/"
    private fun artFromRoute(route: String): String? = runCatching {
        if (!route.startsWith(ART_PREFIX)) null
        else String(android.util.Base64.decode(route.removePrefix(ART_PREFIX), android.util.Base64.URL_SAFE))
    }.getOrNull()

    /** Reads the installed apps and their labels: slow (30 apps on a Fire TV take a while), so never on the page's thread while a copy exists. */
    internal fun buildAppList(ctx: Context): List<Pair<ResolveInfo, String>> = run {
            val q = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
            // Some apps declare only LAUNCHER: add the Fire TV defaults and the user's explicit choices.
            val launcherPkgs = mutableSetOf("com.amazon.venezia", "com.audible.application.firetv")
            val savedOrder = runCatching {
                val raw = ctx.getSharedPreferences("page", Context.MODE_PRIVATE).getString("tvhome.order.tv", null)
                raw?.let { org.json.JSONObject(it).optJSONArray("packages") }
            }.getOrNull()
            val shown = runCatching {
                home(ctx).getString("config", null)?.let { JSONObject(it).optJSONObject("home")?.optJSONArray("show_packages") }
            }.getOrNull()
            listOfNotNull(savedOrder, shown).forEach { packages ->
                for (i in 0 until packages.length()) packages.optString(i).takeIf { it.isNotEmpty() }?.let(launcherPkgs::add)
            }
            val extra = launcherPkgs.flatMap {
                ctx.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(it), 0)
            }
            (ctx.packageManager.queryIntentActivities(q, 0) + extra)
                .filter { it.activityInfo.packageName != ctx.packageName }
                .distinctBy { it.activityInfo.packageName }
                .map { it to it.loadLabel(ctx.packageManager).toString() }
                .sortedBy { it.second.lowercase() }
    }


    /** The picture addresses the Watch Next list gave us: the only ones the art route will fetch. */
    internal val watchNextArtSeen = java.util.Collections.synchronizedSet(HashSet<String>())

    /** A Keep watching picture as the page asks for it: through the art route, which fetches only addresses seen here. */
    private fun artRoute(art: String): String = "http://tvos.invalid/art/" + android.util.Base64.encodeToString(
        art.toByteArray(), android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)

    // Apps that put nothing in Watch Next but publish what you are part way through as a home screen
    // channel of their own (Android TV's preview channels): package to that channel's internal
    // provider id, which does not change with the TV's language. Stremio (com.stremio.one) keeps a
    // "Continue Watching" channel. Read the same way as Watch Next: the TV provider, READ_TV_LISTINGS,
    // read only, no account. Their cards have ids "ch:<the app's own id for the item>".
    internal val CONTINUE_CHANNELS = mapOf("com.stremio.one" to "continue_watching_channel")
    internal val TV_CHANNELS by lazy { android.net.Uri.parse("content://android.media.tv/channel") }
    internal val PREVIEW_PROGRAMS by lazy { android.net.Uri.parse("content://android.media.tv/preview_program") }
    internal val CHANNEL_CARD = "ch:"
    /** The app's own id for a channel item (Stremio: the IMDb id), as a card id carries it. */
    internal val CHANNEL_ITEM = Regex("[A-Za-z0-9._-]{1,100}")


    internal fun readWatchNext(ctx: Context): JSONArray {
        val out = JSONArray()
        if (ctx.checkSelfPermission(READ_TV) != PackageManager.PERMISSION_GRANTED) return out
        try {
            val homeCfg = try {
                val raw = home(ctx).getString("config", null)
                if (raw != null) JSONObject(raw).optJSONObject("home") else null
            } catch (e: Exception) {
                null
            }
            val skipSet = HashSet<String>().apply {
                homeCfg?.optJSONArray("skip_watch_next")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val p = arr.optString(i)?.trim()
                        if (!p.isNullOrEmpty()) add(p)
                    }
                }
            }
            val perAppLimit = (homeCfg?.optInt("watch_next_per_app", 5) ?: 5).coerceIn(1, 20)
            val hiddenIds = home(ctx).getStringSet("hidden_watch_next_ids", emptySet()) ?: emptySet()

            val cols = arrayOf("_id", "package_name", "title", "episode_title", "season_display_number",
                "episode_display_number", "poster_art_uri", "thumbnail_uri", "last_playback_position_millis",
                "duration_millis", "last_engagement_time_utc_millis")
            ctx.contentResolver.query(WATCH_NEXT, cols, null, null, "last_engagement_time_utc_millis DESC")?.use { c ->
                val perApp = HashMap<String, Int>()
                while (c.moveToNext() && out.length() < 20) {
                    val rowId = c.getLong(0).toString()
                    val pkg = c.getString(1) ?: continue
                    val label = try {
                        ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString()
                    } catch (e: Exception) { pkg }
                    val rawTitle = c.getString(2) ?: ""
                    val effectiveTitle = if (rawTitle.isNotBlank()) rawTitle else label
                    if (rowId in hiddenIds || "$pkg|$effectiveTitle" in hiddenIds || (rawTitle.isNotBlank() && "$pkg|$rawTitle" in hiddenIds)) continue
                    if (pkg == ctx.packageName || pkg in skipSet) continue
                    val n = (perApp[pkg] ?: 0) + 1
                    if (n > perAppLimit) continue
                    perApp[pkg] = n
                    val art = c.getString(7)?.takeIf { it.isNotBlank() } ?: c.getString(6)?.takeIf { it.isNotBlank() }
                    if (art != null) watchNextArtSeen.add(art)
                    val pos = c.getLong(8)
                    val dur = c.getLong(9)
                    out.put(JSONObject().apply {
                        put("id", c.getLong(0).toString())
                        put("wn", true)
                        put("title", c.getString(2) ?: label)
                        put("episode_title", c.getString(3) ?: "")
                        put("season", c.getString(4) ?: "")
                        put("episode", c.getString(5) ?: "")
                        if (art != null) put("backdrop", artRoute(art))
                        if (dur > 0 && pos > 0) put("progress", (pos.toDouble() / dur).coerceIn(0.0, 1.0))
                        put("app", JSONObject().put("package", pkg).put("name", label))
                        // for the bridge (POST /api/watch-next): which app, and when it was last watched,
                        // to name a play the app itself gave no title for (Netflix, issue #23)
                        put("package", pkg)
                        put("engaged", c.getLong(10))
                    })
                }
            }
            // and the apps whose Continue Watching is a home screen channel (Stremio), newest first together
            val channel = channelCards(ctx, skipSet, perAppLimit, hiddenIds)
            if (channel.isNotEmpty()) {
                val all = (0 until out.length()).map { out.getJSONObject(it) } + channel
                return JSONArray().apply { all.sortedByDescending { it.optLong("engaged") }.take(20).forEach { put(it) } }
            }
        } catch (e: Exception) {
            // no provider or no permission: an empty row, never a crash
        }
        return out
    }

    /** The channels of the apps in CONTINUE_CHANNELS that are on this TV: channel id to its app. */
    internal fun continueChannels(ctx: Context): Map<Long, String> {
        val out = LinkedHashMap<Long, String>()
        if (Build.VERSION.SDK_INT < 26) return out   // preview channels came with Android 8
        ctx.contentResolver.query(TV_CHANNELS, arrayOf("_id", "package_name", "internal_provider_id"), null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val pkg = c.getString(1) ?: continue
                if (CONTINUE_CHANNELS[pkg] == c.getString(2)) out[c.getLong(0)] = pkg
            }
        }
        return out
    }

    internal fun programsOf(channel: Long) =
        PREVIEW_PROGRAMS.buildUpon().appendQueryParameter("channel", channel.toString()).build()

    /**
     * Keep watching cards from the apps in CONTINUE_CHANNELS: the programs of their own channel, in
     * the app's order. A card's id is the app's own id for the item ("ch:tt0238784"), because the
     * app rewrites its channel whenever it changes, with new program ids. A channel program has no
     * "last watched" time, so the time a card was first seen as it is now (its episode and how far
     * in) stands in for one, to place the row among the Watch Next cards: what was just watched
     * moves the row to the front. Inside the row the app's own order wins.
     */
    private fun channelCards(ctx: Context, skip: Set<String>, perAppLimit: Int, hidden: Set<String>): List<JSONObject> {
        val channels = continueChannels(ctx).filterValues { it !in skip }
        if (channels.isEmpty()) return emptyList()
        val before = home(ctx).getString("channel_cards_seen", null)
        val seen = try { JSONObject(before ?: "{}") } catch (e: Exception) { JSONObject() }
        val now = System.currentTimeMillis()
        val kept = JSONObject()
        val out = ArrayList<JSONObject>()
        val cols = arrayOf("title", "episode_title", "season_display_number", "episode_display_number",
            "poster_art_uri", "thumbnail_uri", "last_playback_position_millis", "duration_millis", "internal_provider_id")
        for ((channel, pkg) in channels) {
            val label = try {
                ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString()
            } catch (e: Exception) { pkg }
            ctx.contentResolver.query(programsOf(channel), cols, null, null, "_id ASC")?.use { c ->
                var place = 0
                var shown = 0
                var newer = Long.MAX_VALUE   // the app's own order wins inside its row
                while (c.moveToNext()) {
                    val title = c.getString(0)?.takeIf { it.isNotBlank() } ?: continue
                    val item = c.getString(8)?.takeIf { CHANNEL_ITEM.matches(it) } ?: continue
                    val key = "$pkg|$item"
                    val state = listOf(c.getString(2), c.getString(3), c.getLong(6)).joinToString(":")
                    val was = seen.optJSONObject(key)
                    val first = if (was != null && was.optString("state") == state) was.optLong("t") else now - place
                    place++
                    kept.put(key, JSONObject().put("state", state).put("t", first))
                    val engaged = minOf(first, newer - 1)
                    newer = engaged
                    val id = CHANNEL_CARD + item
                    if (id in hidden || "$pkg|$title" in hidden || ++shown > perAppLimit) continue
                    val art = c.getString(5)?.takeIf { it.isNotBlank() } ?: c.getString(4)?.takeIf { it.isNotBlank() }
                    if (art != null) watchNextArtSeen.add(art)
                    val pos = c.getLong(6)
                    val dur = c.getLong(7)
                    out.add(JSONObject().apply {
                        put("id", id)
                        put("wn", true)
                        put("title", title)
                        put("episode_title", c.getString(1) ?: "")
                        put("season", c.getString(2) ?: "")
                        put("episode", c.getString(3) ?: "")
                        if (art != null) put("backdrop", artRoute(art))
                        if (dur > 0 && pos > 0) put("progress", (pos.toDouble() / dur).coerceIn(0.0, 1.0))
                        put("app", JSONObject().put("package", pkg).put("name", label))
                        put("package", pkg)
                        put("engaged", engaged)
                    })
                }
            }
        }
        val after = kept.toString()
        if (after != before) home(ctx).edit().putString("channel_cards_seen", after).apply()
        return out
    }
}
