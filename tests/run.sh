#!/bin/sh
# Off-car tests: the decoder, state rules and session log against a fake car (plain JVM).
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
OUT=$ROOT/tests/out; rm -rf "$OUT"; mkdir -p "$OUT"
javac -encoding UTF-8 --release 8 -Xlint:-options -d "$OUT" $(find "$ROOT/app/src/com/nemesis/kilowatch/core" -name '*.java') "$ROOT/tests/java/CoreTest.java" "$ROOT/tests/java/MqttTest.java" 2>&1
# through a file, not a pipe: a pipe gives grep's result, and a failed test or build went by as a pass
RC=0; java -cp "$OUT" CoreTest > "$OUT/log" 2>&1 || RC=$?
grep -v "^Picked up" "$OUT/log" || true
exit $RC
