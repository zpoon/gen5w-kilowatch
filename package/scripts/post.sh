#!/system/bin/sh
# NEMESIS postinstall: puts back the data the preuninstall kept (an update removes the app,
# and its data with it, before installing the new one), then starts Kilowatch's reader so
# the update takes effect without a reboot.
export PATH=${KWT_PATH:-/data/nemesis/bin:/sbin:/vendor/bin:/system/sbin:/system/bin:/system/xbin}:$PATH
PKG=com.nemesis.kilowatch
DATA=${KWT_DATA:-/data/data/$PKG}
STATE=${KWT_STATE:-/data/nemesis/state/kilowatch}
KEEP=$STATE/keep
LOG=$STATE/install.log
log() { echo "$(date 2>/dev/null) postinstall: $*" >> "$LOG" 2>/dev/null; }

# The ★ keys (StarKey). Head unit: persist.sys.key.custom, changed through the car's mode service
# (`service call com.hkmc.micom.mode 37`: IModeManager.setCustomKey, which also updates what the
# running service sends). Steering wheel: persist.sys.key.swrccustom, a property only root can set.
STAR=com.nemesis.kilowatch.action.PRECONDITION
HEAD_NONE=com.mobis.intent.action.CUSTOM_SHORTCUT
WHEEL_NONE=com.mobis.intent.action.SWRC_CUSTOM_SHORTCUT
set_head() { service call com.hkmc.micom.mode 37 s16 "$1" >/dev/null 2>&1 || setprop persist.sys.key.custom "$1"; }
# an empty file of this name next to NEMESIS.data on the install drive
drive_has() {
    for d in ${KWT_DRIVES:-/storage/usb0 /storage/usb1 /storage/usb2 /mnt/media_rw/usb0 /mnt/media_rw/usb1 /mnt/media_rw/usb2}; do
        [ -f "$d/$1" ] && grep -q '^id=kilowatch' "$d/NEMESIS.data" 2>/dev/null && return 0
    done
    return 1
}

# The ★ keys: as they were before an update (preun.sh's notes), and the wheel's with
# KILOWATCH-WHEEL-STAR on the install drive (the app itself can't set the wheel's).
star_setup() {
    if [ -f "$STATE/star.head" ]; then
        set_head "$STAR"; rm -f "$STATE/star.head"; log "head unit ★ key: Precondition again"
    fi
    if [ -f "$STATE/star.wheel" ] || drive_has KILOWATCH-WHEEL-STAR; then
        setprop persist.sys.key.swrccustom "$STAR"; rm -f "$STATE/star.wheel"; log "wheel ★ key: Precondition"
    fi
}
mkdir -p "$STATE" 2>/dev/null
star_setup

restore() {
    [ -d "$KEEP" ] || return 0
    [ -d "$DATA" ] || { log "no app data folder at $DATA yet: kept data left in $KEEP"; return 0; }
    # only into a fresh install: never over data the app already has
    if [ -f "$DATA/files/sessions.csv" ] || [ -f "$DATA/shared_prefs/settings.xml" ]; then
        log "the app already has data: kept copy left in $KEEP"; return 0
    fi
    # the app's own user, from its data folder. The unit's toolbox ls: "drwxr-x--x u0_a45
    # u0_a45 2026-12-15 09:00 name"; a GNU/busybox ls has a link count before the owner.
    set -- $(ls -ld "$DATA" 2>/dev/null)
    case "$2" in
        ''|*[!0-9]*) owner=$2; group=$3;;
        *) owner=$3; group=$4;;
    esac
    [ -n "$owner" ] || { log "couldn't read the app's owner: kept data left in $KEEP"; return 0; }
    am force-stop "$PKG" >/dev/null 2>&1
    n=0
    for d in files shared_prefs; do
        [ -d "$KEEP/$d" ] || continue
        mkdir -p "$DATA/$d"; chown "$owner:$group" "$DATA/$d"; chmod 771 "$DATA/$d"
        for f in "$KEEP/$d"/*; do
            [ -f "$f" ] || continue
            t="$DATA/$d/${f##*/}"
            cat "$f" > "$t" && chown "$owner:$group" "$t" && chmod 660 "$t" && n=$((n + 1))
        done
    done
    rm -rf "$KEEP"
    log "put back $n files"
}
restore

if [ -z "$KWT_TEST" ]; then
    ( sleep 10; am startservice -n $PKG/.Monitor >/dev/null 2>&1 ) &
fi
echo "kilowatch installed: open Kilowatch from NEMESIS Manager's home grid"
exit 0
