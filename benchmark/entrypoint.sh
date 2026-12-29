#!/bin/sh
# benchmark        run the public Drawerrr text cases
# harness ARGS     run the Drawerrr harness itself, e.g. with private cases
# INPUT OUTPUT     mask one file into another, same as --input INPUT --output OUTPUT
# anything else    mask standard input, or as the options say
set -eu
if [ $# -eq 2 ]; then
  case "$1" in
    -* | benchmark | harness) ;;
    *) set -- --input "$1" --output "$2" ;;
  esac
fi
case "${1:-}" in
  benchmark) shift; exec python /app/benchmark/run.py --cases-root /opt/eval/cases/public/data_leakage/text --out /tmp/results "$@" ;;
  harness) shift; exec python -m drawerrr_eval "$@" ;;
  *) exec /app/benchmark/mask "$@" ;;
esac
