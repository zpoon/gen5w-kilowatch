#!/bin/sh
# Off-car test of the ★ keys in the package scripts: preuninstall puts a key that points at
# Kilowatch back to None and notes it; the next install (an update) points it back; the
# star-wheel service sets the wheel's key when the app asks.
# Usage: tests/test_star.sh   (KWT_SH=mksh to run the scripts with the unit's shell)
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
SH=${KWT_SH:-sh}
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
mkdir -p "$T/bin" "$T/data" "$T/state" "$T/props"
printf '#!/bin/sh\nexit 0\n' > "$T/bin/am"
printf '#!/bin/sh\ncat "%s/props/$1" 2>/dev/null\n' "$T" > "$T/bin/getprop"
printf '#!/bin/sh\nprintf "%%s" "$2" > "%s/props/$1"\n' "$T" > "$T/bin/setprop"
# the mode service: call 37 with a string sets the head unit's key
printf '#!/bin/sh\n[ "$1" = call ] && [ "$2" = com.hkmc.micom.mode ] && [ "$3" = 37 ] && printf "%%s" "$5" > "%s/props/persist.sys.key.custom"\n' "$T" > "$T/bin/service"
chmod +x "$T/bin/"*
export KWT_PATH="$T/bin" KWT_DATA="$T/data" KWT_STATE="$T/state" KWT_TEST=1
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

# the star-wheel service: the app's request file, each request applied once
SVC="$ROOT/package/svc/star-wheel.sh"
export KWT_STAR_PASSES=1
mkdir -p "$T/data/files"; rm -f "$T/state/star-wheel.seen" "$T/state/star-wheel.prev"
printf %s com.example.wheel > "$T/props/persist.sys.key.swrccustom"
$SH "$SVC" >/dev/null
[ "$(prop persist.sys.key.swrccustom)" = com.example.wheel ] || fail "no request: nothing changes"
echo "on 1" > "$T/data/files/star-wheel"; $SH "$SVC" >/dev/null
[ "$(prop persist.sys.key.swrccustom)" = "$STAR" ] || fail "on: the wheel key points at Kilowatch"
printf %s com.example.later > "$T/props/persist.sys.key.swrccustom"; $SH "$SVC" >/dev/null
[ "$(prop persist.sys.key.swrccustom)" = com.example.later ] || fail "a request is applied once (car settings changed later)"
echo "on 2" > "$T/data/files/star-wheel"; $SH "$SVC" >/dev/null
echo "off 3" > "$T/data/files/star-wheel"; $SH "$SVC" >/dev/null
[ "$(prop persist.sys.key.swrccustom)" = com.example.later ] || fail "off: back to what it did before"
echo "on 4" > "$T/data/files/star-wheel"; $SH "$SVC" >/dev/null
printf %s com.example.other > "$T/props/persist.sys.key.swrccustom"
echo "off 5" > "$T/data/files/star-wheel"; $SH "$SVC" >/dev/null
[ "$(prop persist.sys.key.swrccustom)" = com.example.other ] || fail "off leaves a key that no longer points at Kilowatch"
rm -f "$T/props/persist.sys.key.swrccustom" "$T/state/star-wheel.prev"
echo "on 6" > "$T/data/files/star-wheel"; $SH "$SVC" >/dev/null
echo "off 7" > "$T/data/files/star-wheel"; $SH "$SVC" >/dev/null
[ "$(prop persist.sys.key.swrccustom)" = com.mobis.intent.action.SWRC_CUSTOM_SHORTCUT ] || fail "off with nothing noted: None"
echo "ok   star-wheel service: sets the wheel's key on request, back on off, each request once"

