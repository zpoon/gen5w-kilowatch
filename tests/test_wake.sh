#!/bin/sh
# Off-car test of the climate-wake service. Usage: tests/test_wake.sh (KWT_SH=mksh for the unit's shell)
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
SH=${KWT_SH:-sh}
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
mkdir -p "$T/bin" "$T/data/files" "$T/state"
printf '#!/bin/sh\necho "$*" >> "%s/am"\n' "$T" > "$T/bin/am"
printf '#!/bin/sh\n[ "$1" = sys.boot_completed ] && cat "%s/boot" || cat "%s/zygote"\n' "$T" "$T" > "$T/bin/getprop"
cat > "$T/bin/logcat" <<'X'
#!/bin/sh
echo "12-22 17:40:00.100 V/HEVService(  620): TMU requested IG3 Control : true"
echo "12-22 17:40:00.120 V/HEVService(  620): [onEVIG3Responded] IG3TMUControlPin: 1, true"
echo "12-22 17:40:00.130 V/HEVService(  620): TMU/APP->HEVService_[getHEVStatus] flag: X, return: 1"
echo "12-22 17:40:01.000 D/TM_HSCANPacketRunner(  805): new buffer = [de][ad]"
echo "12-22 17:40:01.100 D/TM_HSCANPacketRunner(  805): Send packet error : mConnected is false, mSocketConnected : true"
echo "12-22 17:40:02.000 I/[IG3Checker](  805): Done. IG3 -> On"
X
chmod +x "$T/bin/"*
echo running > "$T/zygote"; echo 1 > "$T/boot"
export KWT_PATH="$T/bin" KWT_DATA="$T/data" KWT_STATE="$T/state" KWT_WAKE_PASSES=1 KWT_WAKE_POLL=0
fail() { echo "FAIL $*"; cat "$T/data/files/wake.log"; exit 1; }
run() { rm -f "$T/am"; $SH "$ROOT/package/svc/climate-wake.sh"; }
now=$(date +%s); req="$T/data/files/climate-wake"
run; [ ! -f "$T/am" ] || fail "nothing asked: nothing done"
[ "$(grep -c 'network: ' "$T/data/files/wake.log")" = 4 ] || fail "the network's lines, and only those"
grep -q "new buffer" "$T/data/files/wake.log" && fail "raw messages are never logged"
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
