package app.couchtv.launcher.home

import android.app.Application
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AerialCatalogueTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()

    private fun a(i: Int) = Aerial("id$i", "Label $i", "nature", "https://sylvan.apple.com/Videos/$i.mov")

    @Test fun catalogueParsesAsset() {
        val list = AerialCatalogue.load(ctx)
        assertEquals(114, list.size)
        assertEquals(list.size, list.map { it.id }.toSet().size)
        for (x in list) {
            assertTrue(x.id, x.id.isNotBlank())
            assertTrue(x.id, x.label.isNotBlank())
            assertTrue(x.id, x.category.isNotBlank())
            assertTrue(x.url, x.url.startsWith("https://sylvan.apple.com/"))
        }
        val liwa = list.first { it.id == "001C94AE-2BA4-4E77-A202-F7DE60E8B1C8" }
        assertEquals("Liwa", liwa.label)
        assertEquals("nature", liwa.category)
        assertTrue(liwa.url, liwa.url.endsWith("_2K_AVC.mov"))
        assertTrue(liwa.url4k ?: "none", liwa.url4k?.startsWith("https://sylvan.apple.com/") == true && liwa.url4k!!.endsWith("_4K_HEVC.mov"))
    }

    @Test fun fourKIsTheOtherCopyWithItsOwnCacheKey() {
        val x = AerialCatalogue.parse(
            """[{"id":"x","label":"L","category":"c","url":"https://s.apple.com/a_2K.mov","url4k":"https://s.apple.com/a_4K.mov"},
               {"id":"y","label":"L","category":"c","url":"https://s.apple.com/b_2K.mov","url4k":"http://s.apple.com/b_4K.mov"}]""")
        assertEquals("https://s.apple.com/a_2K.mov", x[0].at(false).url)
        assertEquals("https://s.apple.com/a_4K.mov", x[0].at(true).url)
        assertTrue(x[0].at(true).cacheKey != x[0].at(false).cacheKey)
        assertEquals(null, x[1].url4k)                                // not https: left out
        assertEquals("https://s.apple.com/b_2K.mov", x[1].at(true).url)   // no 4K copy: the 1080p one
    }

    @Test fun garbledJsonGivesEmpty() {
        assertTrue(AerialCatalogue.parse("not json").isEmpty())
        assertTrue(AerialCatalogue.parse("""[{"id":"x"}]""").isEmpty())
        assertEquals(1, AerialCatalogue.parse("""[{"id":"x","label":"L","category":"c","url":"https://sylvan.apple.com/a.mov"},7]""").size)
    }

    @Test fun nextAvoidsLastFive() {
        val list = (1..8).map(::a)
        val recent = listOf("id1", "id2", "id3", "id4", "id5", "id6")   // oldest first; the last five are id2..id6
        val seen = mutableSetOf<String>()
        for (seed in 0 until 300) {
            val n = AerialCatalogue.next(list, recent, Random(seed))
            assertFalse(n.id, n.id in recent.takeLast(5))
            seen += n.id
        }
        assertEquals(setOf("id1", "id7", "id8"), seen)   // id1 is older than the last five, so it may come back
    }

    @Test fun nextWithEverythingRecentTakesTheOldest() {
        val list = (1..3).map(::a)
        assertEquals("id2", AerialCatalogue.next(list, listOf("id1", "id2", "id3", "id1"), Random(1)).id)
        assertEquals("id1", AerialCatalogue.next(list.take(1), listOf("id1"), Random(1)).id)
    }

    @Test fun pickStreamsAnyButOfflineOnlyCached() {
        val list = (1..8).map(::a)
        val cached = setOf("id3", "id7")
        for (seed in 0 until 100) {
            val s = AerialCatalogue.pick(list, emptyList(), Random(seed), stream = true) { it.id in cached }
            assertNotNull(s)
            val o = AerialCatalogue.pick(list, emptyList(), Random(seed), stream = false) { it.id in cached }
            assertTrue(o!!.id, o.id in cached)
        }
        assertNull(AerialCatalogue.pick(list, emptyList(), Random(1), stream = false) { false })
        // the one cached item is replayed rather than nothing, even when it was just shown
        assertEquals("id3", AerialCatalogue.pick(list, listOf("id3"), Random(1), stream = false) { it.id == "id3" }!!.id)
    }
}