# the charge port choice
PORT=com.nemesis.kilowatch.action.CHARGE_PORT
rm -f "$T/state/star-wheel.prev"
printf %s com.example.mine > "$T/props/persist.sys.key.swrccustom"
echo "port 8" > "$T/data/files/star-wheel"; $SH "$SVC" >/dev/null
[ "$(prop persist.sys.key.swrccustom)" = "$PORT" ] || fail "port: the wheel key opens the charge port"
echo "on 9" > "$T/data/files/star-wheel"; $SH "$SVC" >/dev/null
[ "$(prop persist.sys.key.swrccustom)" = "$STAR" ] || fail "port -> precondition"
echo "off 10" > "$T/data/files/star-wheel"; $SH "$SVC" >/dev/null
[ "$(prop persist.sys.key.swrccustom)" = com.example.mine ] || fail "off after port and precondition: back to the car's own choice"
echo "ok   star-wheel service: charge port choice, switching between Kilowatch's actions keeps the car's own"

printf %s "$PORT" > "$T/props/persist.sys.key.custom"
printf %s "$STAR" > "$T/props/persist.sys.key.swrccustom"
$SH "$ROOT/package/scripts/preun.sh"
[ "$(prop persist.sys.key.custom)" = com.mobis.intent.action.CUSTOM_SHORTCUT ] || fail "port key back to None"
$SH "$ROOT/package/scripts/post.sh" >/dev/null
[ "$(prop persist.sys.key.custom)" = "$PORT" ] && [ "$(prop persist.sys.key.swrccustom)" = "$STAR" ] || fail "an update keeps each key's action"
: > "$T/state/star.head"; printf %s x > "$T/props/persist.sys.key.custom"
$SH "$ROOT/package/scripts/post.sh" >/dev/null
[ "$(prop persist.sys.key.custom)" = "$STAR" ] || fail "an empty note from an older version means Precondition"
echo "ok   updates keep each key's action (older empty notes: Precondition)"
OPEN=com.nemesis.kilowatch.action.OPEN
printf %s com.example.mine > "$T/props/persist.sys.key.swrccustom"
echo "open 11" > "$T/data/files/star-wheel"; $SH "$SVC" >/dev/null
[ "$(prop persist.sys.key.swrccustom)" = "$OPEN" ] || fail "open: the wheel key opens Kilowatch"
$SH "$ROOT/package/scripts/preun.sh"
[ "$(prop persist.sys.key.swrccustom)" = com.mobis.intent.action.SWRC_CUSTOM_SHORTCUT ] || fail "open key back to None"
$SH "$ROOT/package/scripts/post.sh" >/dev/null
[ "$(prop persist.sys.key.swrccustom)" = "$OPEN" ] || fail "an update keeps the open key"
echo "off 12" > "$T/data/files/star-wheel"; $SH "$SVC" >/dev/null
[ "$(prop persist.sys.key.swrccustom)" = com.example.mine ] || fail "off after open: the car's own choice"
echo "ok   star keys can open Kilowatch"
# the drive log deleted in the app: gone from the kept copies too, the rest stays
mkdir -p "$T/data/files" "$T/state/keep/files" "$T/state/keep.last/files"
for k in keep keep.last; do echo d > "$T/state/$k/files/drives.csv"; echo d > "$T/state/$k/files/drive.csv"; echo s > "$T/state/$k/files/sessions.csv"; done
echo 1 > "$T/data/files/forget-drives"
KWT_STAR_POLL=0 KWT_STAR_PASSES=1 $SH "$ROOT/package/svc/star-wheel.sh" >/dev/null
[ ! -e "$T/data/files/forget-drives" ] && [ ! -e "$T/state/keep/files/drives.csv" ] && [ ! -e "$T/state/keep.last/files/drives.csv" ] && [ ! -e "$T/state/keep.last/files/drive.csv" ] || fail "drive log deleted from the kept copies"
[ -s "$T/state/keep/files/sessions.csv" ] && [ -s "$T/state/keep.last/files/sessions.csv" ] || fail "only the drive log"
echo "ok   deleting the drive log reaches the copies kept for updates, and only the drive log"
echo "all passed"
