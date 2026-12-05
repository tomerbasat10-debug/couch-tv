# Native Home with Apple TV Aerials: Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace the WebView home's everyday screen with a native Android screen (instant, light) on top of upstream 0.13.33, with Apple TV aerial videos as the background, and keep every other screen as web, loaded only on demand.

**Architecture:** `MainActivity` shows a new native `HomeView` by default. All data comes from Kotlin: apps, Watch Next, the settings the web already stores in the `page` SharedPreferences, weather, Hebcal, reminders and Spotify. The WebView is created only when a web screen is opened (Settings, Studio, Ask, Kids, reminders panel) and is destroyed 30 s after it is closed. Aerials play through Media3 ExoPlayer on a `SurfaceView`, with a size-capped disk cache.

**Tech Stack:** Kotlin, Android Views and Canvas (no Compose), Media3 ExoPlayer and `SimpleCache`, `org.json`, JUnit 4 and Robolectric 4.14.1 (already in `build.gradle.kts`), Python 3 for the catalogue tool.

**Spec:** `docs/superpowers/specs/2026-12-05-native-home-design.md` (Hebrew). Read it first: section numbers below refer to it.

## Global Constraints

- **Branch and version.** Work on a new branch `native-home` cut from `origin/main` (0.13.33). Package `app.couchtv.launcher`. `versionName` `0.13.33-native.1`, and `versionCode` higher than the installed 0.13.8. Sign with this computer's debug key (status doc appendix), so the update keeps the TV's settings.
- **SDK.** `minSdk 23` and `targetSdk 34` stay as they are.
- **No Apple files in git or in the APK.** Only the catalogue (`assets/aerials.json`: id, label, category, 1080p H.264 URL) is committed.
- **Look.** The look is Night, unchanged: the small one-row Dock and the glass clock (Inter Display 600, bright glass, soft roll, tnum). Night dim 21:00–06:00 sits above the video and below the clock. The source of truth is `tv-home/web/app.css` and `app.js` on branch `perf/stage-1`.
- **Speed targets, measured on the TV (spec §2):**
  - warm return to home in 200 ms or less
  - cold start to a full home from cache in 1 s or less
  - idle PSS of 80 MB or less, without the WebView and excluding video decoder buffers
  - 60 fps on Dock moves and the clock roll over playing video
- **Languages.** The native strings are Hebrew (`values-iw`) and English (`values`). The language is `ST.language`, then `config.home.language`, then the device's language.
- **Unchanged.** `FireWatch`, `CrashGuard`, `Doorbell`, the HOME role, and `il.tomer.ch14/.KeyService` on the TV are not touched. No phone-page replacement (spec §5.5.2).
- **Every native read of web state tolerates missing or garbled JSON** and falls back to defaults.

## Review Focus

1. **No network at power-on.** Aerials, weather and Hebcal all fail. The home still appears at once: the cached last frame or a silk still, cached weather or none, and no Shabbat card unless it is cached. Pinned in Task 6 and Task 3.
2. **Settings saved by 0.13.8, missing, or corrupt** (`tvhome.settings` absent, `s` not an object, unknown fields). Native uses defaults and never crashes. Pinned in Task 1.
3. **Apps that no longer exist.** A package is in the Dock order or in Watch Next but is no longer installed. It is skipped silently, and the Dock still shows 10 apps when 10 exist. Pinned in Task 2.
4. **Shabbat timing in Asia/Jerusalem.** The card shows from Friday morning, the look runs from candle lighting to havdalah, and nothing changes on a weekday. Pinned in Task 4.
5. **Home pressed while a web screen is open, or pressed twice quickly.** The web screen closes, the native home is in front, there is a single activity, and the WebView is gone 30 s later. FireWatch still brings the home back over tvlauncher. Pinned in Task 10.

---

### Task 0: Branch, dependencies, catalogue tool

**Files:**
- Create: `tv-home/tools/make-aerials.py`
- Create: `tv-home/android/app/src/main/assets/aerials.json`
- Modify: `tv-home/android/app/build.gradle.kts`: add `androidx.media3:media3-exoplayer:1.4.1`, `androidx.media3:media3-datasource:1.4.1` and `androidx.media3:media3-database:1.4.1`, and set the version.
- Test: `tests/test_make_aerials.py`

