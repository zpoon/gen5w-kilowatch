#!/bin/sh
# Off-car tests: the decoder, state rules and session log against a fake car (plain JVM).
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
OUT=$ROOT/tests/out; rm -rf "$OUT"; mkdir -p "$OUT"
javac -encoding UTF-8 --release 8 -Xlint:-options -d "$OUT" $(find "$ROOT/app/src/com/nemesis/kilowatch/core" -name '*.java') "$ROOT/tests/java/CoreTest.java" "$ROOT/tests/java/MqttTest.java" 2>&1 | grep -v "^Picked up" || true
java -cp "$OUT" CoreTest 2>&1 | grep -v "^Picked up"
