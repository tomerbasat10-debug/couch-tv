package app.couchtv.launcher.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HomeDataTest {
    private fun app(p: String, l: String = p) = AppEntry(p, l, false)

    @Test fun dockFollowsOrderThenRest() {
        val apps = listOf(app("z.app", "Zed"), app("com.netflix.ninja", "Netflix"), app("com.google.android.youtube.tv", "YouTube"),
            app("a.app", "Alpha"), app("com.android.vending", "Store"))
        val d = HomeData.dock(apps, listOf("z.app", "a.app"), emptySet()).map { it.pkg }
        // ordered first, then the web default: YouTube, Netflix; the Store is TUCKED (More apps only), as in the web
        assertEquals(listOf("z.app", "a.app", "com.google.android.youtube.tv", "com.netflix.ninja"), d)
    }

    @Test fun dockSkipsUninstalledAndHidden() {
        val apps = (1..12).map { app("p$it", "App%02d".format(it)) }
        val d = HomeData.dock(apps, listOf("gone.pkg", "p3", "p5"), setOf("p5", "p1"))
        assertEquals(10, d.size)
        assertEquals("p3", d[0].pkg)
        assertEquals(false, d.any { it.pkg == "gone.pkg" || it.pkg == "p5" || it.pkg == "p1" })
        assertEquals(listOf("p3", "p2", "p4", "p6"), d.take(4).map { it.pkg })
    }

    @Test fun topShelfPicksLatestForPackage() {
        val s = listOf(ShowEntry("1", "a", "Old", null, null, 10), ShowEntry("2", "b", "Other", null, null, 99),
            ShowEntry("3", "a", "New", "u", 0.5f, 50))
        assertEquals("3", HomeData.topShelf(s, "a")?.id)
        assertNull(HomeData.topShelf(s, "c"))
    }

    @Test fun tuckedAppsStayOutOfTheDockUnlessMovedThere() {
        val apps = listOf(app("a.app", "Alpha"), app("com.spotify.tv.android", "Spotify"), app("x.live", "Live TV"), app("z.app", "Zed"))
        assertEquals(listOf("a.app", "z.app"), HomeData.dock(apps, emptyList(), emptySet()).map { it.pkg })
        val all = HomeData.arrange(apps, emptyList(), emptySet())
        assertEquals(2, all.line)
        assertEquals(listOf("a.app", "z.app"), all.items.take(2).map { it.pkg })   // tucked ones follow, behind More apps
        // the person moved Spotify into the Dock: the saved line keeps it there
        val moved = HomeData.arrange(apps, listOf("com.spotify.tv.android", "a.app", "z.app"), emptySet(), line = 2)
        assertEquals(listOf("com.spotify.tv.android", "a.app"), moved.items.take(moved.line).map { it.pkg })
        assertEquals(true, moved.items.drop(moved.line).any { it.pkg == "z.app" })
    }
}
