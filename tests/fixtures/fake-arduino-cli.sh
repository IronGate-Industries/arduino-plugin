#!/bin/sh
# Test double for arduino-cli, used only by UnitTests. State lives in <plugin>/bundle/state.
# A file named fail_<port with / as _> (for example fail_dev_ttyACM1) makes the next upload to that port fail once.
DIR="$(cd "$(dirname "$0")/.." && pwd)"
STATE="$DIR/state"
mkdir -p "$STATE"
if [ "$1" = "--config-file" ]; then shift 2; fi
echo "$*" >> "$STATE/calls.log"
case "$1" in
  version) echo "arduino-cli fake" ;;
  board) cat "$STATE/boards.json" ;;
  compile)
    build=""
    while [ $# -gt 0 ]; do
      if [ "$1" = "--build-path" ]; then build="$2"; fi
      shift
    done
    mkdir -p "$build"
    echo "Sketch uses 928 bytes (2%) of program storage space. Maximum is 32256 bytes."
    echo "Global variables use 9 bytes (0%) of dynamic memory, leaving 2039 bytes for local variables. Maximum is 2048 bytes."
    printf 'firmware' > "$build/sketch.ino.bin"
    ;;
  upload)
    addr=""
    while [ $# -gt 0 ]; do
      if [ "$1" = "-p" ]; then addr="$2"; fi
      shift
    done
    key=$(printf '%s' "$addr" | tr '/' '_')
    if [ -f "$STATE/fail$key" ]; then
      rm -f "$STATE/fail$key"
      echo "avrdude: ser_open(): can't open device $addr" >&2
      exit 1
    fi
    echo "uploaded to $addr"
    ;;
  monitor)
    echo "boot ok"
    echo "temp:21.5 hum:40"
    echo "PASS"
    sleep 30
    ;;
  *) echo "unknown command $1" >&2; exit 2 ;;
esac
