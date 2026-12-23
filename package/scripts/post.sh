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
PORT=com.nemesis.kilowatch.action.CHARGE_PORT
OPEN=com.nemesis.kilowatch.action.OPEN
HEAD_NONE=com.mobis.intent.action.CUSTOM_SHORTCUT
WHEEL_NONE=com.mobis.intent.action.SWRC_CUSTOM_SHORTCUT
set_head() { service call com.hkmc.micom.mode 37 s16 "$1" >/dev/null 2>&1 || setprop persist.sys.key.custom "$1"; }
# The ★ keys as they were before an update (preun.sh's notes: the action, or empty from a
# version before the charge port choice, which meant Precondition). The app's choices set them
# afterwards (the wheel's through the star-wheel service, svc/star-wheel.sh).
noted() { a=$(cat "$1" 2>/dev/null); [ "$a" = "$PORT" ] || [ "$a" = "$OPEN" ] || a=$STAR; echo "$a"; }
star_setup() {
    if [ -f "$STATE/star.head" ]; then
        a=$(noted "$STATE/star.head"); set_head "$a"; rm -f "$STATE/star.head"; log "head unit ★ key: $a again"
    fi
    if [ -f "$STATE/star.wheel" ]; then
        a=$(noted "$STATE/star.wheel"); setprop persist.sys.key.swrccustom "$a"; rm -f "$STATE/star.wheel"; log "wheel ★ key: $a again"
    fi
}
mkdir -p "$STATE" 2>/dev/null
star_setup

# Whether two files hold the same, by the shell itself: the unit's own cmp has no -s, so a check
# with it failed on every file (seen on a car, 2026-12-22). All of them are text.
same() { [ "$(cat "$1" 2>/dev/null; echo .)" = "$(cat "$2" 2>/dev/null; echo .)" ]; }

# one pass: stop the app, copy everything back, stop it again (it may have started meanwhile and
# would write its own empty settings over ours), then compare. 0 only when all of it is there.
put_back() {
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
    am force-stop "$PKG" >/dev/null 2>&1
    for f in "$KEEP/files/sessions.csv" "$KEEP"/shared_prefs/*; do
        [ -f "$f" ] || continue
        t=${f#$KEEP/}
        same "$f" "$DATA/$t" || return 1
    done
    return 0
}

restore() {
    [ -d "$KEEP" ] || return 0
    [ -d "$DATA" ] || { log "no app data folder at $DATA yet: kept data left in $KEEP"; return 0; }
    # Never over a history the app already has. Its settings don't count: an update installed while
    # Android starts lets the new app run first, and it writes them within a second. Taking that for
    # data of its own lost an owner's history and settings (2026-12-22).
    if [ -s "$DATA/files/sessions.csv" ]; then
        log "the app already has a history: kept copy left in $KEEP"; return 0
    fi
    # the app's own user, from its data folder. The unit's toolbox ls: "drwxr-x--x u0_a45
    # u0_a45 2026-12-15 09:00 name"; a GNU/busybox ls has a link count before the owner.
    set -- $(ls -ld "$DATA" 2>/dev/null)
    case "$2" in
        ''|*[!0-9]*) owner=$2; group=$3;;
        *) owner=$3; group=$4;;
    esac
    [ -n "$owner" ] || { log "couldn't read the app's owner: kept data left in $KEEP"; return 0; }
    for try in 1 2 3; do
        if put_back; then
            sync
            rm -rf "$KEEP.last"; mv "$KEEP" "$KEEP.last"   # one copy stays, until the next update's
            log "put back $n files (try $try); a copy stays in $KEEP.last"
            return 0
        fi
    done
    log "couldn't put everything back in 3 tries: kept copy left in $KEEP"
}
restore

if [ -z "$KWT_TEST" ]; then
    ( sleep 10; am startservice -n $PKG/.Monitor >/dev/null 2>&1 ) &
fi
echo "kilowatch installed: open Kilowatch from NEMESIS Manager's home grid"
exit 0
