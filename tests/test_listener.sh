#!/bin/sh
# How Kilowatch's listeners answer the car's services (CarReply), against the car's own reading of it.
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
OUT=$(mktemp -d)
trap 'rm -rf "${OUT:?}"' EXIT
A=$ROOT/app/src/com/nemesis/kilowatch
if grep -n "reply.writeNoException" "$A"/*.java | grep -v "/CarReply.java:"; then echo "FAIL  a listener answers by itself: use CarReply.answer"; exit 1; fi
javac -encoding UTF-8 -nowarn -d "$OUT" "$A/CarReply.java" $(find "$ROOT/tests/listener" -name '*.java')
java -cp "$OUT" com.nemesis.kilowatch.ListenerTest
