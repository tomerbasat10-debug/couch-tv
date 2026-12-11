# Native settings + walkthrough fixes Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Fix the six bugs found in the 11 Dec emulator walkthrough, then replace the web settings screen behind the Dock's gear with a native glass panel (design "option 1") that reads and writes exactly the same stored settings.

**Architecture:** A pure model (`SettingsModel`) turns the stored settings into pages of rows and turns a press into a write or an action through a small `SettingsEnv` interface; a view (`SettingsPanel`) draws the model as a glass card on the right of `HomeView` and handles keys. Writes go through one new function, `HomeSettings.write`, into SharedPreferences `page` › `tvhome.settings` in the web's own record format, so the web, the bridge and `HomeSettings.read` keep working unchanged.

**Tech Stack:** Kotlin, Android Views (no Compose), JUnit 4 + Robolectric 4.14 (sdk 34), Gradle (`tv-home/android`).

**Spec:** `docs/superpowers/specs/2026-12-11-native-settings-design.md` (read it with this plan). Findings and screenshots: `~\Downloads\tv latncher\explore-2026-12-11\findings.md`. Chosen look: `~\Downloads\tv latncher\design\settings-options\option-1.png` (source `options.html?v=1`).

## Global Constraints

- Storage: SharedPreferences `page`, key `tvhome.settings`, value a JSON string `{"s": {...}, "updated": <ms>, "pending": true}` — the web's `keepSettings(true)` format. Never drop keys of `s` this plan does not own.
- Keys and values owned here: `clock` `"24h"|"12h"`; `background` `"silk"` or removed (aerials); `wx_unit` `"c"|"f"`; `hidden_apps` string array; `quick` array of `"sleep"|"input"|"screensaver"|"screen_off"`; `shabbat` bool; `shabbat_look` bool; `lang` a web language id (the 15 ids in `web/i18n.js` `LANGS`).
- "Open Couch TV when the TV comes on" is NOT in `tvhome.settings`: `WakeReturn.enabled(c)` / `WakeReturn.setEnabled(c, on)`.
- Updates: `Updater.check(c, true)`, `Updater.state(c)`, `Updater.install(c)`, `Updater.setAuto(c, on)`.
- Panel: right side in every language; width `41.25u` (660px at 1080p, u = 16px); 40px (`2.5u`) margin top, bottom and right; corner `2.75u`; title 44px bold; rows 84px, icon square 52px, label 30px, value 24px at ~60% alpha; focused row white, text `#111111`, scale 1.03; hint "OK לפתוח · Back לסגור" / "OK to open · Back to close".
- Background: dark glass `glass(u, 2.75f*u, Color.argb(209, 28, 28, 34))` (≈ rgba(28,28,34,0.82)); a blur is allowed only if measured on the TV with no dropped frames (not in this plan).
- A press acts only on ACTION_UP whose ACTION_DOWN reached the same view (no press "falls through" from the view that opened it).
- No WebView is created when the panel opens.
- Strings: `res/values` (English) and `res/values-iw` (Hebrew) only.
- Tests: `cd tv-home/android && ./gradlew.bat testDebugUnitTest --tests "<class>"`; whole suite `tv-home/tools/test-all.sh` must stay green (404 Kotlin home tests today).

## Review Focus

1. `tvhome.settings` missing, not JSON, or without `s` → a write still produces a valid record and the home reads the new value (Task 5).
2. OK held down (repeatCount > 0) on a toggle → it flips once, not on every repeat (Task 7).
3. The gear tile's own OK UP arriving at the panel right after it opens → nothing is activated (Task 7).
4. A hidden app that has since been uninstalled → listed by its package name and can still be un-hidden (Task 6).
5. Language picked inside the panel → the panel redraws in the new language at once, focus stays on the language page (Task 7).

---

### Task 1: Sleep menu opens and stays open (B1)

**Files:**
- Modify: `tv-home/android/app/src/main/java/app/couchtv/launcher/home/HomeView.kt` (`SleepMenu`, ~552–624)
- Test: `tv-home/android/app/src/test/java/app/couchtv/launcher/home/SleepMenuTest.kt` (new)

