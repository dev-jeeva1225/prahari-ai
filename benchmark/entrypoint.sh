#!/bin/sh
# benchmark        run the public Drawerrr text cases
# harness ARGS     run the Drawerrr harness itself, e.g. with private cases
# anything else    mask standard input
set -eu
case "${1:-}" in
  benchmark) shift; exec python /app/benchmark/run.py --cases-root /opt/eval/cases/public/data_leakage/text --out /tmp/results "$@" ;;
  harness) shift; exec python -m drawerrr_eval "$@" ;;
  *) exec /app/benchmark/mask "$@" ;;
esac
