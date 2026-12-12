#!/bin/sh
# Measures the couch-tv home on a TV over ADB and prints one Markdown table row per measure.
#
#   SERIAL=<tv-ip>:5555 [RUNS=10] [OTHER=il.co.yes.yesplus] sh tv-home/tools/bench-native.sh
#
# - cold start: force-stop, then `am start -W -n` the activity itself (not a HOME intent: on some TVs
#   that goes to the TV's own launcher). TotalTime is the system's own "Displayed" time.
# - warm return: open OTHER, then bring the home back the same way (LaunchState HOT).
# - frames: 30 Dock moves, then dumpsys gfxinfo (janky frames and percentiles).
# - memory: 60 s at rest on the home, then dumpsys meminfo (the app, and any WebView process it started).
# - hidden: 60 s behind OTHER, then a BACKGROUND trim (am send-trim-memory), the return time and a screenshot.
# Median of RUNS for the times. Run on the build you want to measure (release or benchmark).
set -eu
S=${SERIAL:?set SERIAL to the adb serial of the TV}
RUNS=${RUNS:-10}
OTHER=${OTHER:-il.co.yes.yesplus}
PKG=app.couchtv.launcher
CMP=$PKG/.MainActivity
tvsh() { adb -s "$S" shell "$@" | tr -d '\r'; }
med() { tr ' ' '\n' | grep -E '^[0-9]+$' | sort -n | awk '{a[NR]=$1} END {if (NR==0) print "n/a"; else print a[int((NR+1)/2)]}'; }
# "STATE MS" of one launch; a launch the TV's own launcher got in front of reads "UNKNOWN -"
start_ms() { tvsh am start -W -n "$CMP" | awk -F': ' '/LaunchState/ {split($2, a, " "); st=a[1]} /TotalTime/ {ms=$2} END {print (st ? st : "UNKNOWN") " " (ms ? ms : "-")}'; }
on_top() { tvsh dumpsys activity activities | grep -q "topResumedActivity=.*$PKG/"; }
# brings the home to the front and checks it is there (the TV's own launcher can take the front after a force-stop)
home() { for t in 1 2 3 4 5; do on_top && return 0; tvsh am start -n "$CMP" >/dev/null 2>&1 || true; sleep 3; done; echo "| WARNING | the home would not come to the front | |"; }

tvsh input keyevent KEYCODE_WAKEUP
echo "| measure | value | runs |"
echo "|---|---|---|"
echo "| version | $(tvsh dumpsys package $PKG | awk -F= '/versionName/ {print $2; exit}') | |"

cold=""; lost=0; webview=0
for i in $(seq "$RUNS"); do
  tvsh am force-stop $PKG
  sleep 6   # the TV's own launcher comes up after a force-stop: let it settle first
  tvsh logcat -c -b events
  r=$(start_ms)
  case "$r" in COLD*) cold="$cold ${r#COLD }" ;; *) lost=$((lost + 1)) ;; esac
  # 22 s: past CrashGuard.SETTLE_MS (20 s), so the next force-stop is not counted as a crash (issue #6)
  sleep 22
  tvsh logcat -d -b events | grep -q "SandboxedProcessService.*{$PKG" && webview=$((webview + 1)) || true
  case "$r" in COLD*) on_top || lost=$((lost + 1)) ;; esac   # started, then covered
  home
done
echo "| cold start (ms, median) | $(echo $cold | med) | $cold |"
echo "| cold starts where the TV's own launcher ended in front | $lost of $RUNS | |"
echo "| cold starts that started a WebView process | $webview of $RUNS | |"

warm=""
for i in $(seq "$RUNS"); do
  tvsh monkey -p "$OTHER" -c android.intent.category.LEANBACK_LAUNCHER 1 >/dev/null 2>&1 || tvsh monkey -p "$OTHER" 1 >/dev/null 2>&1
  sleep 8
  r=$(start_ms); warm="$warm ${r#* }"
  sleep 4
done
echo "| warm return from $OTHER (ms, median) | $(echo $warm | med) | $warm |"

home; sleep 5
tvsh dumpsys gfxinfo $PKG reset >/dev/null
for i in $(seq 15); do tvsh input keyevent KEYCODE_DPAD_RIGHT; done
for i in $(seq 15); do tvsh input keyevent KEYCODE_DPAD_LEFT; done
sleep 2
g=$(tvsh dumpsys gfxinfo $PKG)
echo "| frames rendered (30 Dock moves) | $(echo "$g" | awk -F': ' '/Total frames rendered/ {print $2; exit}') | |"
echo "| janky frames | $(echo "$g" | awk -F': ' '/^Janky frames:/ {print $2; exit}') | |"
for p in 50 90 95 99; do echo "| frame time ${p}th percentile | $(echo "$g" | awk -F': ' "/^${p}th percentile/ {print \$2; exit}") | |"; done

sleep 60
m=$(tvsh dumpsys meminfo $PKG)
echo "| PSS at rest, app (KB) | $(echo "$m" | awk '/TOTAL PSS:/ {print $3; exit}') | |"
for k in "Java Heap" "Native Heap" "Code" "Graphics"; do echo "| - $k (KB) | $(echo "$m" | awk -v k="$k:" 'index($0, k) {print $(NF-1); exit}') | |"; done
echo "| WebView objects alive | $(echo "$m" | awk '/WebViews:/ {print $NF; exit}') | |"
sb=$(tvsh dumpsys meminfo | awk "/sandboxed_process/" | head -1 | sed "s/^ *//")
echo "| WebView process PSS | ${sb:-none} | |"

# Behind OTHER (onTrimMemory, HomeMemory.kt): PSS after 60 s hidden, again after Android's BACKGROUND trim, then the
# return to the home (target 200 ms or less) and a screenshot to check the Dock icons and posters came back.
tvsh monkey -p "$OTHER" -c android.intent.category.LEANBACK_LAUNCHER 1 >/dev/null 2>&1 || tvsh monkey -p "$OTHER" 1 >/dev/null 2>&1
sleep 60
pss() { tvsh dumpsys meminfo $PKG | awk '/TOTAL PSS:/ {print $3; exit}'; }
hid=$(pss)
echo "| PSS after 60 s behind $OTHER (KB) | ${hid:-gone (killed)} | |"
tvsh am send-trim-memory $PKG BACKGROUND >/dev/null 2>&1 || true
sleep 3
echo "| PSS after a BACKGROUND trim (KB) | $(pss) | |"
r=$(start_ms); back=${r#* }
verdict=$( [ "$back" != "-" ] && [ "$back" -le 200 ] 2>/dev/null && echo "ok, target 200" || echo "over the 200 target" )
echo "| return to the home after the trim (ms) | $back ($verdict) | ${r%% *} |"
sleep 3
SHOT=${SHOT:-bench-after-trim.png}
adb -s "$S" exec-out screencap -p > "$SHOT" 2>/dev/null && echo "| screenshot after the return (check the Dock icons and posters) | $SHOT | |"
