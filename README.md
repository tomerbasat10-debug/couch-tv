<p align="center"><img src="docs/screens/native/home.jpg" alt="The native couch-tv home: the clock and date at the top left, weather and the person switch at the top right, and the app Dock at the bottom, over the Silk background" width="100%"></p>

<p align="center">
  <b>A native Android TV home screen, rebuilt for speed on low-memory boxes.</b><br>
  The clock, your apps in your order, Keep watching, weather, Shabbat times and a settings menu,
  drawn natively instead of in a web page. A fork of <a href="https://github.com/Seagey/couch-tv">couch-tv</a> by Joshua Seage.
</p>

<p align="center">
  <a href="https://github.com/tomerbasat10-debug/couch-tv/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/tomerbasat10-debug/couch-tv?style=flat-square&label=release&color=5b5bd6"></a>
  <a href="LICENSE"><img alt="MIT licence" src="https://img.shields.io/badge/licence-MIT-3a3a40?style=flat-square"></a>
  <img alt="Android TV and Google TV, Android 6 and newer" src="https://img.shields.io/badge/Android%20TV-6%2B-3a3a40?style=flat-square">
</p>

<p align="center"><b>
  <a href="#install">Install</a>
  &nbsp;·&nbsp; <a href="#what-you-get">What you get</a>
  &nbsp;·&nbsp; <a href="#why-a-native-home">Why native</a>
  &nbsp;·&nbsp; <a href="#for-developers">Developers</a>
</b></p>

## Why a native home

The original couch-tv home is a web page inside Android's WebView. On a strong TV that is fine. On a
2 GB set top box, where the operator's own apps already fill the memory, it was slow: about 1.9 MB of
JavaScript loaded at every start, the home and its WebView took more memory than anything else on
the box, and when Android closed the home to make room, coming back meant starting from nothing.

This fork draws the everyday home in native Android views. The screens you open only now and then
(couch-tv Studio, kids mode, smart home and the other web screens) still use the original web code,
opened on demand and closed again when you leave.

Measured on the box it was built for (Amlogic S905X5M, 2 GB, Android 14), ten runs each:

