#!/bin/sh
# Off-car test of the rescue stick. Usage: tests/test_rescue.sh (KWT_SH=mksh for the unit's shell)
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd); SH=${KWT_SH:-sh}
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
mkdir -p "$T/bin"; for b in am chown; do printf '#!/bin/sh\necho "%s $*" >> "%s/calls"\n' $b "$T" > "$T/bin/$b"; done; chmod +x "$T/bin/"*
export KWT_PATH="$T/bin" KWT_DATA="$T/data" KWT_STATE="$T/state" KWT_OUT="$T/usb"
fail() { echo "FAIL $*"; cat "$T/usb/KILOWATCH-RESCUE/share/result.txt" 2>/dev/null; exit 1; }
new() { rm -rf "$T/data" "$T/state" "$T/usb"; mkdir -p "$T/data/files" "$T/data/shared_prefs" "$T/state" "$T/usb"; echo "<map/>" > "$T/data/shared_prefs/settings.xml"; echo now > "$T/data/files/power.log"; echo log > "$T/state/install.log"; }
kept() { mkdir -p "$T/state/keep/files" "$T/state/keep/shared_prefs"; echo hist > "$T/state/keep/files/sessions.csv"; echo wake > "$T/state/keep/files/wake.log"; echo "<map>mine</map>" > "$T/state/keep/shared_prefs/settings.xml"; }
run() { $SH "$ROOT/tools/rescue-stick/NEMESIS.sh" >/dev/null; }
O=$T/usb/KILOWATCH-RESCUE
new; kept; run || fail "a kept copy goes back"
grep -q hist "$T/data/files/sessions.csv" && grep -q mine "$T/data/shared_prefs/settings.xml" || fail "history and settings back"
grep -q hist "$O/private-do-not-share/kept/files/sessions.csv" && grep -q now "$O/private-do-not-share/now/files/power.log" || fail "both backed up first"
[ -f "$T/state/keep/files/sessions.csv" ] && grep -q wake "$O/share/wake.log" && [ ! -f "$O/share/settings.xml" ] || fail "copy stays; the share folder has logs, no settings"
# the app's own log changes while it's copied
printf '#!/bin/sh\ncase "$*" in */now/files/power.log*) exit 1;; esac\nshift\n[ "$(cat "$1")" = "$(cat "$2")" ]\n' > "$T/bin/cmp"; chmod +x "$T/bin/cmp"
new; kept; run || fail "a log that changes doesn't stop it"
grep -q hist "$T/data/files/sessions.csv" || fail "put back though a log changed"
rm "$T/bin/cmp"
new; if run; then fail "no copy is said"; fi
grep -q "No kept copy" "$O/share/result.txt" && grep -q "<map/>" "$T/data/shared_prefs/settings.xml" || fail "no copy: nothing changed"
new; kept; echo newer > "$T/data/files/sessions.csv"; run || fail "a history now"
grep -q newer "$T/data/files/sessions.csv" && grep -q hist "$O/private-do-not-share/kept/files/sessions.csv" || fail "never over a history the app has"
new; kept; rm "$T/state/keep/files/sessions.csv"; run || fail "settings alone"
grep -q mine "$T/data/shared_prefs/settings.xml" || fail "settings alone go back"
echo "all passed"