**Interfaces:**
- Produces: `aerials.json` is `[{"id": str, "label": str, "category": "nature"|"city"|"sea"|"space", "url": str}]`, sorted by id, with 1080p H.264 SDR URLs only.

- [ ] **Step 1:** `git switch -c native-home origin/main`. Copy `tv-home/web/fonts/inter-clock-600.woff2` from `perf/stage-1`. Convert it to `tv-home/android/app/src/main/res/font/inter_clock_600.ttf` with fontTools (`pip install fonttools brotli`, then save with `flavor=None`).
- [ ] **Step 2:** Write the failing test. It feeds `make-aerials.py` a small `entries.json` fixture (two assets: one with `url-1080-H264`, one without it). Assert one output entry, the right `category` from `pointsOfInterest` or `localizedNameKey`, and keys exactly `id, label, category, url`.
- [ ] **Step 3:** Run `python -m pytest tests/test_make_aerials.py -v`. Expected: FAIL (no module).
- [ ] **Step 4:** Implement `make-aerials.py`. With `--from <entries.json>` it reads a local file; with no argument it downloads Apple's latest `resources-*.tar` (try 17, then 16, then 15) and reads `entries.json` from it. It writes the JSON above. Labels and categories come from the tar's `TVIdleScreenStrings.bundle` and `en.lproj/Localizable.nocache.strings`. If a key is missing, the label falls back to `accessibilityLabel`.
- [ ] **Step 5:** Run the test. Expected: PASS. Then run the tool for real and commit the generated `aerials.json`. Check with `python -c "import json;d=json.load(open('.../aerials.json'));print(len(d))"`: expect 50 or more entries.
- [ ] **Step 6:** Run `./gradlew assembleDebug`. Expected: BUILD SUCCESSFUL. Commit with `feat(native-home): branch on 0.13.33, aerial catalogue, media3`.

### Task 1: Settings the native home reads

**Files:**
- Create: `tv-home/android/app/src/main/java/app/couchtv/launcher/home/HomeSettings.kt`
- Test: `tv-home/android/app/src/test/java/app/couchtv/launcher/home/HomeSettingsTest.kt`

**Interfaces:**
- Produces:
  ```kotlin
  data class HomeSettings(val clock24: Boolean, val background: Background, val quick: List<Quick>,
      val shabbat: Boolean, val shabbatLook: Boolean, val hidden: Set<String>, val language: String?,
      val weather: Place?)
  enum class Background { AERIALS, SILK }
  enum class Quick { SLEEP, INPUTS, SCREENSAVER, SCREEN_OFF }
  data class Place(val lat: Double, val lon: Double, val name: String, val tz: String)
  object HomeSettings { fun read(c: Context): HomeSettings; fun dockOrder(c: Context): List<String>
      fun people(c: Context): List<String>; fun who(c: Context): String?; fun setWho(c: Context, name: String) }
  ```
- Sources: the SharedPreferences file `page`:
  - key `tvhome.settings`: JSON `{"s": {...}, "updated", "pending"}`; read `s`.
  - key `tvhome.order.tv`: the Dock order.
  - key `tvhome.people.list`: the people.
  - key `tvhome.who`, which native now also writes (web keeps its own copy in `localStorage`).
  - The `config` key of `MainActivity`'s `prefs` file (the one `readWatchNext` reads it from), which is the `config.json` handed over by `apply.sh`, for `home.clock`, `home.hide_packages`, `home.language`, `weather` and `home.shabbat`.
  - `ST` overrides `config`, the same order as `app.js` around line 1033.

- [ ] **Step 1:** Write the failing tests. Each test seeds Robolectric prefs.
  - `readsClock24FromConfigWhenNoSt` (`home.clock` "24h" → true)
  - `stOverridesConfig` (`ST.clock` "12h" → false)
  - `missingOrCorruptSettingsGiveDefaults` (absent key, `{"s": []}`, `"not json"` → `HomeSettings.DEFAULT`, no throw)
  - `quickDropsJsOnlyButtons` (`["sleep", "look", "picture", "inputs"]` → `[SLEEP, INPUTS]`)
  - `aerialsIsDefaultBackground`
  - `shabbatOffUnlessChosen`
  - `whoRoundTrips`
- [ ] **Step 2:** Run `./gradlew testDebugUnitTest --tests '*HomeSettingsTest'`. Expected: FAIL (unresolved).
- [ ] **Step 3:** Implement. Map web field names by reading `app.js` (`loadSettings`, and the `ST.*` reads near lines 1020–1060). The key names and fields the test uses are the contract.
- [ ] **Step 4:** Run the tests. Expected: PASS.
- [ ] **Step 5:** Commit with `feat(native-home): read the web's stored settings natively`.

