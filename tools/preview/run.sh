#!/bin/sh
# Draws every screen off-car into PNGs (Java2D stand-ins for the android.* classes the app
# uses; the fonts are Roboto if installed). Usage: tools/preview/run.sh [out dir]
# KW_HW=1 draws as the car's hardware renderer does (the README's images). KW_ANIM=1 also draws the warming animation's frames (out/anim) and, with ffmpeg, conditioning.gif
# KW_LOOK=nebula,day: every screen in these ccNC themes too (look-*); on GitHub always
# KW_SAVE=main: all are drawn and checked, only the main ones and any with an AUDIT line are saved; on GitHub always (KW_SAVE=all for every one)
set -e
KW_SAVE=${KW_SAVE-${CI:+main}}
KW_LOOK=${KW_LOOK-${CI:+nebula,day}}
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
OUT=${1:-$ROOT/build/preview}
B=$ROOT/build/preview-classes; rm -rf "$B"; mkdir -p "$B"
APP=$ROOT/app/src/com/nemesis/kilowatch
javac -encoding UTF-8 -nowarn -d "$B" $(find "$ROOT/tools/preview/stubs" "$ROOT/tools/preview/src" "$APP/core" -name '*.java') \
  "$APP/DashView.java" "$APP/Format.java" "$APP/Plans.java" "$APP/CarWriter.java" "$APP/Remote.java" "$APP/Pages.java" \
  "$APP/HomeAssistant.java" "$APP/Export.java" "$APP/HevSource.java" "$APP/ChargeCost.java" "$APP/Monitor.java" "$APP/Cloud.java" "$APP/BatteryInfo.java" "$APP/PrecondControl.java" "$APP/FullChargeControl.java" "$APP/Awake.java" "$APP/StarKey.java" "$APP/ChargePort.java" "$APP/ChargeGlow.java" "$APP/ChargeNow.java" "$APP/CarReply.java" "$APP/WhatsNew.java" "$APP/ChargeInfo.java" "$APP/SmartCharge.java" "$APP/Backups.java" "$APP/CcncLook.java" "$APP/CcncBar.java" "$APP/Share.java" "$APP/ShareProvider.java" "$APP/CcncOffer.java" "$APP/CcncIcon.java" "$ROOT/app/src/dev/ccnc/sdk/CcncExtension.java" 2>&1 | grep -v "^Picked up\|^Note:" || true
[ -f "$B/com/nemesis/kilowatch/Preview.class" ] || exit 1   # it didn't compile (the pipe hides that)
RC=0
java ${KW_SAVE:+-Dkw.save="$KW_SAVE"} ${KW_LOOK:+-Dkw.look="$KW_LOOK"} ${KW_ANIM:+-Dkw.anim=1} ${KW_HW:+-Dkw.hw=1} -Dkw.assets="$ROOT/app/assets" -Dfile.encoding=UTF-8 -Djava.awt.headless=true -cp "$B" com.nemesis.kilowatch.Preview "$OUT" > "$B/log" 2>&1 || RC=$?   # through a file: a pipe gives grep's result, and a failed check went by as a pass
grep -v "^Picked up" "$B/log" || true
if [ -n "$KW_ANIM" ] && command -v ffmpeg >/dev/null; then
  ffmpeg -loglevel error -y -framerate 12.5 -i "$OUT/anim/f%02d.png" \
    -vf "crop=1360:720:128:0,scale=1020:-1:flags=lanczos,split[a][b];[a]palettegen=max_colors=192[p];[b][p]paletteuse=dither=bayer" \
    "$OUT/conditioning.gif" && echo "wrote $OUT/conditioning.gif"
fi
if grep -q '^AUDIT' "$B/log"; then echo "FAIL: $(grep -c '^AUDIT' "$B/log") screen checks (the AUDIT lines above)"; [ -n "$KW_NOFONT" ] || RC=1; fi   # KW_NOFONT: without the car's font they say nothing
exit $RC
