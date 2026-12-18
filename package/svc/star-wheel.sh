#!/system/bin/sh
# Kilowatch service kilowatch/star-wheel: sets the steering wheel's star key for the app.
#
# The wheel's key is the property persist.sys.key.swrccustom, which only root can set (the
# car's mode service has a setter for the head unit's key only, which the app calls itself).
# The app's switch in Remote & settings (StarKey.setWheel) writes files/star-wheel in its own
# data: "on <time>" or "off <time>". Each new request is applied once, so a key changed later
# in the car's own button settings is left as it is.
#   on:  the key's current action is noted, then it sends Kilowatch's Precondition action
#   off: only if the key still sends Kilowatch's action, back to the noted one (else "None")
# It reads one small file every few seconds and sends nothing to the car's network: a press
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
STAR=com.nemesis.kilowatch.action.PRECONDITION
WHEEL_NONE=com.mobis.intent.action.SWRC_CUSTOM_SHORTCUT
POLL=${KWT_STAR_POLL:-2}
PASSES=${KWT_STAR_PASSES:-0}
mkdir -p "$STATE" 2>/dev/null

log() { echo "$(date 2>/dev/null) $*"; }

apply() {
    cur=$(getprop persist.sys.key.swrccustom 2>/dev/null)
    case "$1" in
        on)
            [ "$cur" = "$STAR" ] && return 0
            if [ -n "$cur" ]; then echo "$cur" > "$PREV"; else rm -f "$PREV"; fi
            setprop persist.sys.key.swrccustom "$STAR" && log "wheel star key: Precondition (was ${cur:-unset})"
            ;;
        off)
            [ "$cur" = "$STAR" ] || return 0
            to=$(cat "$PREV" 2>/dev/null)
            if [ -z "$to" ] || [ "$to" = "$STAR" ]; then to=$WHEEL_NONE; fi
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
    n=$((n + 1))
    if [ "$PASSES" -gt 0 ] && [ "$n" -ge "$PASSES" ]; then exit 0; fi
    sleep "$POLL"
done