### Task 2: Apps and Watch Next as shared Kotlin data, with a disk cache

**Files:**
- Create: `home/HomeData.kt`, `home/HomeCache.kt`
- Modify: `MainActivity.kt`. Move `appList()`, `readWatchNext()` and the `apps()` JSON into `HomeData`. `Native.apps()`, `Native.watchNext()` and `launchPackage` call it, and the web keeps working unchanged.
- Test: `home/HomeDataTest.kt`, `home/HomeCacheTest.kt`

**Interfaces:**
- Produces:
  ```kotlin
  data class AppEntry(val pkg: String, val label: String, val hasBanner: Boolean)
  data class ShowEntry(val id: String, val pkg: String, val title: String, val poster: String?, val progress: Float?, val lastWatched: Long)
  object HomeData { fun apps(c: Context): List<AppEntry>; fun watchNext(c: Context): List<ShowEntry>
      fun dock(apps: List<AppEntry>, order: List<String>, hidden: Set<String>, max: Int = 10): List<AppEntry>
      fun topShelf(shows: List<ShowEntry>, pkg: String): ShowEntry? }
  class HomeCache(dir: File) { fun put(name: String, json: String); fun get(name: String): String?; fun icon(pkg: String): Bitmap? ; fun putIcon(pkg: String, b: Bitmap) }
  ```

- [ ] **Step 1:** Write the failing tests.
  - `dockFollowsOrderThenRest`
  - `dockSkipsUninstalledAndHidden` (an order containing `gone.pkg` and a hidden package → neither shows, and the Dock still has 10 when 12 are installed)
  - `topShelfPicksLatestForPackage`
  - `cacheRoundTripsAndSurvivesCorruptFile`
- [ ] **Step 2:** Run `./gradlew testDebugUnitTest --tests '*HomeData*' --tests '*HomeCache*'`. Expected: FAIL.
- [ ] **Step 3:** Implement. `dock` is a pure function. Icons are scaled once to the Dock tile size and saved as PNG under `cacheDir/home/icons`.
- [ ] **Step 4:** Run these tests and the whole suite: `./gradlew testDebugUnitTest`. Expected: PASS, with no regressions in the existing tests.
- [ ] **Step 5:** Commit with `refactor(native-home): apps and Watch Next as shared Kotlin data`.

### Task 3: Weather

**Files:** Create `home/Weather.kt`. Test: `home/WeatherTest.kt`.

**Interfaces:**
- Produces: `data class Now(val tempC: Int, val code: Int, val at: Long)`, `object Weather { fun url(p: Place): String; fun parse(json: String): Now?; fun load(c: Context, p: Place, cache: HomeCache): Now? }`.
- `load` fetches at most every 30 minutes (`WX_EVERY` in `app.js`). It always returns the cached value at once and refreshes in the background.

- [ ] **Step 1:** Write the failing tests.
  - `urlMatchesWebQuery`: same host and `latitude`/`longitude` params as `app.js` line 2897, for Tel Aviv 32.0853, 34.7818.
  - `parsesCurrent`: a fixture captured from open-meteo.
  - `parseGarbageIsNull`
  - `loadOfflineReturnsCache`
- [ ] **Step 2:** Run them. Expected: FAIL.
- [ ] **Step 3:** Implement with `HttpURLConnection` on a background executor, with a 5 s timeout.
- [ ] **Step 4:** Run them. Expected: PASS.
- [ ] **Step 5:** Commit.

### Task 4: Shabbat

**Files:** Create `home/Shabbat.kt`. Test: `home/ShabbatTest.kt`, porting the cases of `tests/test_shabbat.js`.

**Interfaces:**
- Produces:
  - `data class ShabbatTimes(val candles: Long, val havdalah: Long, val parasha: String?)`
  - `object Shabbat { fun url(p: Place): String; fun read(json: String): ShabbatTimes?; fun showCard(now: Long, t: ShabbatTimes, tz: String): Boolean; fun lookOn(now: Long, t: ShabbatTimes): Boolean }`
- The rules are the ones in `tv-home/web/shabbat.js` (`url`, `read`, `span`) and `app.js` `shabbatSync()` (line 4990). Times refresh hourly, the same as `EVERY_MIN`.

