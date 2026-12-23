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

# The ★ keys (StarKey). Head unit: persist.sys.key.custom, changed through the car's mode service
# (`service call com.hkmc.micom.mode 37`: IModeManager.setCustomKey, which also updates what the
# running service sends). Steering wheel: persist.sys.key.swrccustom, a property only root can set.
STAR=com.nemesis.kilowatch.action.PRECONDITION
PORT=com.nemesis.kilowatch.action.CHARGE_PORT
OPEN=com.nemesis.kilowatch.action.OPEN
HEAD_NONE=com.mobis.intent.action.CUSTOM_SHORTCUT
WHEEL_NONE=com.mobis.intent.action.SWRC_CUSTOM_SHORTCUT
set_head() { service call com.hkmc.micom.mode 37 s16 "$1" >/dev/null 2>&1 || setprop persist.sys.key.custom "$1"; }
# A key pointing at Kilowatch would do nothing once the app is gone: back to "None", and a note
# (holding the action) so an update's postinstall points it at Kilowatch again (an update runs this too).
ours() { [ "$1" = "$STAR" ] || [ "$1" = "$PORT" ] || [ "$1" = "$OPEN" ]; }
star_release() {
    k=$(getprop persist.sys.key.custom 2>/dev/null)
    if ours "$k"; then
        echo "$k" > "$STATE/star.head"; set_head "$HEAD_NONE"; log "head unit ★ key: back to None (noted for an update)"
    fi
    k=$(getprop persist.sys.key.swrccustom 2>/dev/null)
    if ours "$k"; then
        echo "$k" > "$STATE/star.wheel"; setprop persist.sys.key.swrccustom "$WHEEL_NONE"; log "wheel ★ key: back to None (noted for an update)"
    fi
}
star_release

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
if [ "$bad" = 0 ] && [ "$n" -gt 0 ] && [ -s "$KEEP/files/sessions.csv" ] && [ ! -s "$KEEP.new/files/sessions.csv" ]; then
    # a copy with a history that never went back, and an app without one: keep that history too
    cat "$KEEP/files/sessions.csv" > "$KEEP.new/files/sessions.csv" && log "kept the history of an earlier copy"
fi
if [ "$bad" = 0 ] && [ "$n" -gt 0 ]; then
    rm -rf "$KEEP" && mv "$KEEP.new" "$KEEP" && log "kept $n files in $KEEP"
else
    rm -rf "$KEEP.new"
    log "couldn't keep the app data (copied $n, failed $bad); an older copy, if any, stays"
fi
exit 0   # never stops the uninstall or update
