#!/bin/sh
# Smart charging against a stand-in car (tests/smart): a week of nights at Home with "just
# in time", "just enough" and "warm the car" on; checks what goes to the car and that it all
# comes back on unplugging (or a part when its switch goes off), and what stays when the owner
# changed it overnight. Uses the preview's android stand-ins. Uses a 200 ms readback delay.
# Pass departure-loop, hold-loop or single-window to run just that regression.
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
APP=$ROOT/app/src/com/nemesis/kilowatch
B=$(mktemp -d); W=$(mktemp -d)
trap 'rm -rf "$B" "$W"' EXIT
# every app class the Smart charging path reaches, with the stand-in HevSource in place of the real one
javac -encoding UTF-8 -nowarn -d "$B" $(find "$ROOT/tools/preview/stubs" "$APP/core" "$ROOT/tests/smart/src" -name '*.java') \
  "$APP/DashView.java" "$APP/Format.java" "$APP/Plans.java" "$APP/CarWriter.java" "$APP/Remote.java" "$APP/Pages.java" \
  "$APP/HomeAssistant.java" "$APP/Export.java" "$APP/ChargeCost.java" "$APP/Monitor.java" "$APP/Cloud.java" "$APP/BatteryInfo.java" "$APP/PrecondControl.java" \
  "$APP/FullChargeControl.java" "$APP/Awake.java" "$APP/StarKey.java" "$APP/ChargePort.java" "$APP/CarReply.java" "$APP/WhatsNew.java" "$APP/ChargeInfo.java" \
  "$APP/SmartCharge.java" "$APP/Backups.java" "$APP/CcncLook.java" "$APP/CcncBar.java" "$APP/Share.java" "$APP/ShareProvider.java" "$APP/CcncOffer.java" "$APP/CcncIcon.java" "$ROOT/app/src/dev/ccnc/sdk/CcncExtension.java" 2>&1 | grep -v "^Picked up\|^Note:" || true
cd "$W"
rc=0
java -Djava.awt.headless=true -Dkw.root="$ROOT" -Djava.io.tmpdir="$W" -Dfile.encoding=UTF-8 -cp "$B" com.nemesis.kilowatch.SmartSim "$@" > out.txt 2>&1 || rc=$?
grep -v "^Picked up" out.txt
exit $rc