- [ ] **Step 1:** Write the failing tests.
  - All of `test_shabbat.js`'s cases, translated.
  - `cardShowsFridayMorningJerusalem`
  - `lookOnBetweenCandlesAndHavdalah`
  - `nothingOnTuesday`
  - `readGarbageIsNull`
- [ ] **Step 2:** Run them. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run them. Expected: PASS.
- [ ] **Step 5:** Commit.

### Task 5: Reminders chips and Now playing source

**Files:**
- Create `home/Reminders.kt` and `home/NowPlaying.kt`.
- Modify `SpotifyMediaListener.kt`: also publish to `NowPlaying`.
- Test: `home/RemindersTest.kt`, and extend `NowPlayingPickTest.kt`.

**Interfaces:**
- Produces:
  - `data class Chip(val id: String, val text: String, val at: Long)`
  - `object Reminders { fun chips(c: Context, now: Long): List<Chip> }`. It reads the `page` key `tvhome.reminders` in the format of `reminders.js` (`KEY`, `MAX = 60`, `SNOOZE_MIN = 10`, `ALL_DAY_H = 9`).
  - `data class Playing(val title: String, val artist: String, val art: Bitmap?, val playing: Boolean, val pkg: String)`
  - `object NowPlaying { fun listen(cb: (Playing?) -> Unit): () -> Unit; fun current(): Playing? }`

- [ ] **Step 1:** Write the failing tests.
  - `chipsTodayOnlyNotDoneNotSnoozed`
  - `allDayShowsFrom9`
  - `corruptKeyGivesNone`
  - `listenerGetsSpotifyMetadata`
- [ ] **Step 2:** Run them. Expected: FAIL.
- [ ] **Step 3:** Implement. Chip rules come from `reminders.js`; read it for the exact due and snooze rules.
- [ ] **Step 4:** Run them. Expected: PASS.
- [ ] **Step 5:** Commit.

### Task 6: Aerial background

**Files:**
- Create: `home/AerialCatalogue.kt`, `home/AerialPlayer.kt`, `home/BackgroundView.kt`.
- Copy: the three silk scenes from `perf/stage-1` `tv-home/web/backgrounds/mine/` into `src/main/res/drawable-nodpi/` as fallback stills. They are originals, so they may be committed.
- Test: `home/AerialCatalogueTest.kt`, `home/AerialPolicyTest.kt`.

**Interfaces:**
- Produces:
  - `object AerialCatalogue { fun load(c: Context): List<Aerial>; fun next(list: List<Aerial>, recent: List<String>, rnd: Random): Aerial }`, which never repeats any of the last 5.
  - `object AerialPolicy { fun mayStream(now: Long, lastKey: Long): Boolean }`. It returns false 15 min after the last key press.
  - `class AerialPlayer(c: Context, surface: SurfaceView) { fun start(); fun stop(); fun release(); fun lastFrame(): File? }`
  - `class BackgroundView(c: Context) : FrameLayout { fun show(s: HomeSettings); fun pause(); fun resume(); fun setNightDim(on: Boolean) }`
- Cache: `SimpleCache` in `cacheDir/aerials`, with LRU at `min(1 GB, 25% of free space on /data)`. When `mayStream` is false, or the network is down, only cached items are played (`CacheDataSource` with `FLAG_BLOCK_ON_CACHE`, and only ids that are fully cached, via `cache.isCached`).
- Still-first: on `resume()`, `lastFrame()` is drawn at once (an `ImageView` under the `SurfaceView`). If there is none, a silk still is drawn. The video fades in over 400 ms when the first frame renders.
- Night dim: a `View` with `#000000` at 28% alpha between the video and the foreground, covering the full screen, during 21:00–06:00. It is drawn once, with no animation.

- [ ] **Step 1:** Write the failing tests.
  - `catalogueParsesAsset`
  - `nextAvoidsLastFive`
  - `noStreamAfter15MinIdle`
  - `streamAgainAfterKey`
  - `resumeShowsLastFrameOrSilkWithoutNetwork` (Robolectric): with no network and no cache, a silk still is visible at once; with `last.jpg`, that image is.
