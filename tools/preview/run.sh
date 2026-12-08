#!/bin/sh
# Draws every screen off-car into PNGs (Java2D stand-ins for the android.* classes the app
# uses; the fonts are Roboto if installed). Usage: tools/preview/run.sh [out dir]
set -e
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
OUT=${1:-$ROOT/build/preview}
B=$ROOT/build/preview-classes; rm -rf "$B"; mkdir -p "$B"
APP=$ROOT/app/src/com/nemesis/kilowatch
javac -encoding UTF-8 -nowarn -d "$B" $(find "$ROOT/tools/preview/stubs" "$ROOT/tools/preview/src" "$APP/core" -name '*.java') \
  "$APP/DashView.java" "$APP/Format.java" "$APP/Plans.java" "$APP/CarWriter.java" "$APP/Remote.java" "$APP/Pages.java" \
  "$APP/HomeAssistant.java" "$APP/Export.java" "$APP/HevSource.java" "$APP/Monitor.java" "$APP/Cloud.java" "$APP/BatteryInfo.java" 2>&1 | grep -v "^Picked up\|^Note:" || true
java -Dkw.assets="$ROOT/app/assets" -Dfile.encoding=UTF-8 -Djava.awt.headless=true -cp "$B" com.nemesis.kilowatch.Preview "$OUT" 2>&1 | grep -v "^Picked up"