**Interfaces:**
- Produces: `SleepMenu.handle(e: KeyEvent): Boolean` unchanged in signature; an OK UP without a DOWN seen while showing is swallowed.

- [ ] **Step 1: Write the failing tests** (Robolectric, same `@Config` as `TopBarTest`)

```kotlin
@Test fun upWithoutDownDoesNotPick() {
    val picked = ArrayList<Int>(); val m = HomeView.SleepMenu(ctx, 16f) { picked.add(it) }
    m.show(0)
    m.handle(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER))
    assertTrue(m.isShowing); assertTrue(picked.isEmpty())
}
@Test fun fullPressPicks() {
    val picked = ArrayList<Int>(); val m = HomeView.SleepMenu(ctx, 16f) { picked.add(it) }
    m.show(0); m.handle(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN))
    m.handle(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER)); m.handle(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER))
    assertEquals(listOf(15), picked); assertFalse(m.isShowing)
}
```

- [ ] **Step 2:** Run `./gradlew.bat testDebugUnitTest --tests "app.couchtv.launcher.home.SleepMenuTest"` — expect `upWithoutDownDoesNotPick` FAIL.
- [ ] **Step 3:** In `SleepMenu`, add `private var armed = false`: set true on OK ACTION_DOWN (repeatCount 0) while showing, false in `show()`; pick on OK ACTION_UP only when `armed`. (Make `SleepMenu` `internal` if needed for the test; it is already `internal`.)
- [ ] **Step 4:** Run the test class — expect PASS.
- [ ] **Step 5:** Commit `fix(home): sleep menu ignores the OK release that opened it (B1)`.

### Task 2: Dock drops its focus look when focus leaves (B4)

**Files:**
- Modify: `tv-home/android/app/src/main/java/app/couchtv/launcher/home/DockView.kt`
- Test: `tv-home/android/app/src/test/java/app/couchtv/launcher/home/DockFocusTest.kt`

**Interfaces:**
- Produces: `internal val showsFocus: Boolean` on `DockView` — true only while the Dock has focus (what `paint` draws the ring from).

- [ ] **Step 1: Write the failing test** `focusLookGoesWithFocus`: bind two apps in a parent `FrameLayout` with a second focusable `View`; `d.requestFocus()` → `assertTrue(d.showsFocus)`; `other.requestFocus()` → `assertFalse(d.showsFocus)` and the focused tile's `scaleX == 1f`.
- [ ] **Step 2:** Run `DockFocusTest` — expect FAIL.
- [ ] **Step 3:** Override `onFocusChanged(gain, dir, rect)` in `DockView` → `super`, then `paint(false)`; `paint` draws the focused tile's ring/scale only when `hasFocus()`; expose `showsFocus = hasFocus()`.
- [ ] **Step 4:** Run `DockFocusTest` — PASS.
- [ ] **Step 5:** Commit `fix(home): Dock clears its focus ring when the focus moves up (B4)`.

### Task 3: App menu sits right on the tile (B3)

**Files:**
- Modify: `DockView.kt` `longOk()` (~410–422), `AppMenu.kt` (`wantedHeight`)
- Test: `DockFocusTest.kt`

