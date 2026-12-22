#!/system/bin/sh
# Kilowatch rescue stick: for a history and settings missing after an update.
#
# An update keeps a copy of the app's data and puts it back at the end. Until 0.1.1, an update
# installed while the head unit was starting could skip that last step and leave the copy behind.
# This copies everything to the stick first (the kept copy, the app's data as it is now, the
# install log), then puts the kept copy back, only if the app has no history now.
# NEMESIS asks before running it. It changes nothing but Kilowatch's own data.
export PATH=${KWT_PATH:-/data/nemesis/bin:/sbin:/vendor/bin:/system/sbin:/system/bin:/system/xbin}:$PATH
PKG=com.nemesis.kilowatch
DATA=${KWT_DATA:-/data/data/$PKG}
STATE=${KWT_STATE:-/data/nemesis/state/kilowatch}
OUT=${KWT_OUT:-.}/KILOWATCH-RESCUE
SHARE=$OUT/share
MINE=$OUT/private-do-not-share
umask 022
mkdir -p "$SHARE" "$MINE" || { echo "FAIL: can't write to the stick"; exit 1; }
RES=$SHARE/result.txt
say() { echo "$*"; echo "$*" >> "$RES"; }
toast() { am broadcast -a com.hkmc.intent.action.TOAST -e com.hkmc.intent.extra.TOAST_MESSAGE "$1" --ez com.hkmc.intent.extra.TOAST_POPUPSHOWING true >/dev/null 2>&1; }
same() { if type cmp >/dev/null 2>&1; then cmp -s "$1" "$2"; else [ "$(cat "$1" 2>/dev/null)" = "$(cat "$2" 2>/dev/null)" ]; fi; }

# copies one folder's files and shared_prefs, checking each
copy() {   # from, to
    c_bad=0; c_n=0
    for d in files shared_prefs; do
        [ -d "$1/$d" ] || continue
        mkdir -p "$2/$d" || return 1
        for f in "$1/$d"/*; do
            [ -f "$f" ] || continue
            if cat "$f" > "$2/$d/${f##*/}" && same "$f" "$2/$d/${f##*/}"; then c_n=$((c_n + 1)); else c_bad=1; fi
        done
    done
    return $c_bad
}
finish() { sync; am startservice -n "$PKG/.Monitor" >/dev/null 2>&1; toast "Kilowatch rescue: $1"; exit "$2"; }

say "== Kilowatch rescue ($(date 2>/dev/null))"
cat "$STATE/install.log" > "$SHARE/install.log" 2>/dev/null
ls -l "$STATE" "$STATE"/keep* "$STATE"/keep*/files "$DATA/files" "$DATA/shared_prefs" > "$SHARE/list.txt" 2>&1
[ -d "$DATA" ] || { say "Kilowatch isn't installed: install it first, then run this again."; finish "Kilowatch isn't installed" 1; }

# the copy to put back: the one with a history, else one with settings
from=
for k in "$STATE/keep" "$STATE/keep.last" "$STATE/keep.new"; do
    [ -z "$from" ] && [ -s "$k/files/sessions.csv" ] && from=$k
done
for k in "$STATE/keep" "$STATE/keep.last" "$STATE/keep.new"; do
    [ -z "$from" ] && [ -s "$k/shared_prefs/settings.xml" ] && from=$k
done
# The app logs every few seconds, so it's stopped first, and a log that still changed while it was
# copied is no reason to stop (it was, on the first car: 2026-12-22). The kept copy never changes.
am force-stop "$PKG" >/dev/null 2>&1
if copy "$DATA" "$MINE/now"; then say "backed up the app's data as it is now: $c_n files"
else say "backed up the app's data as it is now: $c_n files the same, others changed meanwhile"; fi
[ -n "$from" ] || { say "No kept copy found on the head unit. Nothing changed."; finish "no kept copy found, nothing changed" 1; }
copy "$from" "$MINE/kept" || { say "FAIL: couldn't back up the kept copy to the stick (full?). Nothing changed."; finish "failed, nothing changed" 1; }
say "backed up the kept copy ($from): $c_n files"
for l in commands.log power.log wake.log; do [ -f "$from/files/$l" ] && cat "$from/files/$l" > "$SHARE/$l"; done
sync
if [ -s "$DATA/files/sessions.csv" ]; then
    say "Kilowatch has a history now, so nothing was put back. Both are on the stick."
    finish "the app has a history, nothing changed" 0
fi

# the app's user, from its data folder (toolbox ls has no link count before the owner)
set -- $(ls -ld "$DATA" 2>/dev/null)
case "$2" in ''|*[!0-9]*) owner=$2; group=$3;; *) owner=$3; group=$4;; esac
[ -n "$owner" ] || { say "FAIL: couldn't read the app's owner. Nothing changed."; finish "failed, nothing changed" 1; }
for try in 1 2 3; do
    am force-stop "$PKG" >/dev/null 2>&1
    copy "$from" "$DATA"
    for d in files shared_prefs; do
        [ -d "$from/$d" ] || continue
        chown "$owner:$group" "$DATA/$d"; chmod 771 "$DATA/$d"
        for f in "$from/$d"/*; do
            [ -f "$f" ] && chown "$owner:$group" "$DATA/$d/${f##*/}" && chmod 660 "$DATA/$d/${f##*/}"
        done
    done
    am force-stop "$PKG" >/dev/null 2>&1
    ok=1
    for f in "$from/files/sessions.csv" "$from"/shared_prefs/*; do
        [ -f "$f" ] || continue
        same "$f" "$DATA/${f#$from/}" || ok=0
    done
    if [ "$ok" = 1 ]; then
        say "PUT BACK from $from (try $try). The kept copy stays on the head unit too."
        finish "history and settings are back" 0
    fi
done
say "FAIL: Kilowatch kept writing over it. The kept copy is on the stick and still on the head unit."
finish "couldn't put it back, the copy is on the stick" 1
