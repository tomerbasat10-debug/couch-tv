# Issue cards: optimise and debug (plan docs/superpowers/plans/2026-12-09-optimize-and-debug.md)

Each card: evidence → hypothesis → test → fix → re-measure. One fix at a time.
Status: OPEN | TESTING | FIXED (measured) | WONTFIX (why) | DEFERRED (to stage N)

---

## #1 A WebView engine and renderer start with every cold start
- **Status:** FIXED (782dd29e; WebEngineTest RED "expected 0 but was 1" → GREEN). Measured (bench 20:30, benchmark build,
  after-1-webengine.md vs baseline-release.md): cold start median 826 → **692 ms**; WebView process 10/10 → **0/10**;
  PSS 105.5 + 34.9 = 140 MB → **79.0 MB** (Java 41.6 → 24.8, Native 23.4 → 20.9, Graphics 19.4 → 16.3); warm return
  149 → 140 ms. Frames this run: 95th 23 ms, 99th 32 ms, 4 janky (baseline 18/25/1): one 30-press run each, aerial
  playing under both; judge in stage 3 over several runs, not from this.
- **Note:** these are process cold starts on a warm box (page cache, saved data). Boot-to-home after a reboot is not
  measured yet; Tomer pointed this out (9 Dec 20:3x). Add a boot measurement (reboot ×3).
- **Was:** CONFIRMED by the baseline and the startup trace:
  - 10 of 10 cold starts start `sandboxed_process0` (PSS 34.9 MB) on top of the app's 105 MB.
  - startup trace 20:05: inside performCreate, `StartupController.triggerChromiumStartup…` 421.8 ms +
    `WebViewChromiumFactoryProvider.initialize` 105.7 ms + WebView apk/dex ≈ 30 ms ≈ **560 ms of onCreate's 1080 ms**.
- **Evidence (9 Dec, release 67bcafec):** cold start at 19:33:51.063 (am_proc_start app), then 19:33:51.553
  am_proc_start `com.google.android.webview:sandboxed_process0 ... {app.couchtv.launcher/...}`, with no web
  screen open. meminfo at rest earlier: `WebViews: 1`.
- **Hypothesis:** `MainActivity.onCreate` line 176 `WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)`
  initialises the WebView provider (Chromium) on every start, which warms up a renderer process.
- **Test:** remove/guard the call (only when a web screen is made), cold start ×10: no sandboxed_process
  start in events, Displayed time and PSS (app + sandbox) before/after.
- **Fix idea:** call it inside `makeWebView()` (first WebView of the process) instead of onCreate.

## #6 When couch-tv's process dies, the TV's own launcher (tvlauncher) takes the screen
- **Status:** FIXED (measured on the TV, 9 Dec 20:12, benchmark build with 50cb2d65): start + force-stop ×3 within
  21 s, then start → couch-tv in front (task t727), 0 `couchtv.guard` lines. Before: 2 force-stops → 5 minutes of
  tvlauncher. Still to check in stage 1: a real memory kill behind yes+, and Home from yes+ after it.
- **Device evidence for the fix:** `dumpsys activity exit-info app.couchtv.launcher`: force-stops are
  reason=10 USER REQUESTED (subreason FORCE STOP); a WebView sandbox memory kill on 26 Nov was reason=3 LOW_MEMORY.
- **Evidence (9 Dec):** after `am force-stop app.couchtv.launcher` the system starts its resolved home,
  com.google.android.tvlauncher; a couch-tv launch right after can end with tvlauncher in front
  (run 3: LaunchState UNKNOWN, topResumedActivity tvlauncher). First benchmark: 7 of 10 cold starts lost this way.
  On a 2 GB box the low-memory killer can do the same to couch-tv while an app runs; Back/Home then shows tvlauncher.
- **ROOT CAUSE FOUND (19:44):** logcat `couchtv.guard: couch-tv crashed twice lately: the TV's own home
  (com.google.android.tvlauncher) is on screen for a few minutes`. CrashGuard counts every start that dies before
  SETTLE_MS (20 s) as a crash (key "starts"), whatever killed it; two within WINDOW_MS (3 min) → standingAside for
  ASIDE_MS (5 min): MainActivity opens tvlauncher and FireWatch stops bringing couch-tv back. The benchmark's
  force-stops triggered it; on a 2 GB box the low-memory killer does the same (Home, then straight into yes+:
  couch-tv is killed in the background before 20 s, twice → 5 minutes of Google TV).
