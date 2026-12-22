#!/bin/sh
# Off-car test of the package's update path: preuninstall (preun.sh) keeps the app's data,
# NEMESIS's `pm uninstall` deletes it, postinstall (post.sh) puts it back with the app's owner.
# Usage: tests/test_keep.sh   (KWT_SH=mksh to run the scripts with the unit's shell)
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
SH=${KWT_SH:-sh}
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
mkdir -p "$T/bin" "$T/data/files" "$T/data/shared_prefs" "$T/state"
printf '#!/bin/sh\nexit 0\n' > "$T/bin/am"; chmod +x "$T/bin/am"
printf '#!/bin/sh\necho "cmp: unknown option -- s"; exit 1\n' > "$T/bin/cmp"; chmod +x "$T/bin/cmp"   # as the unit's: nothing may rely on it
printf '#!/bin/sh\necho "$*" >> "%s/chown.log"\n' "$T" > "$T/bin/chown"; chmod +x "$T/bin/chown"
export KWT_PATH="$T/bin" KWT_DATA="$T/data" KWT_STATE="$T/state" KWT_TEST=1
fail() { echo "FAIL $*"; exit 1; }

echo "1,2,ac,50.0,60.0,7.74,1.32,,0,Daily" > "$T/data/files/sessions.csv"
echo "a" > "$T/data/files/samples-1.csv"
echo "<map/>" > "$T/data/shared_prefs/settings.xml"
echo "<map/>" > "$T/data/shared_prefs/plans.xml"

$SH "$ROOT/package/scripts/preun.sh"
[ -f "$T/state/keep/files/sessions.csv" ] && [ -f "$T/state/keep/shared_prefs/plans.xml" ] || fail "preuninstall kept the data"
echo "ok   preuninstall keeps files and settings"

rm -rf "$T/data"; mkdir -p "$T/data"   # pm uninstall, then the new app's empty data folder
$SH "$ROOT/package/scripts/post.sh" >/dev/null
cmp -s "$T/data/files/sessions.csv" - <<X || fail "history put back"
1,2,ac,50.0,60.0,7.74,1.32,,0,Daily
X
[ -f "$T/data/files/samples-1.csv" ] && [ -f "$T/data/shared_prefs/settings.xml" ] && [ -f "$T/data/shared_prefs/plans.xml" ] || fail "every file put back"
[ ! -d "$T/state/keep" ] && [ -f "$T/state/keep.last/files/sessions.csv" ] || fail "kept copy set aside after the restore"
grep -q "sessions.csv" "$T/chown.log" || fail "owner set on the restored files"
echo "ok   postinstall puts history, places and settings back, owned by the app"

# never over data the app already has
$SH "$ROOT/package/scripts/preun.sh"
echo "new" > "$T/data/files/sessions.csv"
$SH "$ROOT/package/scripts/post.sh" >/dev/null
[ "$(cat "$T/data/files/sessions.csv")" = new ] || fail "existing data left alone"
[ -d "$T/state/keep" ] || fail "kept copy stays when it wasn't used"
echo "ok   postinstall never writes over data the app has"

# the unit's toolbox ls has no link count before the owner
rm -rf "$T/data"; mkdir -p "$T/data"; : > "$T/chown.log"
printf '#!/bin/sh\necho "drwxr-x--x u0_a45   u0_a45            2026-12-15 09:00 data"\n' > "$T/bin/ls"; chmod +x "$T/bin/ls"
$SH "$ROOT/package/scripts/post.sh" >/dev/null
grep -q "^u0_a45:u0_a45 " "$T/chown.log" || { cat "$T/chown.log"; fail "toolbox ls: owner u0_a45"; }
rm -f "$T/bin/ls"
echo "ok   the unit's ls (no link count): the owner read right"
$SH "$ROOT/package/scripts/preun.sh"

# installed while Android starts: the new app ran first and wrote its own settings
rm -rf "$T/data" "$T/state/keep"; mkdir -p "$T/data/files" "$T/data/shared_prefs"
echo "1,2,ac,50.0,60.0,7.74,1.32,,0,Daily" > "$T/data/files/sessions.csv"; echo "<map>mine</map>" > "$T/data/shared_prefs/settings.xml"
$SH "$ROOT/package/scripts/preun.sh"
rm -rf "$T/data"; mkdir -p "$T/data/files" "$T/data/shared_prefs"; echo "<map/>" > "$T/data/shared_prefs/settings.xml"; echo x > "$T/data/files/power.log"
$SH "$ROOT/package/scripts/post.sh" >/dev/null
[ -s "$T/data/files/sessions.csv" ] && grep -q mine "$T/data/shared_prefs/settings.xml" || fail "the new app's empty settings don't stop the restore"
echo "ok   put back though the new app had started first"
# it starts again in the middle once and writes over them: tried again
$SH "$ROOT/package/scripts/preun.sh"
rm -rf "$T/data"; mkdir -p "$T/data/shared_prefs"
printf '#!/bin/sh\nn=$(cat "%s/n" 2>/dev/null); n=$((n + 1)); echo $n > "%s/n"\n[ "$n" = 2 ] && echo "<map/>" > "%s/data/shared_prefs/settings.xml"\nexit 0\n' "$T" "$T" "$T" > "$T/bin/am"
$SH "$ROOT/package/scripts/post.sh" >/dev/null
grep -q mine "$T/data/shared_prefs/settings.xml" || fail "tried again when the app wrote over it"
printf '#!/bin/sh\nexit 0\n' > "$T/bin/am"
echo "ok   put back again when the app wrote over it meanwhile"
# a history left behind by an update before this fix goes along with the next one
mkdir -p "$T/state/keep/files"; echo "old history" > "$T/state/keep/files/sessions.csv"; rm -f "$T/data/files/sessions.csv"
$SH "$ROOT/package/scripts/preun.sh"
grep -q "old history" "$T/state/keep/files/sessions.csv" || fail "a history left behind is kept"
echo "ok   a history left behind isn't thrown away by the next update"

# no data to keep: an older copy stays
rm -rf "$T/data"
$SH "$ROOT/package/scripts/preun.sh"
[ -f "$T/state/keep/files/sessions.csv" ] || fail "older copy kept when there's no data"
echo "ok   nothing to keep: the older copy stays"
echo "all passed"
