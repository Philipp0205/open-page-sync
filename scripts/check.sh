#!/usr/bin/env bash
# quiet gate runner for open-page-sync. stops at the first failure, one ok line per step.
set -u
cd "$(git rev-parse --show-toplevel)" || exit 2

if [ ! -f settings.gradle.kts ] && [ ! -f settings.gradle ]; then
  echo "FAIL gradle  (no gradle project yet)"
  exit 1
fi

# steps: jvm unit tests (matcher), then the matcher cli install (compiles main + builds the start scripts).
# lint and the android debug build come back with the android module.
for step in test build; do
  log="/tmp/check-$(basename "$PWD")-${step}.log"
  start=$(date +%s)
  case "$step" in
    test) cmd=(./gradlew test) ;;
    build) cmd=(./gradlew installDist) ;;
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
