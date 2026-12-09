#!/bin/sh
# Records one Perfetto trace on the TV and copies it here.
#   SERIAL=<tv-ip>:5555 sh tv-home/tools/trace.sh startup|idle|heap [out-dir]
# startup: force-stops the home, starts the trace, then starts the home 1 s later.
set -eu
S=${SERIAL:?set SERIAL to the adb serial of the TV}
KIND=${1:?startup, idle or heap}
OUT=${2:-.}
HERE=$(cd "$(dirname "$0")" && pwd)
CFG="$HERE/perfetto/$KIND.pbtx"
[ -f "$CFG" ] || { echo "no config $CFG"; exit 1; }
NAME="couchtv-$KIND-$(date +%Y%m%d-%H%M%S).pftrace"
DEV=/data/misc/perfetto-traces/$NAME
export MSYS_NO_PATHCONV=1
adb -s "$S" shell input keyevent KEYCODE_WAKEUP
[ "$KIND" = startup ] && adb -s "$S" shell am force-stop app.couchtv.launcher && sleep 2
adb -s "$S" shell perfetto --background --txt -c - -o "$DEV" < "$CFG" >/dev/null
[ "$KIND" = startup ] && sleep 1 && adb -s "$S" shell am start -n app.couchtv.launcher/.MainActivity >/dev/null
# wait for perfetto to finish writing
while adb -s "$S" shell pidof perfetto >/dev/null 2>&1; do sleep 2; done
adb -s "$S" pull "$DEV" "$OUT/$NAME" >/dev/null
adb -s "$S" shell rm -f "$DEV"
echo "$OUT/$NAME"
