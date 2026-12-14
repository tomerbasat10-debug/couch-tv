package app.couchtv.launcher.home

import android.app.Application
import android.content.Context
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SettingsModelTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()

    private class FakeEnv : SettingsEnv {
        val calls = ArrayList<String>()
        var wake = true
        var state = """{"current":"0.13.33","available":false,"latest":"","auto":false}"""
        var apps = listOf<Pair<String, String>>()
        override fun apps() = apps
        override fun wakeOn() = wake
        override fun setWakeOn(on: Boolean) { wake = on; calls.add("wake:$on") }
        override fun updateState() = state
        override fun checkUpdates() { calls.add("check") }
        override fun installUpdate() { calls.add("install") }
        override fun setUpdatesAuto(on: Boolean) { calls.add("auto:$on") }
        override fun openWeb(screen: String) { calls.add("web:$screen") }
        override fun openAndroidSettings(): Boolean { calls.add("android"); return true }
        override fun version() = "0.13.33"
        override fun changed() { calls.add("changed") }
    }

    private val env = FakeEnv()
    private fun model() = SettingsModel(ctx, env)

    @Before fun clean() {
        ctx.getSharedPreferences("page", Context.MODE_PRIVATE).edit().clear().commit()
        ctx.getSharedPreferences("home", Context.MODE_PRIVATE).edit().clear().commit()
        HomeConfig.resetForTest()
        HomeConfig.bundledText = { null }
    }

    @After fun reset() = HomeConfig.resetForTest()

    private fun st(s: String) = ctx.getSharedPreferences("page", Context.MODE_PRIVATE).edit()
        .putString("tvhome.settings", """{"s":$s,"updated":1,"pending":false}""").commit()

    private fun stored(): JSONObject = JSONObject(ctx.getSharedPreferences("page", Context.MODE_PRIVATE).getString("tvhome.settings", null)!!).getJSONObject("s")

    @Test fun rootHasEightTopicsInOrder() {
        val root = model().root()
        assertEquals(listOf("look", "weather", "apps", "quick", "shabbat", "people", "language", "tv"), root.map { it.id })
        assertTrue(root.all { it.kind == Kind.TOPIC })
    }

    @Test fun clockToggleWrites() {
        st("""{"clock":"12h"}""")
        assertEquals(Nav.Stay, model().press("clock"))
        assertTrue(HomeSettings.read(ctx).clock24)
        assertEquals(listOf("changed"), env.calls)
    }

    @Test fun backgroundChoice() {
        val m = model()
        assertEquals(Nav.Page(Topic.LOOK), m.pick("background", "silk"))
        assertEquals(Background.SILK, HomeSettings.read(ctx).background)
        m.pick("background", "aerials")
        assertFalse(stored().has("background"))
        assertEquals(listOf(true, false), m.sub("background").map { it.checked })
    }

    @Test fun androidSixOffersOnlySilk() {
        BackgroundView.aerialsSupported = { false }
        try {
            assertEquals(listOf("silk"), model().sub("background").map { it.id })
            assertEquals(listOf(true), model().sub("background").map { it.checked })
        } finally { BackgroundView.aerialsSupported = { true } }
    }

    @Test fun quickChecksToggleInOrder() {
        st("""{"quick":["sleep"]}""")
        val m = model()
        assertEquals(Nav.Sub("quick"), m.press("quick"))
        m.pick("quick", "screen_off"); m.pick("quick", "input")
        assertEquals(listOf(Quick.SLEEP, Quick.INPUTS, Quick.SCREEN_OFF), HomeSettings.read(ctx).quick)
        assertEquals(Nav.Stay, m.pick("quick", "input"))
        assertEquals(listOf(Quick.SLEEP, Quick.SCREEN_OFF), HomeSettings.read(ctx).quick)
    }

    @Test fun uninstalledHiddenAppStillListed() {
        st("""{"hidden_apps":["gone.pkg"]}""")
        val m = model()
        val rows = m.sub("hidden")
        assertEquals(listOf("gone.pkg"), rows.map { it.id })
        assertEquals("gone.pkg", rows[0].label)
        m.pick("hidden", "gone.pkg")
        assertTrue(HomeSettings.read(ctx).hidden.isEmpty())
    }

    @Test fun hiddenAppShowsItsLabel() {
        st("""{"hidden_apps":["a.pkg"]}""")
        env.apps = listOf("a.pkg" to "Netflix")
        assertEquals("Netflix", model().sub("hidden")[0].label)
    }

    @Test fun languagePickStaysOnTheList() {
        val m = model()
        assertEquals(Nav.Sub("lang"), m.press("language"))
        assertEquals(17, m.sub("lang").size)
        assertEquals(Nav.Stay, m.pick("lang", "he"))
        assertEquals("he", HomeSettings.read(ctx).language)
        assertEquals("שפה", m.root().first { it.id == "language" }.label)
    }

    @Test fun wakeUpdatesAndLinksUseEnv() {
        val m = model()
        m.press("wake"); m.press("updates"); m.press("updates_auto"); m.press("android")
        assertEquals(Nav.Close, m.press("advanced"))
        assertEquals(listOf("wake:false", "check", "auto:true", "android", "web:settings"), env.calls.filter { it != "changed" })
    }

    @Test fun anOfferedVersionIsInstalledFromTheRow() {
        val m = model()
        fun row() = m.page(Topic.TV).first { it.id == "updates" }
        env.state = """{"available":true,"latest":"0.13.33.5","busy":"","error":""}"""
        assertEquals("Update to 0.13.33.5", row().label)
        m.press("updates")
        assertEquals(listOf("install"), env.calls.filter { it != "changed" })
        env.state = """{"available":true,"latest":"0.13.33.5","busy":"downloading","progress":40}"""
        assertEquals("Downloading 40%", row().value)
        m.press("updates")   // busy: nothing more
        assertEquals(listOf("install"), env.calls.filter { it != "changed" })
        env.state = """{"available":true,"latest":"0.13.33.5","busy":"","error":"allow"}"""
        assertEquals("Allow installing apps, then press again", row().value)
        env.state = """{"available":false,"latest":"0.13.33.5","busy":"","error":"","checked":5}"""
        assertEquals("Check for updates", row().label)
        assertEquals("This is the latest version", row().value)
    }

    @Test fun videoQualityTogglesAndHidesWithSilk() {
        val m = model()
        fun row() = m.page(Topic.LOOK).firstOrNull { it.id == "quality" }
        assertEquals("1080p", row()?.value)
        assertFalse(HomeSettings.read(ctx).aerials4k)
        m.press("quality")
        assertTrue(HomeSettings.read(ctx).aerials4k)
        assertEquals(true, stored().getBoolean("aerial_4k"))
        assertEquals("4K, uses more memory", row()?.value)
        m.pick("background", "silk")
        assertEquals(null, row())   // silk has no video to choose a quality for
    }

    @Test fun lighterCyclesAutomaticOnOff() {
        val m = model()
        fun value() = m.page(Topic.LOOK).first { it.id == "lighter" }.value
        assertEquals(null, HomeSettings.read(ctx).lighterChosen)
        assertEquals("Automatic", value())            // nobody chose: the web decides
        m.press("lighter")
        assertTrue(HomeSettings.read(ctx).lighter)
        assertEquals(true, stored().getBoolean("lighter"))
        m.press("lighter")
        assertEquals(false, HomeSettings.read(ctx).lighterChosen)
        assertEquals(false, stored().getBoolean("lighter"))
        m.press("lighter")
        assertEquals(null, HomeSettings.read(ctx).lighterChosen)
        assertFalse(stored().has("lighter"))          // back to Automatic, not a forced Off
    }

    @Test fun shabbatToggles() {
        val m = model()
        assertEquals(Nav.Page(Topic.SHABBAT), m.press("shabbat"))   // the root topic
        m.press("shabbat_mode")
        assertTrue(HomeSettings.read(ctx).shabbat)
        m.press("shabbat_look")
        assertFalse(HomeSettings.read(ctx).shabbatLook)
    }

    @Test fun pagesHaveTheirRows() {
        val m = model()
        assertEquals(listOf("background", "quality", "clock", "lighter"), m.page(Topic.LOOK).map { it.id })
        assertEquals(listOf("place", "units"), m.page(Topic.WEATHER).map { it.id })
        assertEquals(listOf("hidden", "howto"), m.page(Topic.APPS).map { it.id })
        assertEquals(listOf("wake", "updates", "updates_auto", "phone", "android", "help", "designs", "advanced", "version"), m.page(Topic.TV).map { it.id })
    }
}
