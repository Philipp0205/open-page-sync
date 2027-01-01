#!/usr/bin/env bash
# quiet gate runner for open-page-sync. stops at the first failure, one ok line per step.
set -u
cd "$(git rev-parse --show-toplevel)" || exit 2

if [ ! -f settings.gradle.kts ] && [ ! -f settings.gradle ]; then
  echo "FAIL gradle  (no gradle project yet)"
  exit 1
fi

export ANDROID_HOME="${ANDROID_HOME:-/home/box/android-sdk}"

# junit xml is copied out after each test step, because recordRoborazziDebug reuses and overwrites
# app/build/test-results/testDebugUnitTest. counts come from the copies.
results="/tmp/check-results-$(basename "$PWD")"
rm -rf "$results"
count_tests() {
  python3 - "$1" <<'PY'
import sys, pathlib, xml.etree.ElementTree as ET
t = f = s = 0
for x in pathlib.Path(sys.argv[1]).glob("*.xml"):
    r = ET.parse(x).getroot()
    t += int(r.get("tests", 0)); f += int(r.get("failures", 0)) + int(r.get("errors", 0)); s += int(r.get("skipped", 0))
print(f"{t} tests, {f} failed, {s} skipped")
PY
}

# steps: matcher jvm tests, app jvm unit tests, android lint, debug apk, then the roborazzi screenshot
# tests in record mode (writes app/screenshots/*.png). the matcher cli start scripts are built as well.
for step in test test-app lint assemble screenshots; do
  log="/tmp/check-$(basename "$PWD")-${step}.log"
  start=$(date +%s)
  case "$step" in
    test) cmd=(./gradlew :matcher:test :matcher:installDist) ;;
    test-app) cmd=(./gradlew :app:testDebugUnitTest) ;;
    lint) cmd=(./gradlew :app:lintDebug) ;;
    assemble) cmd=(./gradlew :app:assembleDebug) ;;
    screenshots) cmd=(./gradlew :app:recordRoborazziDebug --tests '*ScreenshotTest*') ;;
  esac
  case "$step" in
    test) xml=matcher/build/test-results/test ;;
    test-app|screenshots) xml=app/build/test-results/testDebugUnitTest ;;
    *) xml= ;;
  esac
  if "${cmd[@]}" >"$log" 2>&1; then
    counts=
    if [ -n "$xml" ] && [ -d "$xml" ]; then
      mkdir -p "$results/$step" && cp "$xml"/*.xml "$results/$step/" 2>/dev/null
      counts="  ($(count_tests "$results/$step"))"
    fi
    echo "ok   $step  $(( $(date +%s) - start ))s$counts"
  else
    echo "FAIL $step  $(( $(date +%s) - start ))s  (full log: $log)"
    tail -n 30 "$log"
    exit 1
  fi
done
echo "all checks passed"
