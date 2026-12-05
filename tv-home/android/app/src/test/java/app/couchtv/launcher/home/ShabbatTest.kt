package app.couchtv.launcher.home

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.time.OffsetDateTime

@RunWith(RobolectricTestRunner::class)
class ShabbatTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun ms(s: String) = OffsetDateTime.parse(s).toInstant().toEpochMilli()
    private val tz = "Asia/Jerusalem"

    // Same fixture as tests/test_shabbat.js
    private val allenhurst = """{"title":"Hebcal","location":{"tzid":"America/New_York"},"items":[
      {"title":"Candle lighting: 4:13pm","date":"2026-11-27T16:13:00-05:00","category":"candles","memo":"Parashat Vayishlach"},
      {"title":"Parashat Vayishlach","date":"2026-11-28","category":"parashat"},
      {"title":"Havdalah: 5:16pm","date":"2026-11-28T17:16:00-05:00","category":"havdalah"}]}"""

    // Hand-written Jerusalem week (Friday 2026-12-04)
    private val jerusalem = """{"items":[
      {"title":"Candle lighting: 4:18pm","date":"2026-12-04T16:18:00+02:00","category":"candles"},
      {"title":"Parashat Vayishlach","date":"2026-12-05","category":"parashat"},
      {"title":"Havdalah: 5:20pm","date":"2026-12-05T17:20:00+02:00","category":"havdalah"}]}"""

    private fun cache() = HomeCache(File(tmp.root, "home"))
    @Before fun direct() { Shabbat.resetForTest(); Shabbat.executor = java.util.concurrent.Executor { it.run() } }
    @After fun reset() = Shabbat.resetForTest()

    // ---- ported from test_shabbat.js ----
    @Test fun readsTimesAndParasha() {
        val t = Shabbat.read(allenhurst)!!
        assertEquals(ms("2026-11-27T16:13:00-05:00"), t.candles)
        assertEquals(ms("2026-11-28T17:16:00-05:00"), t.havdalah)
        assertEquals("Parashat Vayishlach", t.parasha)
    }

    @Test fun holidayNamesTheWeekWhenNoParasha() {
        val t = Shabbat.read("""{"items":[
          {"title":"Candle lighting: 6:40pm","date":"2026-09-11T18:40:00-04:00","category":"candles"},
          {"title":"Rosh Hashana 5787","date":"2026-09-12","category":"holiday","subcat":"major"},
          {"title":"Havdalah: 7:45pm","date":"2026-09-13T19:45:00-04:00","category":"havdalah"}]}""")!!
        assertEquals("Rosh Hashana 5787", t.parasha)
    }

    @Test fun parashaWinsOverHoliday() {
        val t = Shabbat.read("""{"items":[
          {"category":"candles","date":"2026-09-11T18:40:00-04:00"},
          {"category":"holiday","subcat":"major","title":"Rosh Hashana 5787"},
          {"category":"parashat","title":"Parashat Noach"},
          {"category":"havdalah","date":"2026-09-12T19:45:00-04:00"}]}""")!!
        assertEquals("Parashat Noach", t.parasha)
    }

    @Test fun badAndEmptyAnswersAreNull() {
        assertNull(Shabbat.read("null"))
        assertNull(Shabbat.read("{}"))
        assertNull(Shabbat.read("""{"items":[{"category":"parashat","title":"Parashat Noach"}]}"""))
        assertNull(Shabbat.read("not json"))
        assertNull(Shabbat.read("x".repeat(300000)))
        assertNotNull(Shabbat.read(allenhurst))
    }

    @Test fun readGarbageIsNull() {
        assertNull(Shabbat.read(""))
        assertNull(Shabbat.read("[1,2]"))
        assertNull(Shabbat.read("""{"items":"x"}"""))
        assertNull(Shabbat.read("""{"items":[1,null,"a"]}"""))
    }

    @Test fun parashaIsPlainCappedText() {
        val t = Shabbat.read("""{"items":[
          {"title":"x","date":"2026-11-27T16:13:00-05:00","category":"candles"},
          {"title":"<img src=x onerror=alert(1)>${"P".repeat(200)}","date":"2026-11-28","category":"parashat"},
          {"category":"havdalah","date":"2026-11-28T17:16:00-05:00"}]}""")!!
        assertTrue(t.parasha!!.length <= 40)
    }

    @Test fun noHavdalahNoSpan() {
        assertNull(Shabbat.read("""{"items":[{"category":"candles","date":"2026-11-27T16:13:00-05:00"}]}"""))
    }

    @Test fun spanTooLongIsNotBelieved() {
        assertNull(Shabbat.read("""{"items":[{"category":"candles","date":"2026-11-27T16:13:00-05:00"},
          {"category":"havdalah","date":"2026-12-05T17:16:00-05:00"}]}"""))
    }

    @Test fun noOffsetNoSpan() {
        assertNull(Shabbat.read("""{"items":[{"category":"candles","date":"2026-11-27 16:13"},
          {"category":"havdalah","date":"2026-11-28T17:16:00-05:00"}]}"""))
        assertNull(Shabbat.read("""{"items":[{"category":"candles","date":"2026-11-27T16:13:00"},
          {"category":"havdalah","date":"2026-11-28T17:16:00-05:00"}]}"""))
    }

    @Test fun lookOnPerSpanRules() {
        val t = Shabbat.read(allenhurst)!!
        assertTrue(Shabbat.lookOn(ms("2026-11-27T20:00:00-05:00"), t))
        assertTrue(Shabbat.lookOn(ms("2026-11-28T17:15:00-05:00"), t))
        assertFalse(Shabbat.lookOn(ms("2026-11-28T17:16:00-05:00"), t))
        assertFalse(Shabbat.lookOn(ms("2026-11-27T16:12:00-05:00"), t))
        assertTrue(Shabbat.lookOn(ms("2026-11-27T16:13:00-05:00"), t))
    }

    @Test fun urlMatchesWeb() {
        assertEquals("https://www.hebcal.com/shabbat?cfg=json&latitude=40.237&longitude=-74.0018&M=on&tzid=America%2FNew_York&b=18",
            Shabbat.url(Place(40.237, -74.0018, "x", "America/New_York")))
        assertEquals("https://www.hebcal.com/shabbat?cfg=json&latitude=40.237&longitude=-74.0018&M=on&b=18",
            Shabbat.url(Place(40.237, -74.0018, "x", "auto")))
        assertFalse(Shabbat.url(Place(1.0, 2.0, "x", "x&y=1")).contains("tzid"))
        assertEquals("", Shabbat.url(Place(95.0, 2.0, "x", "auto")))
        assertEquals("", Shabbat.url(Place(Double.NaN, 2.0, "x", "auto")))
        assertTrue(Shabbat.url(Place(32.0, 35.0, "x", "")).contains("latitude=32&longitude=35&M=on&b=18"))
    }

    // ---- the brief's cases ----
    @Test fun cardShowsFridayMorningJerusalem() {
        val t = Shabbat.read(jerusalem)!!
        assertEquals(ms("2026-12-04T16:18:00+02:00"), t.candles)
        assertTrue(Shabbat.showCard(ms("2026-12-04T09:00:00+02:00"), t, tz))
        assertFalse(Shabbat.lookOn(ms("2026-12-04T09:00:00+02:00"), t))
        assertTrue(Shabbat.showCard(ms("2026-12-05T12:00:00+02:00"), t, tz))
        assertFalse(Shabbat.showCard(ms("2026-12-05T17:20:00+02:00"), t, tz))
    }

    @Test fun lookOnBetweenCandlesAndHavdalah() {
        val t = Shabbat.read(jerusalem)!!
        assertFalse(Shabbat.lookOn(ms("2026-12-04T16:17:00+02:00"), t))
        assertTrue(Shabbat.lookOn(ms("2026-12-04T16:18:00+02:00"), t))
        assertTrue(Shabbat.lookOn(ms("2026-12-05T10:00:00+02:00"), t))
        assertFalse(Shabbat.lookOn(ms("2026-12-05T17:20:00+02:00"), t))
    }

    @Test fun nothingOnTuesday() {
        val t = Shabbat.read(jerusalem)!!
        val tue = ms("2026-12-08T12:00:00+02:00")
        assertFalse(Shabbat.lookOn(tue, t))
        assertFalse(Shabbat.showCard(tue, t, tz))   // this week's times have ended; the hourly refresh brings the next
        val nextWeek = ShabbatTimes(t.candles + 7 * 86_400_000L, t.havdalah + 7 * 86_400_000L, null)
        assertTrue(Shabbat.showCard(tue, nextWeek, tz))
        assertFalse(Shabbat.lookOn(tue, nextWeek))
    }

    // ---- loader ----
    @Test fun loadCachesAndFiresOnFresh() {
        val p = Place(31.78, 35.22, "J", tz)
        val c = cache()
        var fired: ShabbatTimes? = null
        var calls = 0
        val fetch: (String) -> String = { calls++; jerusalem }
        val t0 = ms("2026-12-04T09:00:00+02:00")
        assertNull(Shabbat.load(p, c, { fired = it }, fetch) { t0 })
        assertEquals("Parashat Vayishlach", fired!!.parasha)
        assertEquals(1, calls)
        assertEquals(fired, Shabbat.load(p, c, null, fetch) { t0 + 59 * 60_000L })
        assertEquals(1, calls)
        assertNotNull(Shabbat.load(p, c, null, fetch) { t0 + 61 * 60_000L })
        assertEquals(2, calls)
    }

    @Test fun failedRefreshKeepsCache() {
        val p = Place(31.78, 35.22, "J", tz)
        val c = cache()
        val t0 = ms("2026-12-04T09:00:00+02:00")
        Shabbat.load(p, c, null, { jerusalem }) { t0 }
        var fired = false
        val got = Shabbat.load(p, c, { fired = true }, { throw java.io.IOException("offline") }) { t0 + 2 * 3600_000L }
        assertNotNull(got)
        assertFalse(fired)
        assertNotNull(Shabbat.load(p, c, { fired = true }, { "garbage" }) { t0 + 4 * 3600_000L })
        assertFalse(fired)
    }

    @Test fun otherPlaceIgnoresCache() {
        val c = cache()
        val t0 = ms("2026-12-04T09:00:00+02:00")
        Shabbat.load(Place(31.78, 35.22, "J", tz), c, null, { jerusalem }) { t0 }
        assertNull(Shabbat.load(Place(32.0, 34.0, "T", tz), c, null, { throw java.io.IOException() }) { t0 })
    }

    @Test fun throwingOnFreshDoesNotEscape() {
        val c = cache()
        Shabbat.load(Place(31.78, 35.22, "J", tz), c, { error("view gone") }, { jerusalem }) { 0L }
    }
}
