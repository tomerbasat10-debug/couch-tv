#!/bin/sh
# Runs every local test of the native-home branch and prints one summary line per group:
#   Kotlin (tv-home, and on-tv as CI runs it), Node, browser (Playwright), Python (unittest).
#
#   JAVA_HOME=<jdk 21> PY=<python with bridge/requirements.txt> COUCHTV_PLAYWRIGHT=<folder with playwright> \
#     sh tv-home/tools/test-all.sh [kotlin] [node] [browser] [python]      (no group = all of them)
#
# Without COUCHTV_PLAYWRIGHT the browser group is skipped. The browser tests expect English (en-AU) and
# Sydney time; on a Hebrew PC give them a Playwright whose contexts default to that (see docs, test-all).
# Logs: $OUT (default build/test-all/). Exit code 1 when any group has a failure not known to be
# Windows-only (KNOWN_WINDOWS below: they pass on Linux CI and fail on Windows for environment reasons).
set -u
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
OUT=${OUT:-$ROOT/build/test-all}
PY=${PY:-python}
mkdir -p "$OUT"
cd "$ROOT"
WANT=${*:-kotlin node browser python}
bad=0

# Python files that fail on Windows only: bash is WSL there, no 0o600 file modes, no SIGHUP, no Unix sockets in
# asyncio, CRLF text. On Linux (CI) they pass. Kept in one place so a real new failure still stands out.
KNOWN_WINDOWS="test_direct_bridge test_loop_serving test_make_loop test_matter_bridge test_matter_fixtures
test_matter_service_dir test_privacy_scan_history test_release_script test_rooms_bridge test_smarthome_bridge
test_static_handler"

junit_sum() {   # folder of JUnit XML -> "tests N, failed F, skipped S"
  "$PY" - "$1" <<'EOF'
import glob, sys, xml.etree.ElementTree as ET
t = f = s = 0
for p in glob.glob(sys.argv[1] + "/*.xml"):
    r = ET.parse(p).getroot()
    t += int(r.get("tests")); f += int(r.get("failures")) + int(r.get("errors")); s += int(r.get("skipped"))
print(f"tests {t}, failed {f}, skipped {s}")
EOF
}

for g in $WANT; do case $g in
kotlin)
  (cd tv-home/android && ./gradlew --no-daemon -q :app:testDebugUnitTest --rerun) > "$OUT/kotlin-tvhome.log" 2>&1
  rc=$?; echo "kotlin tv-home: $(junit_sum tv-home/android/app/build/test-results/testDebugUnitTest) (exit $rc)"
  [ $rc -eq 0 ] || bad=1
  if [ -d remote/dist ]; then
    tv-home/android/gradlew -p on-tv/android --no-daemon -q testDebugUnitTest > "$OUT/kotlin-ontv.log" 2>&1
    rc=$?; echo "kotlin on-tv:   $(junit_sum on-tv/android/app/build/test-results/testGithubDebugUnitTest) (exit $rc;" \
      "HomeKeyRulesTest runs /bin/sh: 2 fail on Windows only)"
  else
    echo "kotlin on-tv:   skipped (build the phone remote first: cd remote && npm ci && npm run build)"
  fi
  ;;
node)
  : > "$OUT/node.log"; p=0; f=0
  for t in tests/test_*.js tests/test_*.mjs; do
    case $t in *browser*) continue;; esac
    if timeout 120 node "$t" >> "$OUT/node.log" 2>&1; then p=$((p+1)); else f=$((f+1)); echo "FAIL $t" | tee -a "$OUT/node.log"; fi
  done
  echo "node: $p passed, $f failed"; [ $f -eq 0 ] || bad=1
  ;;
browser)
  if [ -z "${COUCHTV_PLAYWRIGHT:-}" ]; then echo "browser: skipped (COUCHTV_PLAYWRIGHT not set)"; continue; fi
  : > "$OUT/browser.log"; p=0; f=0
  for t in tests/test_*browser*.mjs; do
    if timeout 240 node "$t" >> "$OUT/browser.log" 2>&1; then p=$((p+1)); else f=$((f+1)); echo "FAIL $t" | tee -a "$OUT/browser.log"; fi
  done
  echo "browser: $p passed, $f failed"; [ $f -eq 0 ] || bad=1
  ;;
python)
  : > "$OUT/python.log"; p=0; f=0; k=0
  for t in tests/test_*.py; do
    n=$(basename "$t" .py)
    if PYTHONUTF8=1 timeout 180 "$PY" "$t" >> "$OUT/python.log" 2>&1; then p=$((p+1))
    elif echo "$KNOWN_WINDOWS" | tr ' ' '\n' | grep -qx "$n" && [ "$(uname -o 2>/dev/null)" = Msys ]; then k=$((k+1))
    else f=$((f+1)); echo "FAIL $t" | tee -a "$OUT/python.log"; fi
  done
  echo "python: $p passed, $f failed, $k Windows-only failures"; [ $f -eq 0 ] || bad=1
  ;;
*) echo "unknown group: $g"; bad=1;;
esac; done
exit $bad
