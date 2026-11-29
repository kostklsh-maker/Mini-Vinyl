#!/bin/sh
# Собрать и запустить симулятор экранов на компьютере (Linux, macOS, Windows+MSYS2/WSL).
# Нужны g++ и библиотека ArduinoJson: её скачивает PlatformIO (pio pkg install) в .pio/libdeps.
set -e
cd "$(dirname "$0")/.."
AJ="${ARDUINOJSON_DIR:-$(ls -d .pio/libdeps/*/ArduinoJson/src 2>/dev/null | head -1)}"
if [ -z "$AJ" ]; then
  echo "нет ArduinoJson: выполните 'pio pkg install' в папке firmware или задайте ARDUINOJSON_DIR" >&2
  exit 1
fi
mkdir -p sim/out
g++ -std=c++17 -O2 -Wall -Wno-unused-function -Isim -Isrc -I"$AJ" \
    sim/sim.cpp src/screens.cpp src/data.cpp -o sim/out/sim -lm
./sim/out/sim
if command -v python3 >/dev/null 2>&1; then python3 sim/render.py sim/out || true; fi