- [ ] **Step 2:** Run them. Expected: FAIL.
- [ ] **Step 3:** Implement the player. Use ExoPlayer with `setVideoSurfaceView`, `REPEAT_MODE_OFF`, and the next aerial `onPlaybackStateChanged(STATE_ENDED)`. `lastFrame()` uses `PixelCopy` on API 24 and above every 60 s, and on stop. It is saved as a 960x540 JPEG in `cacheDir/home/last.jpg`.
- [ ] **Step 4:** Run the tests. Expected: PASS.
- [ ] **Step 5:** Commit.

### Task 7: Glass clock and date

**Files:**
- Create `home/GlassClockView.kt`.
- Test: `home/GlassClockTest.kt`.

**Interfaces:**
- Produces:
  - `class GlassClockView(c: Context) : View { fun setTime(now: Long, h24: Boolean); fun setDim(on: Boolean) }`
  - `object ClockText { fun format(now: Long, h24: Boolean, tz: TimeZone): String; fun changed(old: String, new: String): BooleanArray }`
- Look: copy the measurements from `app.css` on `perf/stage-1`. Rules for the clock element and its `.f-clock` and `.has-fg` classes:
  - centred, 30% of the screen tall, top at 15% of the screen
  - bright glass: fill with a gradient, near-white rim 0.14rem, sheen
- Roll: when a digit changes, it moves up with a 0.35 s ease-out and the new one comes in from below. Lighter has no blur. Only the changed digits move (`changed()`). Drawing uses a hardware layer during the roll only.
- The date sits above the clock, in white, in the home language.

- [ ] **Step 1:** Write the failing tests.
  - `format24h` ("02:08" at 02:08)
  - `format12hNoAmPm`, which matches the web
  - `changedMarksOnlyMovedDigits` ("22:39" to "22:40" gives `[F, F, F, T, T]`)
- [ ] **Step 2:** Run them. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run them. Expected: PASS. Then render it on the TV in Task 11 and compare to a screenshot of the web clock.
- [ ] **Step 5:** Commit.

### Task 8: Dock, More apps, hold-OK menu

**Files:**
- Create `home/DockView.kt`, `home/AppGridView.kt` and `home/AppMenu.kt`.
- Test: `home/DockFocusTest.kt` (Robolectric).

**Interfaces:**
- Consumes: `HomeData.dock`, `HomeCache.icon`, and `MainActivity.launchPackage(pkg)`.
- Produces: `class DockView(c: Context, onOpen: (String) -> Unit, onFocus: (String) -> Unit, onMenu: (String) -> Unit)` and `fun bind(apps: List<AppEntry>)`.
- Look: icon size, gaps and focus come from the Night Dock in `app.css`. The focus has the tvOS lean and spring from commit `c3ece5a`, done with `ViewPropertyAnimator`, with no idle animation. Settings and "More" are the last two tiles.
- Hold-OK menu items are the same as the web's (`openAppMenu` in `app.js`): move, hide, App info, Uninstall. They call the existing `Native` methods' Kotlin bodies. "Move" writes `tvhome.order.tv` in the web's format, so web and native agree.

- [ ] **Step 1:** Write the failing tests.
  - `rightMovesFocus`
  - `okLaunches`
  - `longOkOpensMenu`
  - `moveWritesWebOrderFormat`
- [ ] **Step 2:** Run them. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run them. Expected: PASS.
- [ ] **Step 5:** Commit.

### Task 9: Keep watching, Top Shelf, top bar, cards

**Files:**
- Create `home/ShelfRowView.kt`, `home/TopShelfView.kt`, `home/TopBarView.kt` and `home/CardsView.kt`.
- Test: `home/TopBarTest.kt` and `home/CardsTest.kt`.

**Interfaces:**
- Consumes: Tasks 1 to 5.
- Produces the views:
  - `ShelfRowView.bind(List<ShowEntry>)`. OK calls `openWatchNextItem(id)`, and hold-OK dismisses with `dismissWatchNext`.
  - `TopShelfView.show(ShowEntry?)`, after the Dock has rested on an app for 700 ms. Use the same delay and the same dark scrim behind the text, with up to 2 title lines, as commit `579778e`.
  - `TopBarView.bind(people, who, quick, weather, updateDot)`. `updateDot` is the same "update available" flag `Updater` already stores for the web's gear dot. Choosing Kids opens the web `kids` screen when kids mode is set for that person.
  - `CardsView.bind(shabbat: ShabbatTimes?, shabbatLook: Boolean, playing: Playing?, chips: List<Chip>)`. A chip's OK opens the web `reminders` screen.