- **Fix (stage 1, TDD):** on API 30+, before counting an unsettled start, read
  `ActivityManager.getHistoricalProcessExitReasons(pkg, 0, 5)` for that process: count only REASON_CRASH,
  REASON_CRASH_NATIVE, REASON_ANR, REASON_INITIALIZATION_FAILURE; never REASON_LOW_MEMORY, REASON_USER_REQUESTED,
  REASON_USER_STOPPED, REASON_SIGNALED with SIGKILL from lmkd, REASON_EXIT_SELF, REASON_DEPENDENCY_DIED.
  Below API 30 keep today's rule. Also check whether the box reports LMK kills as LOW_MEMORY or SIGNALED.
- **Older hypothesis (still to check after the fix):** FireWatch only reacts to the Home key; nothing brings
  couch-tv back when the system shows tvlauncher by itself (process death while in front).
- **Test:** kill couch-tv while yes+ is in front (`am kill` / `am force-stop`), press Back and Home: which home shows?
  Also `dumpsys activity processes` oom_adj of couch-tv while an app is in front (is it cached and killable?).
- **Fix ideas:** FireWatch also watches window changes to tvlauncher and brings couch-tv back; keep couch-tv's
  process important (a small foreground/persistent service or a bound service from FireWatch, which the
  accessibility service already keeps alive); lower couch-tv's memory (#2) so it is killed less.

## #2 Memory at rest ≈ 128 MB (target ≤ 80 MB)
- **Status:** OPEN (stage 2)
- **Evidence (9 Dec):** TOTAL PSS 127,720 KB; Java heap 27 MB, Graphics (GL mtrack) 39 MB, Native 12 MB, Code 12 MB.
- **Baseline (bench 19:54, release):** app PSS 105.5 MB (Java 41.6, Native 23.4, Code 6.2, Graphics 19.4) + WebView
  sandbox 34.9 MB = **140 MB**.
- **Heap dump 20:09 (benchmark):** 29.9 MB reachable; byte[] 12.3 MB of which **185 × 64 KB = 11.6 MB** are
  ExoPlayer's DefaultAllocator segments (AerialPlayer `setTargetBufferBytes(16 MB)`); Strings 4.4 MB (95k, much of it
  ICU/locale data from Chromium/ICU init → #1); int[] 2.6 MB.
- **Next suspect order:** #1 (WebView, ~35 MB + Chromium in-process), ExoPlayer target buffer (16 MB → measure 6–8 MB
  against stalls on 1080p aerials), Posters LRU, still bitmap.
- **Suspects, in order:** #1 (WebView engine in-process), Posters LRU budget 24 MB (HomeText.kt), the full-screen
  still bitmap kept under the playing video (BackgroundView), Matter init in App.onCreate (stage 6 removes it),
  GL surfaces (SurfaceView + hardware layers).
- **Test:** heap dump (tools/trace.sh heap on the benchmark build) + meminfo per change.

## #3 Matter starts at every app start
- **Status:** DEFERRED (stage 6: Matter leaves the build)
- **Evidence:** `App.onCreate` runs `DiscoveryChipResolver.install` and `Matter.init` before anything else.
  Tomer does not use Matter (9 Dec).

## #4 The signing key is the PC's Android debug key
- **Status:** DEFERRED (stage 7)
- **Evidence:** release and benchmark APKs certificate SHA-256 3b6bb560…26bbd20 = `~/.android/debug.keystore`
  (COUCHTV_KEYSTORE not set). Losing that file means the TV can no longer be updated without uninstalling.
- **Fix:** back it up; build with COUCHTV_KEYSTORE pointing at the backed-up copy.

## #5 The updater looks at Seagey/couch-tv
- **Status:** DEFERRED (stage 7)
- **Evidence:** BuildConfig.UPDATE_REPO default "Seagey/couch-tv"; his APK is signed with another key, so the
  gear's update dot can never install.

## #7 Three JS tests failing
- **Status:** FIXED (bec2d46a). They were not "pre-existing": test_home_return and test_design_code_android7 failed
  because of the native-home refactor (app cache moved to HomeData; the sylvan.apple.com domain-config); now check
  the same promises where the code lives. test_opens_house called `python3`, which is only a Store stub on Windows.
  All three pass (176 + all + 343 checks).

## #8 PhoneServerTest flaky in the full suite
- **Status:** WATCH (not reproduced). 3 full runs with --rerun-tasks (403 tests each, 9 Dec 20:3x): 0 failures.
  Task 8's report: a different test each run (healthSaysOnlyWhetherPaired, bigJsonRefused) while several agents
  built in parallel; the server uses NanoHTTPD's 5 s socket read timeout (srv.start(5000)): likely timeouts under
  load. If it comes back, raise the test's timeout rather than touch the server.

## Known from the native-home ledger (to triage in stage 1)
- ~40 deferred minors: `.superpowers/sdd/2026-12-05-native-home/progress.md`, lines "minor (deferred)".
- TV checks still open: black gap between aerials, PixelCopy on Amlogic, Hebrew layout, Dock lean, BOOT_COUNT.
