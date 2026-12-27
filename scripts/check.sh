#!/usr/bin/env bash
# quiet gate runner for open-page-sync. stops at the first failure, one ok line per step.
set -u
cd "$(git rev-parse --show-toplevel)" || exit 2

if [ ! -f settings.gradle.kts ] && [ ! -f settings.gradle ]; then
  echo "FAIL gradle  (no gradle project yet)"
  exit 1
fi

export ANDROID_HOME="${ANDROID_HOME:-/home/box/android-sdk}"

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
    screenshots) cmd=(./gradlew :app:recordRoborazziDebug --tests '*LibraryScreenshotTest*') ;;
  esac
  if "${cmd[@]}" >"$log" 2>&1; then
    echo "ok   $step  $(( $(date +%s) - start ))s"
  else
    echo "FAIL $step  $(( $(date +%s) - start ))s  (full log: $log)"
    tail -n 30 "$log"
    exit 1
  fi
done
echo "all checks passed"
