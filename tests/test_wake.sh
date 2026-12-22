#!/bin/sh
# Off-car test of the climate-wake service. Usage: tests/test_wake.sh (KWT_SH=mksh for the unit's shell)
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
SH=${KWT_SH:-sh}
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
mkdir -p "$T/bin" "$T/data/files" "$T/state"
printf '#!/bin/sh\necho "$*" >> "%s/am"\n' "$T" > "$T/bin/am"
printf '#!/bin/sh\n[ "$1" = sys.boot_completed ] && cat "%s/boot" || cat "%s/zygote"\n' "$T" "$T" > "$T/bin/getprop"
chmod +x "$T/bin/"*
echo running > "$T/zygote"; echo 1 > "$T/boot"
export KWT_PATH="$T/bin" KWT_DATA="$T/data" KWT_STATE="$T/state" KWT_WAKE_PASSES=1 KWT_WAKE_POLL=0
fail() { echo "FAIL $*"; cat "$T/data/files/wake.log"; exit 1; }
run() { rm -f "$T/am"; $SH "$ROOT/package/svc/climate-wake.sh"; }
now=$(date +%s); req="$T/data/files/climate-wake"
run; [ ! -f "$T/am" ] || fail "nothing asked: nothing done"
echo $((now + 600)) > "$req"; run; [ ! -f "$T/am" ] || fail "not before its time"
echo $((now - 1300)) > "$req"; run; [ ! -f "$T/am" ] || fail "not long after it"
echo "rubbish" > "$req"; run; [ ! -f "$T/am" ] || fail "a damaged file does nothing"
echo $((now - 5)) > "$req"; echo stopped > "$T/zygote"; : > "$T/boot"
run; [ ! -f "$T/am" ] || fail "Android down: nothing to tell"
grep -q "Android isn't running" "$T/data/files/wake.log" || fail "Android down is noted"
echo running > "$T/zygote"; echo 1 > "$T/boot"
run; grep -q 'com.nemesis.kilowatch/.ClimateTimer$Alarm' "$T/am" || fail "told once Android is up"
run; [ ! -f "$T/am" ] || fail "only once"
echo "all passed"
