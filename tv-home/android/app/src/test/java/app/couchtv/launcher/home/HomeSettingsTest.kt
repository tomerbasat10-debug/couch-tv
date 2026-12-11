package app.couchtv.launcher.home

import android.app.Application
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class HomeSettingsTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()

    @Before fun clean() {
        ctx.getSharedPreferences("page", Context.MODE_PRIVATE).edit().clear().commit()
        ctx.getSharedPreferences("home", Context.MODE_PRIVATE).edit().clear().commit()
        HomeConfig.resetForTest()
        HomeConfig.bundledText = { null }   // the built-in config.js would bring this machine's config.json in
    }

    @org.junit.After fun reset() = HomeConfig.resetForTest()

    private fun page(key: String, value: String) =
        ctx.getSharedPreferences("page", Context.MODE_PRIVATE).edit().putString(key, value).commit()

    private fun config(json: String) =
        ctx.getSharedPreferences("home", Context.MODE_PRIVATE).edit().putString("config", json).commit()

    private fun st(s: String) = page("tvhome.settings", """{"s":$s,"updated":1,"pending":false}""")

    @Test fun readsClock24FromConfigWhenNoSt() {
        config("""{"home":{"clock":"24h"}}""")
        assertTrue(HomeSettings.read(ctx).clock24)
    }

    @Test fun stOverridesConfig() {
        config("""{"home":{"clock":"24h"}}""")
        st("""{"clock":"12h"}""")
        assertFalse(HomeSettings.read(ctx).clock24)
    }

    @Test fun missingOrCorruptSettingsGiveDefaults() {
        assertEquals(HomeSettings.DEFAULT, HomeSettings.read(ctx))
        page("tvhome.settings", """{"s": []}""")
        assertEquals(HomeSettings.DEFAULT, HomeSettings.read(ctx))
        page("tvhome.settings", "\"not json\"")
        assertEquals(HomeSettings.DEFAULT, HomeSettings.read(ctx))
        page("tvhome.settings", "not json")
        config("{{{ nope")
        assertEquals(HomeSettings.DEFAULT, HomeSettings.read(ctx))
        assertTrue(HomeSettings.dockOrder(ctx).isEmpty())
        assertTrue(HomeSettings.people(ctx).isEmpty())
        assertNull(HomeSettings.who(ctx))
    }

    @Test fun quickDropsJsOnlyButtons() {
        // app.js ids: sleep, picture, look, ..., input, screensaver, screen_off
        st("""{"quick":["sleep","look","picture","input"]}""")
        assertEquals(listOf(Quick.SLEEP, Quick.INPUTS), HomeSettings.read(ctx).quick)
        st("""{"quick":["screen_off","screensaver","sleep","sleep"]}""")
        assertEquals(listOf(Quick.SCREEN_OFF, Quick.SCREENSAVER, Quick.SLEEP), HomeSettings.read(ctx).quick)
    }

    @Test fun quickFallsBackToTheTvInConfig() {
        config("""{"default_tv":"a","tvs":[{"id":"a","quick":["input","sleep"]}]}""")
        assertEquals(listOf(Quick.INPUTS, Quick.SLEEP), HomeSettings.read(ctx).quick)
    }

    @Test fun aerialsIsDefaultBackground() {
        assertEquals(Background.AERIALS, HomeSettings.read(ctx).background)
        st("""{"background":"silk"}""")
        assertEquals(Background.SILK, HomeSettings.read(ctx).background)
        st("""{"background":"whatever"}""")
        assertEquals(Background.AERIALS, HomeSettings.read(ctx).background)
    }

    @Test fun shabbatOffUnlessChosen() {
        var s = HomeSettings.read(ctx)
        assertFalse(s.shabbat)
        assertTrue(s.shabbatLook)
        config("""{"home":{"shabbat":true,"shabbat_look":false}}""")
        s = HomeSettings.read(ctx)
        assertTrue(s.shabbat); assertFalse(s.shabbatLook)
        st("""{"shabbat":false,"shabbat_look":true}""")
        s = HomeSettings.read(ctx)
        assertFalse(s.shabbat); assertTrue(s.shabbatLook)
    }

    @Test fun hiddenLanguageAndWeather() {
        config("""{"home":{"hide_packages":["a.b"],"language":"he"},"weather":{"lat":1.5,"lon":2.5,"place":"Sydney","timezone":"Australia/Sydney"}}""")
        var s = HomeSettings.read(ctx)
        assertEquals(setOf("a.b"), s.hidden)
        assertEquals("he", s.language)
        assertEquals(Place(1.5, 2.5, "Sydney", "Australia/Sydney"), s.weather)
        st("""{"hidden_apps":["c.d"],"lang":"en","place":{"lat":3,"lon":4,"name":"Haifa","area":"IL","timezone":"Asia/Jerusalem"}}""")
        s = HomeSettings.read(ctx)
        assertEquals(setOf("a.b", "c.d"), s.hidden)
        assertEquals("en", s.language)
        assertEquals(Place(3.0, 4.0, "Haifa, IL", "Asia/Jerusalem"), s.weather)
    }

    @Test fun dockOrderRead() {
        page("tvhome.order.tv", """{"line":1,"packages":["x.y","z.w"],"pending":false}""")
        assertEquals(listOf("x.y", "z.w"), HomeSettings.dockOrder(ctx))
    }

    private val kept = """{"people":[{"id":"p1","name":"Tomer"},{"id":"p2","name":"Ann"}],"pending":%s}"""
    private val cfgPeople = """{"people":[{"id":"p1","name":"Ann"},{"id":"p2","name":"Bob"}]}"""

    @Test fun pendingKeptListWins() {
        page("tvhome.people.list", kept.format("true")); config(cfgPeople)
        assertEquals(listOf("Tomer", "Ann"), HomeSettings.people(ctx, alone = false))
    }

    @Test fun withABridgeANonPendingKeptListLosesToConfig() {
        page("tvhome.people.list", kept.format("false")); config(cfgPeople)
        assertEquals(listOf("Ann", "Bob"), HomeSettings.people(ctx, alone = false))
    }

    @Test fun aloneTheKeptListWins() {
        page("tvhome.people.list", kept.format("false")); config(cfgPeople)
        assertEquals(listOf("Tomer", "Ann"), HomeSettings.people(ctx, alone = true))
    }

    @Test fun peopleFallBackToConfigWhenNothingKept() {
        config(cfgPeople)
        assertEquals(listOf("Ann", "Bob"), HomeSettings.people(ctx, alone = true))
    }

    @Test fun peopleOrderReorders() {
        config(cfgPeople)
        page("tvhome.people.order", """{"ids":["p2","p1"],"pending":true}""")
        assertEquals(listOf("Bob", "Ann"), HomeSettings.people(ctx, alone = false))
        page("tvhome.people.order", """{"ids":["p2"],"pending":false}""")
        assertEquals(listOf("Ann", "Bob"), HomeSettings.people(ctx, alone = false))   // bridge has it: ignored
        assertEquals(listOf("Bob", "Ann"), HomeSettings.people(ctx, alone = true))    // alone: always
    }

    @Test fun whoRoundTrips() {
        assertNull(HomeSettings.who(ctx))
        HomeSettings.setWho(ctx, "Ann")
        assertEquals("Ann", HomeSettings.who(ctx))
    }

    // ---- write (native settings, 11 Dec): the web's own record, {"s": ..., "updated": ms, "pending": true} ----

    private fun record(): org.json.JSONObject =
        org.json.JSONObject(ctx.getSharedPreferences("page", Context.MODE_PRIVATE).getString("tvhome.settings", null)!!)

    @Test fun writeKeepsOtherKeys() {
        st("""{"look":"night","photos":[1]}""")
        HomeSettings.write(ctx, "clock", "24h")
        val r = record(); val s = r.getJSONObject("s")
        assertEquals("night", s.getString("look"))
        assertEquals(1, s.getJSONArray("photos").length())
        assertEquals("24h", s.getString("clock"))
        assertTrue(r.getBoolean("pending"))
        assertTrue(r.getLong("updated") > 1)
        assertTrue(HomeSettings.read(ctx).clock24)
    }

    @Test fun writeOnGarbage() {
        page("tvhome.settings", "not json")
        HomeSettings.write(ctx, "shabbat", true)
        assertTrue(HomeSettings.read(ctx).shabbat)
    }

    @Test fun writeWithNoRecordAtAll() {
        HomeSettings.write(ctx, "wx_unit", "f")
        assertTrue(HomeSettings.read(ctx).fahrenheit)
    }

    @Test fun writeNullRemoves() {
        st("""{"background":"silk"}""")
        HomeSettings.write(ctx, "background", null)
        assertEquals(Background.AERIALS, HomeSettings.read(ctx).background)
        assertFalse(record().getJSONObject("s").has("background"))
    }

    @Test fun writeList() {
        HomeSettings.write(ctx, "quick", listOf("sleep", "input"))
        assertEquals(listOf(Quick.SLEEP, Quick.INPUTS), HomeSettings.read(ctx).quick)
    }
}
