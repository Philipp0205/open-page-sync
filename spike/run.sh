#!/usr/bin/env bash
# one command: build the matcher cli, then render pages, OCR, match and write spike/results.{md,json}.
# usage: spike/run.sh [data-dir]   (default /tmp/ops-spike-data, see spike/README.md)
set -eu
cd "$(git rev-parse --show-toplevel)"
export OPS_SPIKE_DATA="${1:-${OPS_SPIKE_DATA:-/tmp/ops-spike-data}}"
./gradlew -q installDist
PY="${PYTHON:-$OPS_SPIKE_DATA/.venv/bin/python}"
[ -x "$PY" ] || PY=python3
"$PY" spike/run_spike.py --data "$OPS_SPIKE_DATA"
