#!/bin/sh
# Timed climate with Nightshift: the job it leaves, being called, and saying it's done
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
APP=$ROOT/app/src/com/nemesis/kilowatch
B=$(mktemp -d); W=$(mktemp -d)
trap 'rm -rf "$B" "$W"' EXIT
# every app class the Smart charging path reaches, with the stand-in HevSource in place of the real one
javac -encoding UTF-8 -nowarn -d "$B" $(find "$ROOT/tools/preview/stubs" "$APP/core" "$ROOT/tests/smart/src" -name '*.java') \
  "$APP/DashView.java" "$APP/Format.java" "$APP/Plans.java" "$APP/CarWriter.java" "$APP/Remote.java" "$APP/Pages.java" \
  "$APP/HomeAssistant.java" "$APP/Export.java" "$APP/Monitor.java" "$APP/Cloud.java" "$APP/BatteryInfo.java" "$APP/PrecondControl.java" \
  "$APP/FullChargeControl.java" "$APP/Awake.java" "$APP/StarKey.java" "$APP/ChargePort.java" "$APP/WhatsNew.java" "$APP/ChargeInfo.java" \
  "$APP/SmartCharge.java" "$APP/ClimateTimer.java" 2>&1 | grep -v "^Picked up\|^Note:" || true
cd "$W"
rc=0
java -Dfile.encoding=UTF-8 -cp "$B" com.nemesis.kilowatch.ClimateSim $1 > out.txt 2>&1 || rc=$?
grep -v "^Picked up" out.txt
exit $rc
