#!/bin/sh
# Off-car tests: the decoder, state rules and session log against a fake car (plain JVM).
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
OUT=$ROOT/tests/out; rm -rf "$OUT"; mkdir -p "$OUT"
javac -encoding UTF-8 --release 8 -Xlint:-options -d "$OUT" $(find "$ROOT/app/src/com/nemesis/kilowatch/core" -name '*.java') "$ROOT/tests/java/CoreTest.java" "$ROOT/tests/java/MqttTest.java" "$ROOT/tests/java/GlowTest.java" 2>&1
# through a file, not a pipe: a pipe gives grep's result, and a failed test or build went by as a pass
RC=0; java -cp "$OUT" CoreTest > "$OUT/log" 2>&1 || RC=$?
java -cp "$OUT" GlowTest >> "$OUT/log" 2>&1 || RC=$?
grep -v "^Picked up" "$OUT/log" || true
# the car's top bar covered every page once the full-screen flag had been cleared (0.2.0-beta.262): it's never to be
if grep -v '^ *\(//\|\*\)' "$ROOT/app/src/com/nemesis/kilowatch/MainActivity.java" | grep -q 'clearFlags(.*FULLSCREEN'; then echo "FAIL the full-screen flag is cleared: the car's top bar would cover the page"; RC=1; fi
# signals.csv with only the changes, made whole again (tools/expand_signals.py)
printf '1,AC,A=1 B=2\n2,AC,+ B=3 C=-4\n3,DONE,+ B=4 -A\n4,DONE,B=9\n' > "$OUT/raw"
if [ "$(python3 -I "$ROOT/tools/expand_signals.py" "$OUT/raw")" = "$(printf '1,AC,A=1 B=2\n2,AC,A=1 B=3 C=-4\n3,DONE,B=4 C=-4\n4,DONE,B=9')" ]; then echo "ok   signals.csv made whole again"; else echo "FAIL expand_signals.py"; RC=1; fi
exit $RC
