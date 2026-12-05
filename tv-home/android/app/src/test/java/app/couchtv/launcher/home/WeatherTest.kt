package app.couchtv.launcher.home

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class WeatherTest {
    @get:Rule val tmp = TemporaryFolder()
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private val rosh = Place(32.0853, 34.7818, "Tel Aviv", "Asia/Jerusalem")

    // Hand-written from open-meteo's documented `current` block shape (no network was used).
    private val fixture = """{"latitude":32.1,"longitude":34.96,"generationtime_ms":0.05,"utc_offset_seconds":7200,
        "timezone":"Asia/Jerusalem","timezone_abbreviation":"GMT+2","elevation":70.0,
        "current_units":{"time":"iso8601","interval":"seconds","temperature_2m":"°C","weather_code":"wmo code","is_day":""},
        "current":{"time":"2026-12-05T14:15","interval":900,"temperature_2m":21.6,"weather_code":2,"is_day":1}}"""

    @Before fun direct() { Weather.resetForTest(); Weather.executor = java.util.concurrent.Executor { it.run() } }
    @After fun reset() = Weather.resetForTest()

    private fun cache() = HomeCache(File(tmp.root, "home"))
    private val offline: (String) -> String = { throw java.io.IOException("offline") }

    @Test fun urlMatchesWebQuery() {
        val u = Weather.url(rosh)
        assertTrue(u, u.startsWith("https://api.open-meteo.com/v1/forecast?"))
        assertTrue(u, u.contains("latitude=32.0853"))
        assertTrue(u, u.contains("longitude=34.7818"))
        assertTrue(u, u.contains("current=temperature_2m,weather_code,is_day"))
        assertTrue(u, u.contains("timezone=Asia%2FJerusalem"))
        assertTrue(u, u.contains("forecast_days=1"))
        assertTrue(Weather.url(rosh.copy(tz = "")).contains("timezone=auto"))
    }

    @Test fun parsesCurrent() {
        val n = Weather.parse(fixture, 123L)!!
        assertEquals(22, n.tempC)
        assertEquals(2, n.code)
        assertEquals(123L, n.at)
    }

    @Test fun parseGarbageIsNull() {
        assertNull(Weather.parse("{not json"))
        assertNull(Weather.parse("{}"))
        assertNull(Weather.parse("""{"current":{"temperature_2m":"x"}}"""))
        assertNull(Weather.parse(""))
    }

    @Test fun loadOfflineReturnsCache() {
        val c = cache()
        assertNull(Weather.load(ctx, rosh, c, fetch = offline, now = { 10_000_000L }))
        c.put("weather", Weather.toCache(rosh, Now(19, 3, 0L)))
        val done = CountDownLatch(1)
        val got = Weather.load(ctx, rosh, c, onFresh = { done.countDown() }, fetch = offline, now = { 10_000_000L })
        assertEquals(Now(19, 3, 0L), got)
        assertTrue(!done.await(300, TimeUnit.MILLISECONDS))
        assertEquals(Now(19, 3, 0L), Weather.load(ctx, rosh, c, fetch = offline, now = { 10_000_000L }))
    }

    @Test fun staleCacheRefreshesInBackgroundAndFreshOneDoesNot() {
        val c = cache()
        c.put("weather", Weather.toCache(rosh, Now(19, 3, 0L)))
        val done = CountDownLatch(1)
        var fresh: Now? = null
        val got = Weather.load(ctx, rosh, c, onFresh = { fresh = it; done.countDown() }, fetch = { fixture }, now = { 31 * 60_000L })
        assertEquals(19, got!!.tempC)
        assertTrue(done.await(5, TimeUnit.SECONDS))
        assertEquals(22, fresh!!.tempC)
        assertEquals(31 * 60_000L, fresh!!.at)
        assertEquals(22, Weather.load(ctx, rosh, c, fetch = { error("no fetch") }, now = { 32 * 60_000L })!!.tempC)
        assertNotNull(c.get("weather"))
    }

    @Test fun cacheForOtherPlaceIsIgnored() {
        val c = cache()
        c.put("weather", Weather.toCache(rosh.copy(lat = 1.0), Now(5, 0, 0L)))
        assertNull(Weather.load(ctx, rosh, c, fetch = offline, now = { 1L }))
    }

    @Test fun throwingOnFreshDoesNotCrashAndCacheIsWritten() {
        val c = cache()
        val got = Weather.load(ctx, rosh, c, onFresh = { throw IllegalStateException("view gone") }, fetch = { fixture }, now = { 5L })
        assertNull(got)
        assertEquals(22, Weather.load(ctx, rosh, c, fetch = { error("no fetch") }, now = { 6L })!!.tempC)
    }
}
