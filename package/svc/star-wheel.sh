#!/system/bin/sh
# Kilowatch service kilowatch/star-wheel: sets the steering wheel's star key for the app.
#
# The wheel's key is the property persist.sys.key.swrccustom, which only root can set (the
# car's mode service has a setter for the head unit's key only, which the app calls itself).
# The app's choice in Settings > Keys and pop-ups (StarKey.setWheel) writes files/star-wheel in its
# own data: "on <time>", "port <time>", "open <time>" or "off <time>". Each new request is applied once, so a
# key changed later in the car's own button settings is left as it is.
#   on:   the key sends Kilowatch's Precondition action
#   port: the key sends Kilowatch's Open charge port action
#   open: the key opens Kilowatch's screen
#         (either way the key's previous action is noted first, unless it was already Kilowatch's)
#   off:  only if the key still sends one of Kilowatch's actions, back to the noted one (else "None")
# It also deletes the drive log from the copies of the app's data that preun.sh and post.sh keep, when the
# owner deletes it in the app (files/forget-drives): those are root's, the app can't.
# It reads two small files every few seconds and sends nothing to the car's network: a press
# only sends the action as a broadcast, as the car's own button settings make it do.
# Output goes to NEMESIS's service log: nemesis log service kilowatch/star-wheel
# KWT_STAR_PASSES=N stops after N passes (off-car test; unset = forever).
export PATH=${KWT_PATH:-/data/nemesis/bin:/sbin:/vendor/bin:/system/sbin:/system/bin:/system/xbin}:$PATH
umask 077
PKG=com.nemesis.kilowatch
DATA=${KWT_DATA:-/data/data/$PKG}
STATE=${KWT_STATE:-/data/nemesis/state/kilowatch}
REQ=$DATA/files/star-wheel
SEEN=$STATE/star-wheel.seen
PREV=$STATE/star-wheel.prev
FORGET=$DATA/files/forget-drives
STAR=com.nemesis.kilowatch.action.PRECONDITION
PORT=com.nemesis.kilowatch.action.CHARGE_PORT
OPEN=com.nemesis.kilowatch.action.OPEN
WHEEL_NONE=com.mobis.intent.action.SWRC_CUSTOM_SHORTCUT
POLL=${KWT_STAR_POLL:-2}
PASSES=${KWT_STAR_PASSES:-0}
mkdir -p "$STATE" 2>/dev/null

log() { echo "$(date 2>/dev/null) $*"; }

ours() { [ "$1" = "$STAR" ] || [ "$1" = "$PORT" ] || [ "$1" = "$OPEN" ]; }

set_to() {
    [ "$cur" = "$1" ] && return 0
    if ! ours "$cur"; then
        if [ -n "$cur" ]; then echo "$cur" > "$PREV"; else rm -f "$PREV"; fi
    fi
    setprop persist.sys.key.swrccustom "$1" && log "wheel star key: $2 (was ${cur:-unset})"
}

apply() {
    cur=$(getprop persist.sys.key.swrccustom 2>/dev/null)
    case "$1" in
        on) set_to "$STAR" Precondition ;;
        port) set_to "$PORT" "Open charge port" ;;
        open) set_to "$OPEN" "Open Kilowatch" ;;
        off)
            ours "$cur" || return 0
            to=$(cat "$PREV" 2>/dev/null)
            if [ -z "$to" ] || ours "$to"; then to=$WHEEL_NONE; fi
            setprop persist.sys.key.swrccustom "$to" && log "wheel star key: back to $to"
            ;;
    esac
}

n=0
while :; do
    req=$(cat "$REQ" 2>/dev/null)
    if [ -n "$req" ] && [ "$req" != "$(cat "$SEEN" 2>/dev/null)" ]; then
        apply "${req%% *}"
        echo "$req" > "$SEEN"
    fi
    if [ -f "$FORGET" ]; then
        for k in keep keep.last keep.new; do rm -f "$STATE/$k/files/drives.csv" "$STATE/$k/files/drive.csv" "$STATE/$k/files/forget-drives"; done
        rm -f "$FORGET" && log "drive log deleted from the kept copies"
    fi
    n=$((n + 1))
    if [ "$PASSES" -gt 0 ] && [ "$n" -ge "$PASSES" ]; then exit 0; fi
    sleep "$POLL"
done