- The Shabbat look sets a warm tint on the night-dim view, plus the "Shabbat Shalom" text, the same as `shabbatSync()`.

- [ ] **Step 1:** Write the failing tests.
  - `quickShowsOnlyNativeButtons`
  - `screensaverHiddenWhenCannotStart`
  - `kidsOpensWebKids`
  - `noCardsWhenNothing`
  - `shabbatCardBeforeChips`
- [ ] **Step 2:** Run them. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run them. Expected: PASS.
- [ ] **Step 5:** Commit.

### Task 10: HomeView in MainActivity, web on demand, fallback

**Files:**
- Create `home/HomeView.kt` and `home/WebScreens.kt`.
- Modify `MainActivity.kt`: `onCreate`, `onResume`, `onPause`, `dispatchKeyEvent`, and the `webView()`/`showWeb()` callers.
- Modify `tv-home/web/app.js`: read `?screen=settings|studio|ask|kids|reminders`, open that screen at start, and call `TVOS.closeWeb()` when it is closed.
- Test: `home/WebScreensTest.kt` (Robolectric) and `tests/test_screen_param.js`.

**Interfaces:**
- Produces:
  - `class HomeView(a: MainActivity) : FrameLayout { fun refresh(); fun pause(); fun resume() }`
  - `class WebScreens(a: MainActivity) { fun open(screen: String); fun close(); val isOpen: Boolean }`. `close()` hides at once, and `destroy()` runs after 30 s unless the web is opened again.
  - `@JavascriptInterface fun closeWeb()` on `Native`.
- `onCreate`: `HomeView` is drawn from `HomeCache` before any network or package query, and refreshes after the first frame (`root.post`).
- Fallback:
  - `CrashGuard` counts native crashes. Two crashes inside the existing window make the next start load the old web home (`showWeb`, unchanged).
  - A hidden setting, `config.home.native=false` or the `page` key `native.off=true`, does the same.
- Home key, or a `HOME` intent: close any web screen, then make `HomeView` focus the first Dock tile (`backToFirstTile` behaviour).

- [ ] **Step 1:** Write the failing tests.
  - `openCreatesWebOnce`
  - `closeDestroysAfter30s` (Robolectric clock)
  - `reopenWithin30sKeepsWebView`
  - `homeIntentClosesWeb`
  - `doubleHomeOneActivity`
  - `nativeOffLoadsWebHome`
  - JS: `screenParamOpensSettings`
- [ ] **Step 2:** Run `./gradlew testDebugUnitTest --tests '*WebScreensTest'` and `node tests/test_screen_param.js`. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run the whole suite: `./gradlew testDebugUnitTest`, plus the repo's JS tests per the status doc appendix. Expected: PASS. Any failure that already fails on `origin/main` is listed, not fixed.
- [ ] **Step 5:** Commit with `feat(native-home): native home by default, web screens on demand`.

### Task 11: On the TV: install, measure, compare, boot

**Files:**
- Create `tv-home/tools/bench-native.sh`.
- Update `couch-tv-status.md` (outside the repo), with a new dated section at the top.

- [ ] **Step 1:** Build and install with the commands in the status doc appendix: `assembleRelease -PconfigJson=...`, then `adb install -r`. Find the ADB port with `adb mdns services`, or with a scan of ports 30000–50000 if mDNS misses it. Expected: `Success`, and `dumpsys package app.couchtv.launcher | grep versionName` gives `0.13.33-native.1`.
- [ ] **Step 2:** `bench-native.sh` runs each case 5 times and prints the medians:
  - `am start -W` cold, after `am force-stop`
  - warm, with HOME pressed from yes+
  - `dumpsys meminfo app.couchtv.launcher` TOTAL PSS after 60 s idle
  - `dumpsys gfxinfo app.couchtv.launcher` janky frames over 10 Dock moves and one clock roll

  Expected: every number meets the targets in Global Constraints. Record the old numbers (0.13.8, measured 5 December) next to them.
- [ ] **Step 3:** Take a screenshot (`screencap`), and also one taken with the old build. Show both to Tomer, and say which build is on the TV.
- [ ] **Step 4:** Do a full reboot. couch-tv stays in front, and the remote's yes button opens yes+. Leave the home 15 minutes untouched: no "app not available", and video comes from the cache only.
- [ ] **Step 5:** Commit `bench-native.sh` and update the status doc.
