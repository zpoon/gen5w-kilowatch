#!/system/bin/sh
# NEMESIS preuninstall: runs as root before NEMESIS removes the app, also on every update.
#
# NEMESIS updates a package by uninstalling the old one first (`pm uninstall`, which deletes
# the app's data), then installing the new one. Kilowatch's history, places, presets and
# settings live in that data. So they're copied here first, and the next install's
# postinstall (post.sh) puts them back. A real uninstall leaves the copy too: installing
# Kilowatch again later brings the history back. To start fresh, delete the folder below.
export PATH=${KWT_PATH:-/data/nemesis/bin:/sbin:/vendor/bin:/system/sbin:/system/bin:/system/xbin}:$PATH
umask 077
PKG=com.nemesis.kilowatch
DATA=${KWT_DATA:-/data/data/$PKG}
STATE=${KWT_STATE:-/data/nemesis/state/kilowatch}
KEEP=$STATE/keep
LOG=$STATE/install.log
mkdir -p "$STATE" 2>/dev/null
log() { echo "$(date 2>/dev/null) preuninstall: $*" >> "$LOG" 2>/dev/null; }

[ -d "$DATA" ] || { log "no app data at $DATA: nothing to keep"; exit 0; }
am force-stop "$PKG" >/dev/null 2>&1   # nothing half-written while it's copied
rm -rf "$KEEP.new"
n=0; bad=0
for d in files shared_prefs; do
    [ -d "$DATA/$d" ] || continue
    mkdir -p "$KEEP.new/$d" || { bad=1; break; }
    for f in "$DATA/$d"/*; do
        [ -f "$f" ] || continue
        if cat "$f" > "$KEEP.new/$d/${f##*/}"; then n=$((n + 1)); else bad=1; fi
    done
done
if [ "$bad" = 0 ] && [ "$n" -gt 0 ]; then
    rm -rf "$KEEP" && mv "$KEEP.new" "$KEEP" && log "kept $n files in $KEEP"
else
    rm -rf "$KEEP.new"
    log "couldn't keep the app data (copied $n, failed $bad); an older copy, if any, stays"
fi
exit 0   # never stops the uninstall or update