| | Before (web home) | This fork |
|---|---|---|
| Cold start to a full home | 707 ms | **590 ms** |
| Starts that loaded the WebView engine | 2 of 10 | **0 of 10** |
| Moving along the Dock, 95th percentile frame | 36 ms | **24 ms** |
| Moving along the Dock, 99th percentile frame | 42 ms | **29 ms** |
| Memory at rest (the home's own PSS) | 79.5 MB | 80.5 MB |

Earlier measurements of the plain web home on the same box: 162 MB for the home plus 55 MB for its
WebView renderer.

## What you get

- **Backgrounds:** Apple TV aerial videos, streamed from Apple's servers while the home is on screen
  (nothing of Apple's is in this repository or the app), or **Silk**, still backgrounds made for this
  project that never stream.
- **The clock:** a large glass clock, or a small corner clock with the date and the place in the
  video. After five minutes without the remote a tall screensaver clock takes over, tinted from the
  picture.
- **The Dock:** your apps in your order, with Settings and More apps at the end. Hold OK on an app
  to move it, hide it or uninstall it. More apps opens a full grid and fades the cards underneath.
- **Keep watching and the Top Shelf:** what each app says you are part way through, and what the app
  in focus offers.
- **Weather** from Open-Meteo, **Shabbat** candle lighting, havdalah and the parasha, **reminders**
  and **Now playing**.
- **Who is watching:** one circle at the top right that switches between the people in the house.
- **Sleep timer** and the other quick buttons at the top.
- **A native settings menu:** a glass card on the right, in 17 languages including Hebrew and Arabic
  (right to left). It writes to the same place as the original web settings, so nothing is lost.

<p align="center">
  <img src="docs/screens/native/settings.jpg" alt="The native settings card on the right: Look, Weather, Apps, Top buttons, Shabbat, People, Language and This TV" width="49%">
  <img src="docs/screens/native/more-apps.jpg" alt="More apps: every installed app in a grid over the background" width="49%">
</p>

## Install

1. **Download** `couch-tv-home.apk` from the
   [latest release](https://github.com/tomerbasat10-debug/couch-tv/releases/latest).
2. **Switch on debugging** on the TV: Developer options, then USB debugging (and Network debugging
   if your TV has it), as in [docs/SETUP.md](docs/SETUP.md) step 1.
3. **Install it and make it the home** from a computer with this repository. The original setup
   script copies the app, makes it the home, sets up the Home button watch and hands the app your
   `config.json` (names, town, clock):
   ```sh
   TV_IP=<tv address> APK=couch-tv-home.apk sh tv-home/tools/apply.sh
   ```
   Only want the app? `adb install -r couch-tv-home.apk` installs it without changing anything else.
   The details, and how to undo everything, are in [docs/SETUP.md](docs/SETUP.md) and
   [docs/UNINSTALL.md](docs/UNINSTALL.md).

**Already have the original couch-tv on the TV?** This fork's releases are signed with a different
key, so Android will not install one over the other. Uninstall the original first (your TV's own
settings stay; the home's settings are set again by `apply.sh`).

**Updates:** Settings, This TV, Updates checks this fork's releases. Android always asks at the TV
before it installs anything. Your settings live in the app's own storage, not in the APK, so an
update keeps them.

## Status and limits

- Built and tested on one box (an Amlogic S905X5M set top box with Android 14 and 2 GB of memory)
  and on the Android TV emulator. Other Android TVs should work, but they have not been tried yet.
- Only the Android home is native. The phone remote, the bridge and the versions for Samsung, LG,
  Roku, Apple TV and the rest are the original couch-tv, unchanged: see the
  [original project](https://github.com/Seagey/couch-tv) for those.
- The aerial videos need the internet and Apple's servers. Silk works offline.

## For developers

- **The native home:** `tv-home/android/app/src/main/java/app/couchtv/launcher/home/`.
- **Tests:** the home's unit tests (JUnit and Robolectric), run from `tv-home/android`:
  ```sh
  ./gradlew testDebugUnitTest
  ```
  Remote key flows for an emulator or a TV are in [.maestro/](.maestro/README.md), and
  `tv-home/tools/test-all.sh` runs every group (Kotlin, Node, browser, Python).
- **Releases:** `scripts/fork_release.py build` checks the signing key, bumps the version, runs the
  tests and builds; `publish --version 0.13.33.N` checks that no private data is in the commits it
  pushes, then tags and publishes `couch-tv-home.apk`.
- **Changes to the original's files** are listed in [docs/fork-changes.md](docs/fork-changes.md), so
  updates from upstream merge cleanly.
- Design notes and plans (in Hebrew) are in `docs/superpowers/`.

## The original project

Everything else couch-tv does, the phone remote, the bridge, kids mode, Studio and the other TVs, is
the original project's work and is documented in [its README](https://github.com/Seagey/couch-tv#readme)
and in [docs/](docs/README.md). The sections below are kept from it because they still apply to this
fork's app. Topics the docs link to here are in the original README:

- <a name="three-ways-to-run-it"></a>[Three ways to run it](https://github.com/Seagey/couch-tv#three-ways-to-run-it)
- <a name="will-it-work-on-my-tv"></a>[Will it work on my TV?](https://github.com/Seagey/couch-tv#will-it-work-on-my-tv)
- <a name="settings-on-the-tv"></a>[Settings on the TV](https://github.com/Seagey/couch-tv#settings-on-the-tv) (this fork's home has its own native settings card, above)
- <a name="kids-mode"></a>[Kids mode](https://github.com/Seagey/couch-tv#kids-mode)

## couch-tv Studio (optional)

[couch-tv Studio](https://couchtv.joshuaseage.com) is a website for designing your TV
home: place the clock, the dock and widgets where you like, then send the design to your TV with a
short code. It also has a gallery of designs other people made.

- **couch-tv stays free and open source** (MIT). Studio is an optional hosted service, run
  separately, and its source is not open. You never need it to use couch-tv.
- **Off until you turn it on.** Installing or updating couch-tv never switches it on. Until someone
  at the TV turns it on (Home settings, Designs; couch-tv Studio before 0.13.9) or types a code there, the TV asks Studio
  for nothing. Turning **Your design** off (before 0.13.9, Back to my classic home) switches it off again in one step.
- **What the TV sends to Studio:** the code you typed, with no cookies and no referrer. From
  0.13.12 the Android apps add two numbers with it: the Couch TV version and the TV's total memory in
  MB, so Studio's "Will it play on your TV?" can answer for a TV you added in My TVs. From 0.13.13 they also
  say what kind of TV it is: the platform (Google TV, Android TV or Fire OS), the Android version number,
  the memory, the screen size and the model name (such as "Smart TV Pro"). No serial number, no ids, no
  address, no location. While a
  design is on, the TV also fetches the fonts the design names from Studio, and the design's
  background video, if it has one, by the video's id and a size (720p or 1080p, short clip or long
  loop), with no cookies and no referrer; once it has played, the TV keeps its own copy and does
  not ask again. While a news,
  scores, markets or commute widget is on, it asks Studio once a day whether that source is paused.
  **Open this home in couch-tv Studio** (called Share this home on 0.13.0 to 0.13.2) sends the
  layout of the home you have now, without names, photos, places, keys or calendar links.
- **Bring the home you have now into Studio.** On the TV: Home settings, Designs, **Open this
  home in couch-tv Studio**. The TV shows a QR code and a 10 letter code; scan it, or type the code
  under "Already use couch-tv from GitHub?" on Studio's start screen. It opens as a design you can change, keep
  in My designs and send back. Only the look (scenes, clock, glass, the dock's style and size,
  Keep watching and Now playing on or off) and the dock's apps go, in order. On a TV older than 0.13, do it from the computer that set it up: open Studio, press **Open my config.json** and
  pick the `config.json` in your couch-tv folder. It brings the look from `home`; your people,
  weather place, bridge, Home Assistant and Plex sections are left out on purpose. Never pick `.env`:
  it only holds keys, and Studio does not need it. Step by step, with pictures: Studio's help,
  "Bring your couch-tv home into Studio".
- **What never leaves the TV:** your watch history, your people, things typed at home (the note,
  lists, the guest Wi-Fi password, the house guide, a calendar address) and a Home Assistant token.
  A design or a share refuses anything that looks like a token or a private key.
- **What it costs:** making a design and the starter designs are free. Some gallery designs cost a
  little. The gallery takes a flat 20% of a sale, and the person who made the design keeps 80%,
  less the card payment fee.
- Every setting a design can carry, and the checks the TV makes on it: [docs/CONFIG.md, Design](docs/CONFIG.md#design-design-from-couch-tv-studio).

## Android permissions, and why

Every permission the Android apps ask for, read from their manifests. Several strong ones are not
granted when you install: they are granted over ADB, after you allowed that computer or app at the
TV, and only for the feature that needs them. `tests/test_docs_permissions.py` fails if a manifest
gains a permission these tables do not explain.

**The TV home** (`tv-home/`, the app called Home, options A and B):

| Permission | Granted | Why |
|---|---|---|
| `INTERNET` | On install | The home's own page: your bridge on the home network (option B), the weather, posters, the update check and the widgets you add |
| `ACCESS_NETWORK_STATE` | On install | To tell whether the TV is online before it asks for anything |
| `READ_TV_LISTINGS` | By `apply.sh` | Keep watching: reads Android's Watch Next list (what each app says you are part way through). Read only |
| `PACKAGE_USAGE_STATS` | Only with `SCREEN_TIME=1`, or when you switch Home on in the TV's Usage access screen | The Screen time widget: today's time in each app. Off unless you ask for it |
| `SYSTEM_ALERT_WINDOW` | By `apply.sh`, only when `config.json` has a doorbell | The doorbell card over whatever is playing. The next `apply.sh` run without a doorbell takes it back |
| `BLUETOOTH_CONNECT` | Android 12 and newer: only when you press OK on a Batteries widget and pick Allow on Android's question | The Batteries widget: the charge left in remotes and controllers paired with the TV. Only their names and levels, kept on the TV |
| `BLUETOOTH` | On install, Android 11 and older only | The same Batteries widget, on older Android: lists the paired remotes and controllers |
| `REQUEST_INSTALL_PACKAGES` | Android asks you once | Updates: hands a new release to Android's installer, which always asks the person at the TV first |
| `REQUEST_DELETE_PACKAGES` | On install | Hold OK on an app, Uninstall: opens Android's own remove dialog, which always asks first |
| `WRITE_SECURE_SETTINGS` | By `apply.sh`, on a Fire TV only | Keeps the Home button watch switched on after updates and restarts |
| `WRITE_SETTINGS` | By `apply.sh` | The screensaver quick button shortens the screen timeout for a moment so the TV starts its own screensaver |
| `RECEIVE_BOOT_COMPLETED` | On install | Puts the Home button watch back after a restart or an update |

**The on-TV app** (`on-tv/`, Couch TV, option C, the bridge inside the TV):

| Permission | Granted | Why |
|---|---|---|
| `INTERNET` | On install | The phone remote's server on your home network, and finding shows |
| `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE` | On install | To see the network and Wi-Fi connection the phone remote uses |
| `CHANGE_WIFI_MULTICAST_STATE` | On install | Hears the TV's own wireless debugging port being announced on the network, so the app can connect to the TV's ADB |
| `WAKE_LOCK` | On install | Keeps Wi-Fi awake so the phone remote can still reach the TV |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE` | On install | Keeps the phone remote's server running, declared to Android as "Local-network server for a phone remote control of this TV" |
| `POST_NOTIFICATIONS` | Not asked for by the app | Lets the notice Android shows while that server runs appear on Android 13 and newer |
| `RECEIVE_BOOT_COMPLETED` | On install | Starts the server again after a restart or an update |
| `QUERY_ALL_PACKAGES` | On install | To tell which streaming apps are installed, so the remote can open them. This app is sideloaded, not from a store |
| `REQUEST_DELETE_PACKAGES` | On install | Settings, Undo Couch TV: lets the app bring up Android's own "Uninstall?" question for itself. It removes nothing on its own |
| `SYSTEM_ALERT_WINDOW` | By the app over the TV's own ADB, after you press Allow | Lets it open apps from the background when you pick one on the phone |
| `WRITE_SECURE_SETTINGS` | The same way | Switches wireless debugging back on after a restart, and the Home button watch on a Fire TV |
| `READ_TV_LISTINGS`, `READ_EPG_DATA` | The same way | Keep watching: reads Android's Watch Next rows to name what is playing when an app does not say. Read only |
| `PACKAGE_USAGE_STATS` | The same way, or from a computer where Fire OS blocks the TV's own ADB | Fire TV only in use: lets the home watch see Amazon's home come forward on Fire OS builds where the accessibility watch never connects |

**The sync helper** (`sync/`, only for [Two TVs, one show](docs/SYNC.md)):

| Permission | Granted | Why |
|---|---|---|
| `INTERNET` | On install | A tiny clock answer on the home network, so the computer can time two TVs together. It reveals only the TV's uptime |

**Services the apps hold** (Android binds these; the app does not ask for them):

- **Self repair** (`SelfRepair`, Couch TV on-TV app): a background job about every 15 minutes that puts the watch and the permissions back if Android dropped them. It opens no screen and reads nothing.
- **Home button watch** (`FireWatch`, Home) and **home watch** (`WatchService`, Couch TV): accessibility
  services, off until a computer switches them on. They see which window came forward, by its app and
  screen name, and put couch-tv's home back when the TV opens its own. They read no screen content. On a
  TCL with the Google TV home installed, the Home button watch also shows a black overlay for up to 6
  seconds when the TV wakes, so the Google TV home does not flash.
  The Home one declares the screen reading capability only because some TVs (a TCL on Android 12)
  send window events to nothing else.
- **Home button watch check** (`WatchRepair`, Home): a job Android runs about every 15 minutes, even
  when the app is not open. Where a computer granted secure settings and the Home button watch is
  listed as on but not running, it switches the watch back on. A watch you switched off stays off.
  It reads nothing from the screen.
- **Home gear button** (`KeyWatch`, Home): an accessibility service you switch on yourself in
  Accessibility. It catches only the remote's gear button.
- **Spotify playback access** (`SpotifySessionAccess`, Home): a notification listener you switch on yourself
  in Android settings, only when you turn on the Spotify card. It lets the home read the Spotify TV app's
  song and send previous, play or pause and next. It reads no notifications.
- **Spotify Now playing card** (`SpotifyMediaListener`, Home): a notification listener that `apply.sh` grants
  over ADB (docs/CONFIG.md, Spotify). The home asks it only when `spotify.enabled` is on: it reads the
  Spotify app's song, cover and position from the TV's own media session and sends its playback buttons,
  with no account and nothing sent to Spotify. It reads no notifications.
- **TCL placeholder input** (`TclPlaceholderInput`, Home): an empty TV input, switched on only on a
  TCL, so TCL's start manager lets Home start at power on. It shows nothing and receives nothing.
- **Sync listener** (`Listener`, sync helper): a notification listener, granted over ADB, only so the
  helper may read the play position of the show on screen. It does nothing with notifications. Its
  commands come only from ADB.
- `tests/fake-player/` and `sync/testplayer/` are test apps for checks on a real TV. They are not
  in a release.

**What the TV home talks to.** Your bridge or the on-TV app on your home network; Open-Meteo for
the weather (and air quality, surf and place search when you use them); JustWatch for posters;
Bing for the daily picture and FotMob for football scores (both only when you turn those on, in the Android TV app); YouTube's image host (`i.ytimg.com`) for the picture on a YouTube video card, named by that video's
id, once the bridge has found the video (option B); GitHub for the update check (only with updates on); Home Assistant on your home network, if you set
it up; couch-tv Studio only once it is turned on (above); and, only while that widget is on the
home, its own source (news feeds, ESPN for scores, Yahoo Finance for markets, OSRM for commute
times, your own calendar address). The home's page rules allow any https address, because the
calendar and video links in Home settings are addresses you choose. A design carries no code and
no outside links, and the TV drops any it finds. The bridge (option B) also looks up each YouTube
video it writes down on YouTube's public results page, by its title and channel, with no key and no
sign in, to find the exact video for its card.

## Credits

- The five scene backgrounds (`scene-*.jpg`) were generated for this project and are free to use.
  The Classic look's photos are Creative Commons from Wikimedia Commons. Both are listed in
  `tv-home/web/backgrounds/CREDITS.md`.
- The streaming app logos in `remote/src/app-logos/` belong to their owners.
- Fonts: Inter and Antonio (both SIL Open Font Licence).
- Show data and posters: JustWatch (credit them if you publish anything built on this).
- Weather data by [Open-Meteo.com](https://open-meteo.com/) (CC BY 4.0); the TV says "Weather data by Open-Meteo.com" under the forecast, air quality and surf it opens. Town search: Open-Meteo's place search, location data based on [GeoNames](https://www.geonames.org/) (CC BY 4.0), credited beside the town search on the phone page.
- The doorbell card and Home Assistant scenes on the TV started in the
  [roliusz fork](https://github.com/roliusz/couch-tv).
- The no-computer install for option A came from
  [udhava2-stack](https://github.com/Seagey/couch-tv/pull/14).
- Kids mode: idea from Natalie Bruss (@nataliebruss on Instagram).
- The Bluetooth and Network buttons, Amazon YouTube support and the Fire TV Stick guide came from
  the [killy10o10 fork](https://github.com/killy10o10/couch-tv); the unpaired TV guard from the
  [Justin1491 fork](https://github.com/Justin1491/couch-tv).
- Couch TV Setup (`setup-app/`): the Fire TV setup builds on
  [couch-tv-setup](https://github.com/killy10o10/couch-tv-setup) by killy10o10 (MIT); the reused
  parts and their notice are in `setup-app/THIRD-PARTY.md`.
- This fork's native home, settings card, Silk handling and release tooling: [tomerbasat10-debug](https://github.com/tomerbasat10-debug), built with Claude.

## Who made it

couch-tv is made by [Joshua Seage](https://joshuaseage.com), who builds with AI and runs [in house AI training for businesses](https://joshuaseage.com/in-house-ai-training). This fork is maintained by [tomerbasat10-debug](https://github.com/tomerbasat10-debug).

<p align="center"><sub>MIT licence, see <a href="LICENSE">LICENSE</a>. Your settings, secrets and watch history stay on your own computer and TV: <a href="docs/HOW-IT-WORKS.md#privacy-and-safety">privacy and safety</a>.</sub></p>