- [ ] **Step 1: Write the failing test** `menuSitsOnTheTile`: lay out a Dock at 1920×1080 (the `lay` helper from `TopBarTest`), focus tile 1, long-press OK (DOWN with `repeatCount` ≥ 1 per `OkPress`, then UP), lay out again; `val bottom = menu.top + menu.translationY + menu.height`; assert `panelTop - bottom` is between `2.0f*u` and `2.5f*u`, and the menu's horizontal centre is within 1px of the tile's centre.
- [ ] **Step 2:** Run — expect FAIL (today the gap is ~11u: the walkthrough measured ~180px).
- [ ] **Step 3:** Fix `AppMenu.wantedHeight()` to return the measured content height (measure with the menu's real width), and compute `translationY` from it in `longOk()`.
- [ ] **Step 4:** Run — PASS. Also run `AppGridView`'s menu path by hand in Task 9 (it uses its own placement at `AppGridView.kt` ~175).
- [ ] **Step 5:** Commit `fix(home): app menu opens on its tile (B3)`.

### Task 4: More apps hides the widgets under it (B2)

**Files:**
- Modify: `DockView.kt` (`openMore`, `closeMore`), `HomeView.kt` (wire the callback)
- Test: `DockFocusTest.kt`

**Interfaces:**
- Produces: `var onMore: ((open: Boolean) -> Unit)?` on `DockView`, called with `true` at the end of `openMore()` and `false` in `closeMore()` (only when a grid was open).

- [ ] **Step 1: Write the failing test** `moreReportsOpenAndClose`: record `onMore` calls; focus the More tile, OK → `[true]`; Back inside the grid → `[true, false]`; `focusFirst()` with no grid → no extra call.
- [ ] **Step 2:** Run — FAIL.
- [ ] **Step 3:** Add the callback in `DockView`. In `HomeView` init set `dock.onMore = { open -> listOf(cards, shelf, topShelf, cards.glowView).forEach { it.visibility = if (open) View.INVISIBLE else View.VISIBLE } }`, but on close restore each view's own rule: call the existing `bindAll(System.currentTimeMillis())` instead of forcing VISIBLE (it decides which widgets show).
- [ ] **Step 4:** Run — PASS. Visual check is in Task 9 (needs Watch Next data).
- [ ] **Step 5:** Commit `fix(home): More apps hides the cards, Keep watching and Top Shelf under it (B2)`.

### Task 5: `HomeSettings.write`

**Files:**
- Modify: `tv-home/android/app/src/main/java/app/couchtv/launcher/home/HomeSettings.kt`
- Test: `tv-home/android/app/src/test/java/app/couchtv/launcher/home/HomeSettingsTest.kt`

**Interfaces:**
- Produces: `fun HomeSettings.Companion.write(c: Context, key: String, value: Any?)` — `value` is `String`, `Boolean`, `List<String>` (written as a JSON array) or `null` (removes the key). Writes `{"s": ..., "updated": System.currentTimeMillis(), "pending": true}` with `commit()`-free `apply()`.

- [ ] **Step 1: Write the failing tests:**
  - `writeKeepsOtherKeys`: seed `{"s":{"look":"night","photos":[1]},"updated":1,"pending":false}`; `write(c,"clock","24h")`; parsed `s` has `look=="night"`, `photos` length 1, `clock=="24h"`; `pending==true`; `updated > 1`.
  - `writeOnGarbage`: seed `"not json"`; `write(c,"shabbat",true)`; `read(c).shabbat == true`.
  - `writeNullRemoves`: seed `s.background="silk"`; `write(c,"background",null)`; `read(c).background == Background.AERIALS` and `s` has no `background`.
  - `writeList`: `write(c,"quick",listOf("sleep","input"))`; `read(c).quick == listOf(Quick.SLEEP, Quick.INPUTS)`.
- [ ] **Step 2:** Run `HomeSettingsTest` — FAIL (no `write`).
- [ ] **Step 3:** Implement `write`: read the raw record (`pageRaw`), parse or start `JSONObject()`, take/create `s`, `put`/`remove`, set `updated`/`pending`, store as string.
- [ ] **Step 4:** Run — PASS.
- [ ] **Step 5:** Commit `feat(home): HomeSettings.write, in the web's tvhome.settings format`.

### Task 6: `SettingsModel`

**Files:**
- Create: `tv-home/android/app/src/main/java/app/couchtv/launcher/home/SettingsModel.kt`
- Test: `tv-home/android/app/src/test/java/app/couchtv/launcher/home/SettingsModelTest.kt`

**Interfaces:**
- Consumes: `HomeSettings.read/write/people` (Task 5).
- Produces:

```kotlin
enum class Topic { LOOK, WEATHER, APPS, QUICK, SHABBAT, PEOPLE, LANGUAGE, TV }
enum class Kind { TOPIC, TOGGLE, CHOICE, CHECK, ACTION, LINK, INFO }
data class Row(val id: String, val kind: Kind, val label: String, val value: String = "", val checked: Boolean = false, val topic: Topic? = null)
sealed class Nav { object Stay : Nav(); data class Page(val topic: Topic) : Nav(); data class Sub(val rowId: String) : Nav(); object Close : Nav() }
interface SettingsEnv {
    fun apps(): List<Pair<String, String>>            // installed launchable apps: package to label
    fun wakeOn(): Boolean; fun setWakeOn(on: Boolean)
    fun updateState(): String; fun checkUpdates(); fun setUpdatesAuto(on: Boolean)
    fun openWeb(screen: String)                       // WebScreens screen name, today "settings"
    fun openAndroidSettings(): Boolean
    fun version(): String
    fun changed()                                     // the home re-reads settings
}
class SettingsModel(c: Context, env: SettingsEnv) {
    fun root(): List<Row>                 // 8 TOPIC rows, each with its current value
    fun page(t: Topic): List<Row>
    fun sub(rowId: String): List<Row>     // CHOICE/CHECK options, checked = current
    fun press(rowId: String): Nav         // TOPIC→Page, CHOICE/CHECK→Sub, TOGGLE/ACTION/LINK act then Stay
    fun pick(rowId: String, optionId: String): Nav   // writes; CHOICE→Page(back), CHECK→Stay
}
```

Row ids and what they do (labels from `R.string`, Hebrew/English per the spec table):

| page | row id | kind | effect |
|---|---|---|---|
| LOOK | `background` | CHOICE `aerials`/`silk` | `write("background", if silk "silk" else null)` |
| LOOK | `clock` | TOGGLE | `write("clock", "24h"/"12h")` |
| WEATHER | `place` | LINK | `env.openWeb("settings")`, value = `read().weather?.name` |
| WEATHER | `units` | TOGGLE | `write("wx_unit", "f"/"c")` |
| APPS | `hidden` | CHECK over `read().hidden` ∪ nothing else; label = app label or the package name | un-checking writes `hidden_apps` without it |
| APPS | `howto` | INFO | "hold OK on an app" copy |
| QUICK | `quick` | CHECK `sleep`,`input`,`screensaver`,`screen_off` | `write("quick", ordered list)` |
| SHABBAT | `shabbat`, `shabbat_look` | TOGGLE | `write(key, bool)` |
| PEOPLE | `p:<name>` | INFO per `HomeSettings.people(c)`; `edit` LINK → `openWeb("settings")` | |
| LANGUAGE | `lang` | CHOICE over the 15 `LANGS` ids/names copied from `web/i18n.js` | `write("lang", id)` |
| TV | `wake` | TOGGLE | `env.setWakeOn(!wakeOn())` |
| TV | `updates` | ACTION | `env.checkUpdates()`; value `env.updateState()` |
| TV | `updates_auto` | TOGGLE | `env.setUpdatesAuto(..)` |
| TV | `phone`, `help`, `designs`, `advanced` | LINK | `env.openWeb("settings")` |
| TV | `android` | ACTION | `env.openAndroidSettings()` |
| TV | `version` | INFO | `env.version()` |

Every write is followed by `env.changed()`.

- [ ] **Step 1: Write the failing tests** (Robolectric, a fake `SettingsEnv` recording calls):
  - `rootHasEightTopicsInOrder`: ids `look, weather, apps, quick, shabbat, people, language, tv`.
  - `clockToggleWrites`: seed `clock=12h`; `press("clock")` → `read().clock24`, `env.changed` called once.
  - `backgroundChoice`: `pick("background","silk")` → `Background.SILK`, returns `Nav.Page(Topic.LOOK)`; `pick("background","aerials")` → `s` has no `background`.
  - `quickChecks`: `pick("quick","input")` twice → `quick` without `input` (toggled off), order kept as `sleep,input,screensaver,screen_off`.
  - `uninstalledHiddenAppStillListed` (Review Focus 4): seed `hidden_apps=["gone.pkg"]`, env `apps()` empty → `sub("hidden")` has row `gone.pkg` with label `gone.pkg`; `pick("hidden","gone.pkg")` → `read().hidden` empty.
  - `wakeAndUpdatesUseEnv`: `press("wake")`, `press("updates")` reach the env.
- [ ] **Step 2:** Run `SettingsModelTest` — FAIL (class missing).
- [ ] **Step 3:** Implement `SettingsModel`. Labels/values via `localized(c, read().language)` (the same helper `TopBarView` uses) so a language change shows at once.
- [ ] **Step 4:** Run — PASS.
- [ ] **Step 5:** Commit `feat(home): settings model over the stored settings`.

### Task 7: `SettingsPanel` view

**Files:**
- Create: `tv-home/android/app/src/main/java/app/couchtv/launcher/home/SettingsPanel.kt`
- Create drawables as needed: `res/drawable/ic_set_*.xml` (look, weather, apps, quick, shabbat, people, language, tv), styled like the existing `ic_q_*`.
- Modify: `res/values/strings.xml`, `res/values-iw/strings.xml`
- Test: `tv-home/android/app/src/test/java/app/couchtv/launcher/home/SettingsPanelTest.kt`

**Interfaces:**
- Consumes: `SettingsModel`, `Nav`, `Row` (Task 6); `glass()` from `HomeText.kt`.
- Produces:

```kotlin
class SettingsPanel(c: Context, u: Float, model: () -> SettingsModel) : FrameLayout(c) {
    val isShowing: Boolean
    var onClosed: (() -> Unit)?
    fun open()            // root page, first row focused, takes focus
    fun close()
    fun handle(e: KeyEvent): Boolean   // every key while showing
    internal val title: String; internal val rowIds: List<String>; internal val focusedId: String   // for tests
}
```

Topic icon colours (from option 1): look `#5e5ce6`, weather `#0a84ff`, apps `#30b350`, quick `#bf5af2`, shabbat `#ac8e68`, people `#ff375f`, language `#00a5a8`, tv `#636366`.

- [ ] **Step 1: Write the failing tests** (lay out at 1920×1080 like `TopBarTest`):
  - `opensOnRoot`: `open()` → `title` = settings title, `focusedId == "look"`, panel `right == 1920 - 40` and `width == 660`.
  - `okDrillsAndBackReturns`: DOWN, OK (DOWN+UP) → `title` is the weather page; BACK → root with `focusedId == "weather"`; BACK → `isShowing == false`, `onClosed` called.
  - `strayUpIgnored` (Review Focus 3): `open()` then UP of OK alone → still root, nothing pressed.
  - `heldOkActsOnce` (Review Focus 2): on the clock row, DOWN, DOWN(repeat=1), DOWN(repeat=2), UP → clock flipped exactly once.
  - `languageRedraws` (Review Focus 5): in the language sub-page pick `he` → `title` is the Hebrew language title, still on the language page.
- [ ] **Step 2:** Run `SettingsPanelTest` — FAIL.
- [ ] **Step 3:** Implement: a `FrameLayout` with the glass card (`Gravity.END|TOP`, margins `2.5u`, size per Global Constraints) holding a title `TextView` and a vertical list rebuilt per page; a gradient scrim view behind it from the right edge (`#8C000000` → transparent at 55% width); a short 150 ms horizontal slide when the page changes; press = OK DOWN (repeat 0) arms the focused row, OK UP acts if armed; sub-pages (CHOICE/CHECK) are pages too, BACK goes to the page they came from; the list scrolls to keep the focused row visible. Layout direction LTR for the card position, RTL text inside when the language is Hebrew/Arabic.
- [ ] **Step 4:** Run — PASS.
- [ ] **Step 5:** Commit `feat(home): native settings panel (option 1)`.

### Task 8: Wire it in

**Files:**
- Modify: `HomeView.kt` (add the panel, `dock.onSettings`, key dispatch, `home()`), `MainActivity.kt` (gear intent ~277, `KEYCODE_SETTINGS` ~505–510, an `SettingsEnv` implementation, Android settings fallback)
- Modify: `TopBarView.kt` people list background → the same glass tint as the panel (V2)
- Test: `tv-home/android/app/src/test/java/app/couchtv/launcher/home/SettingsWiringTest.kt` if `HomeView` can be built in Robolectric; otherwise the checks move to Task 9 (say which in the commit message).

**Interfaces:**
- Consumes: `SettingsPanel` (Task 7), `SettingsEnv` (Task 6).
- Produces: `fun HomeView.openSettings()` used by `MainActivity` for the gear tile, the gear intent and `KEYCODE_SETTINGS`.

- [ ] **Step 1:** Add the panel to `HomeView` above the chrome (below More apps), `dock.onSettings = { openSettings() }`; in `dispatchKeyEvent`, `if (settings.isShowing) return settings.handle(e)` next to the sleep-menu line; `home()` closes it; `onClosed` → `dock.requestFocus()`.
- [ ] **Step 2:** `MainActivity`: the gear intent and `KEYCODE_SETTINGS` call `homeView?.openSettings()` when the native home shows and no web screen is open (keep their web fallback for the web home).
- [ ] **Step 3:** `SettingsEnv` in `MainActivity`: `apps()` from `tvApps()`; wake via `WakeReturn`; updates via `Updater`; `openWeb(s)` = `openWebScreen(s)` after closing the panel; `version()` = `BuildConfig.VERSION_NAME`; `changed()` = `homeView?.refresh()`; `openAndroidSettings()` tries in order `tvSettingsIntent()`, `Intent().setClassName("com.android.tv.settings", "com.android.tv.settings.MainSettings")`, then `Native().openSettingsScreen("")`, returning the first that starts (B6).
- [ ] **Step 4:** Build and run the home suite: `./gradlew.bat testDebugUnitTest --tests "app.couchtv.launcher.home.*"` — PASS, then `assembleDebug`.
- [ ] **Step 5:** Commit `feat(home): the gear opens the native settings; Android settings fallbacks (B6)`.

### Task 9: Emulator walkthrough of the result

No code unless something fails (then fix in the owning task and re-run). Emulator `couchtv` (Android TV 14, 2 GB, 1080p), debug APK, the 30 dummy apps, the helper `tv.sh` (`k` keys, `s` screenshot, `ui` screen text) from the 11 Dec session.

- [ ] **Step 1:** Install `app-debug.apk`; open settings from the gear: panel on the right, home visible, no `WebView` process (`adb shell ps -A | grep sandboxed_process` empty).
- [ ] **Step 2:** Change every row once; after each, the home shows it (clock 12/24, background, quick buttons, Shabbat) — screenshot each.
- [ ] **Step 3:** Open "Advanced (old screen)" → the web page shows the same values (web reloads settings on open — `loadSettings()` at page load). If a kept WebView shows a stale value, make `WebScreens` load the page fresh and add that to Task 8.
- [ ] **Step 4:** Sleep button: menu shows, 15 min picks. App menu: sits on its tile, in the Dock and in More apps.
- [ ] **Step 5:** B2 with data: add a Watch Next program (`adb shell content insert --uri content://android.media.tv/watch_next_program ...` or the project's Watch Next test fixture) so Keep watching shows, open More apps → nothing shows under the grid.
- [ ] **Step 6:** Hebrew: switch language in the panel, repeat Steps 1–2 headlines.
- [ ] **Step 6b (B5):** Repeat the walkthrough sequence that reopened settings by itself (in settings: Back ×3, Home, then Down, Right on the Dock). Expected: the home, Dock focus moves one tile, no panel or web page opens. If it still opens, find which key reaches the gear (log in `DockView` OK handling) and fix in Task 8's wiring.
- [ ] **Step 7:** `tv-home/tools/test-all.sh` — green except the known Windows-only failures listed in the optimize plan §0.
- [ ] **Step 8:** Update `explore-2026-12-11/findings.md` with what is fixed, and `couch-tv-status.md` with a dated line.

### Task 10: Top bar look (V1 "who" circle over the clock, V3 readability) — show first

- [ ] **Step 1:** Render two mock-ups at 1920×1080 over real home screenshots (bright and dark), like `design/settings-options/options.html`: (a) the "who" circle moved to the top right, before the sleep button; (b) a soft text shadow + top gradient behind the time, date, place and weather.
- [ ] **Step 2:** Send them to Tomer; **stop until he picks.**
- [ ] **Step 3:** Implement the picked version in `TopBarView.kt` / `HomeView.kt` with a test asserting the circle's bounds no longer intersect the clock's (`[64,52]-[268,144]` today) — then commit `fix(home): who-is-watching no longer covers the clock (V1)`.
