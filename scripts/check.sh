#!/usr/bin/env bash
# quiet gate runner for open-page-sync. stops at the first failure, one ok line per step.
set -u
cd "$(git rev-parse --show-toplevel)" || exit 2

if [ ! -f settings.gradle.kts ] && [ ! -f settings.gradle ]; then
  echo "FAIL gradle  (no gradle project yet)"
  exit 1
fi

# planned steps once the gradle project exists: unit tests (jvm matcher), lint, assembleDebug
for step in test lint assemble; do
  log="/tmp/check-$(basename "$PWD")-${step}.log"
  start=$(date +%s)
  case "$step" in
    test) cmd=(./gradlew testDebugUnitTest) ;;
    lint) cmd=(./gradlew lintDebug) ;;
    assemble) cmd=(./gradlew assembleDebug) ;;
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
