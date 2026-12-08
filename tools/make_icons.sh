#!/bin/sh
# Kilowatch's icons, all from two drawings of our own (docs/assets):
#   kilowatch-icon.svg   the full-colour icon: the app's launcher icon (NEMESIS Manager's
#                        home grid), the NEMESIS package icon (package/favicon.png, 192 px:
#                        Store, My Packages, Package Manager on NEMESIS 1.17+) and docs/icon.png
#   kilowatch-glyph.svg  the shape alone: HMG-API's app-menu tiles in the stock style
#                        (kilowatch/icons, by HMG-API's own tools/mkicon.sh)
# Needs rsvg-convert, and for the tiles ImageMagick and an HMG-API checkout
# (HMGAPI_SRC, default ../hmg-api next to this repo).
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
A=$ROOT/docs/assets
command -v rsvg-convert >/dev/null || { echo "make_icons: needs rsvg-convert (librsvg)"; exit 1; }
for d in mdpi:48 hdpi:72 xhdpi:96; do
    mkdir -p "$ROOT/app/res/drawable-${d%%:*}"
    rsvg-convert -w "${d##*:}" -h "${d##*:}" "$A/kilowatch-icon.svg" -o "$ROOT/app/res/drawable-${d%%:*}/ic_launcher.png"
done
rsvg-convert -w 192 -h 192 "$A/kilowatch-icon.svg" -o "$ROOT/package/favicon.png"
rsvg-convert -w 512 -h 512 "$A/kilowatch-icon.svg" -o "$ROOT/docs/icon.png"
H=${HMGAPI_SRC:-$ROOT/../hmg-api}
if [ -f "$H/tools/mkicon.sh" ]; then
    sh "$H/tools/mkicon.sh" "$A/kilowatch-glyph.svg" "$ROOT/kilowatch/icons" 60
else
    echo "make_icons: no HMG-API checkout at $H (set HMGAPI_SRC): HMG-API tiles left as they are"
fi
echo "icons written"
