package app.couchtv.launcher.home

import app.couchtv.launcher.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Calendar
import java.util.TimeZone

class AerialPolicyTest {
    @get:Rule val tmp = TemporaryFolder()
    private val min = 60_000L
    private val jlm = TimeZone.getTimeZone("Asia/Jerusalem")

    @Test fun noStreamAfter15MinIdle() {
        val key = 1_000_000_000L
        assertTrue(AerialPolicy.mayStream(key, key))
        assertTrue(AerialPolicy.mayStream(key + 15 * min - 1, key))
        assertFalse(AerialPolicy.mayStream(key + 15 * min, key))
        assertFalse(AerialPolicy.mayStream(key + 3 * 60 * min, key))
    }

    @Test fun streamAgainAfterKey() {
        val first = 1_000_000_000L
        val now = first + 40 * min
        assertFalse(AerialPolicy.mayStream(now, first))
        assertTrue(AerialPolicy.mayStream(now, now))
        assertTrue(AerialPolicy.mayStream(now + 10 * min, now))
    }

    private fun at(h: Int, m: Int): Long = Calendar.getInstance(jlm).apply {
        clear(); set(2026, Calendar.DECEMBER, 5, h, m)
    }.timeInMillis

    @Test fun nightIs21To06Local() {
        assertFalse(AerialPolicy.isNight(at(20, 59), jlm))
        assertTrue(AerialPolicy.isNight(at(21, 0), jlm))
        assertTrue(AerialPolicy.isNight(at(23, 59), jlm))
        assertTrue(AerialPolicy.isNight(at(0, 0), jlm))
        assertTrue(AerialPolicy.isNight(at(5, 59), jlm))
        assertFalse(AerialPolicy.isNight(at(6, 0), jlm))
        assertFalse(AerialPolicy.isNight(at(12, 0), jlm))
        // the same instant is day in another zone: 21:30 in Jerusalem is 19:30 UTC
        assertFalse(AerialPolicy.isNight(at(21, 30), TimeZone.getTimeZone("UTC")))
    }

    @Test fun localDayFollowsTheZone() {
        val d = AerialPolicy.localDay(at(0, 30), jlm)
        assertEquals(d, AerialPolicy.localDay(at(23, 59), jlm))
        assertEquals(d - 1, AerialPolicy.localDay(at(0, 30), TimeZone.getTimeZone("UTC")))   // 22:30 UTC the day before
    }

    @Test fun stillIsLastFrameElseSilkByDay() {
        val f = File(tmp.root, "last.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        assertEquals(StillSource.Frame(f), BackgroundView.chooseStill(f, 7))
        val silks = (0 until 3).map { BackgroundView.chooseStill(null, it) }
        assertEquals(
            listOf(StillSource.Silk(R.drawable.silk_blue), StillSource.Silk(R.drawable.silk_ember), StillSource.Silk(R.drawable.silk_layers)),
            silks,
        )
        assertEquals(BackgroundView.chooseStill(null, 4), BackgroundView.chooseStill(null, 1))
        assertTrue(BackgroundView.chooseStill(null, -1) is StillSource.Silk)
        // a missing or empty file is no frame
        assertTrue(BackgroundView.chooseStill(File(tmp.root, "none.jpg"), 0) is StillSource.Silk)
        assertTrue(BackgroundView.chooseStill(File(tmp.root, "e.jpg").apply { writeBytes(ByteArray(0)) }, 0) is StillSource.Silk)
    }

    @Test fun cacheSizeIsAQuarterOfFreeUpTo1GbWith256MbWhenUnknown() {
        val mb = 1L shl 20
        assertEquals(256 * mb, AerialPolicy.cacheBytes(null, 0))
        assertEquals(256 * mb, AerialPolicy.cacheBytes(null, 900 * mb))
        assertEquals(1024 * mb, AerialPolicy.cacheBytes(8192 * mb, 0))
        assertEquals(125 * mb, AerialPolicy.cacheBytes(400 * mb, 100 * mb))   // counts what the cache holds
        assertTrue(AerialPolicy.cacheBytes(0, 0) >= 1)
    }
}
