#!/bin/sh
# Off-car test of the ★ keys in the package scripts: preuninstall puts a key that points at
# Kilowatch back to None and notes it; the next install (an update) points it back; the
# wheel's key is set from KILOWATCH-WHEEL-STAR on the install drive.
# Usage: tests/test_star.sh   (KWT_SH=mksh to run the scripts with the unit's shell)
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
SH=${KWT_SH:-sh}
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
mkdir -p "$T/bin" "$T/data" "$T/state" "$T/props" "$T/usb"
printf '#!/bin/sh\nexit 0\n' > "$T/bin/am"
printf '#!/bin/sh\ncat "%s/props/$1" 2>/dev/null\n' "$T" > "$T/bin/getprop"
printf '#!/bin/sh\nprintf "%%s" "$2" > "%s/props/$1"\n' "$T" > "$T/bin/setprop"
# the mode service: call 37 with a string sets the head unit's key
printf '#!/bin/sh\n[ "$1" = call ] && [ "$2" = com.hkmc.micom.mode ] && [ "$3" = 37 ] && printf "%%s" "$5" > "%s/props/persist.sys.key.custom"\n' "$T" > "$T/bin/service"
chmod +x "$T/bin/"*
export KWT_PATH="$T/bin" KWT_DATA="$T/data" KWT_STATE="$T/state" KWT_TEST=1 KWT_DRIVES="$T/usb"
fail() { echo "FAIL $*"; exit 1; }
STAR=com.nemesis.kilowatch.action.PRECONDITION
prop() { cat "$T/props/$1" 2>/dev/null; }

printf %s "$STAR" > "$T/props/persist.sys.key.custom"
printf %s "$STAR" > "$T/props/persist.sys.key.swrccustom"
$SH "$ROOT/package/scripts/preun.sh"
[ "$(prop persist.sys.key.custom)" = com.mobis.intent.action.CUSTOM_SHORTCUT ] || fail "head unit key back to None"
[ "$(prop persist.sys.key.swrccustom)" = com.mobis.intent.action.SWRC_CUSTOM_SHORTCUT ] || fail "wheel key back to None"
echo "ok   preuninstall: keys pointing at Kilowatch go back to None"

$SH "$ROOT/package/scripts/post.sh" >/dev/null
[ "$(prop persist.sys.key.custom)" = "$STAR" ] && [ "$(prop persist.sys.key.swrccustom)" = "$STAR" ] || fail "update puts them back"
[ ! -f "$T/state/star.head" ] && [ ! -f "$T/state/star.wheel" ] || fail "notes removed"
echo "ok   an update points them at Kilowatch again"

# other keys are left alone
printf %s com.example.other > "$T/props/persist.sys.key.custom"
printf %s com.mobis.intent.action.SWRC_CUSTOM_SHORTCUT > "$T/props/persist.sys.key.swrccustom"
$SH "$ROOT/package/scripts/preun.sh"; $SH "$ROOT/package/scripts/post.sh" >/dev/null
[ "$(prop persist.sys.key.custom)" = com.example.other ] || fail "someone else's key left alone"
[ "$(prop persist.sys.key.swrccustom)" = com.mobis.intent.action.SWRC_CUSTOM_SHORTCUT ] || fail "wheel left alone without the marker"
echo "ok   keys set to something else are left alone"

# KILOWATCH-WHEEL-STAR on the install drive, only Kilowatch's drive counts
: > "$T/usb/KILOWATCH-WHEEL-STAR"; echo "id=other" > "$T/usb/NEMESIS.data"
$SH "$ROOT/package/scripts/post.sh" >/dev/null
[ "$(prop persist.sys.key.swrccustom)" = com.mobis.intent.action.SWRC_CUSTOM_SHORTCUT ] || fail "another package's drive doesn't count"
printf '[nemesis]\nid=kilowatch\n' > "$T/usb/NEMESIS.data"
$SH "$ROOT/package/scripts/post.sh" >/dev/null
[ "$(prop persist.sys.key.swrccustom)" = "$STAR" ] || fail "marker sets the wheel key"
echo "ok   KILOWATCH-WHEEL-STAR on the install drive sets the wheel's key"
echo "all passed"
