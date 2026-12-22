#!/system/bin/sh
# Kilowatch service kilowatch/climate-wake: a second way to be awake for Timed climate, and a
# record of what the head unit does while the car is off.
#
# The app sets the power controller's own timer and an Android alarm (ClimateTimer). Once the head
# unit is off only the first can wake it (notes/vehicle-commands.md, "What wakes the head unit");
# this is for the time it's still up after switching off. The app writes the time to wake to files/climate-wake
# (seconds since 1970); from then on, for 20 minutes, this pokes the app until it has read its
# plan. It starts nothing in the car itself: the app decides, with all its checks.
#
# files/wake.log (exported with the app's logs) says when this stopped running and for how long
# (the head unit asleep or off), and when Android went down or came up while Linux ran.
# KWT_WAKE_PASSES=N stops after N passes (off-car test; unset = forever).
export PATH=${KWT_PATH:-/data/nemesis/bin:/sbin:/vendor/bin:/system/sbin:/system/bin:/system/xbin}:$PATH
umask 022
PKG=com.nemesis.kilowatch
DATA=${KWT_DATA:-/data/data/$PKG}
STATE=${KWT_STATE:-/data/nemesis/state/kilowatch}
REQ=$DATA/files/climate-wake
SEEN=$STATE/climate-wake.seen
LOG=$DATA/files/wake.log
POLL=${KWT_WAKE_POLL:-20}
PASSES=${KWT_WAKE_PASSES:-0}
mkdir -p "$STATE" 2>/dev/null

number() { case "$1" in ''|*[!0-9]*) return 1 ;; esac; }

log() {
    [ -d "$DATA/files" ] || return 0
    set -- "$(date '+%Y-%m-%d %H:%M:%S' 2>/dev/null) $*"
    if [ -f "$LOG" ]; then
        lines=$((lines + 1))
        [ "$lines" -gt 3000 ] && { rm -f "$LOG"; lines=0; }
    fi
    echo "$1" >> "$LOG"
}

lines=0; n=0; last=; android=
log "service started, up $(cat /proc/uptime 2>/dev/null)"
while :; do
    now=$(date +%s 2>/dev/null)
    if number "$now"; then
        if [ -n "$last" ] && [ $((now - last)) -gt $((POLL + 100)) ]; then
            log "not running for $(((now - last) / 60)) min, up $(cat /proc/uptime 2>/dev/null)"
        fi
        last=$now
        a=$(getprop init.svc.zygote 2>/dev/null)/$(getprop sys.boot_completed 2>/dev/null)
        [ "$a" = "$android" ] || { log "Android: $a"; android=$a; }
        t=$(cat "$REQ" 2>/dev/null)
        if number "$t" && [ "$now" -ge "$t" ] && [ "$now" -lt $((t + 1200)) ] && [ "$t" != "$(cat "$SEEN" 2>/dev/null)" ]; then
            if [ "$a" = running/1 ]; then
                am broadcast -n "$PKG/.ClimateTimer\$Alarm" >/dev/null 2>&1
                am startservice -n "$PKG/.Monitor" >/dev/null 2>&1
                echo "$t" > "$SEEN"
                log "time to wake: told the app"
            else
                log "time to wake, but Android isn't running ($a)"
            fi
        fi
    fi
    n=$((n + 1))
    if [ "$PASSES" -gt 0 ] && [ "$n" -ge "$PASSES" ]; then exit 0; fi
    sleep "$POLL"
done
