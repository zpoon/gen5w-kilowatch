#!/bin/sh
# Backups end to end: the app's own code against a real server (server/kilowatch_cloud.py, on this machine)
# and a folder standing in for the USB drive. Uses the preview's android stand-ins.
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
APP=$ROOT/app/src/com/nemesis/kilowatch
B=$(mktemp -d); W=$(mktemp -d); SRV=
trap '[ -z "$SRV" ] || kill $SRV 2>/dev/null; rm -rf "$B" "$W"' EXIT
javac -encoding UTF-8 -nowarn -d "$B" $(find "$ROOT/tools/preview/stubs" "$APP" "$ROOT/app/src/dev" "$ROOT/tests/backup/src" -name '*.java' ! -name MainActivity.java ! -name CcncMedia.java) > "$W/javac" 2>&1 || { cat "$W/javac"; exit 1; }
PORT=$(python3 -I -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1",0)); print(s.getsockname()[1])')
KW_DB="$W/k.db" KW_PORT=$PORT python3 -I "$ROOT/server/kilowatch_cloud.py" 2> "$W/server" & SRV=$!
for i in 1 2 3 4 5 6 7 8 9 10; do python3 -I -c "import urllib.request; urllib.request.urlopen('http://127.0.0.1:$PORT/healthz')" 2>/dev/null && break; sleep 0.5; done
python3 -I -c "import sqlite3,sys; d=sqlite3.connect(sys.argv[1]); d.execute(\"INSERT INTO accounts (id,email,pw,created) VALUES (1,'a@b','x',0)\"); d.commit()" "$W/k.db"
mkdir "$W/usb"
rc=0; java -Dfile.encoding=UTF-8 -cp "$B" com.nemesis.kilowatch.BackupSim "http://127.0.0.1:$PORT" "$W/k.db" "$W/usb" > "$W/out" 2>&1 || rc=$?
grep -v "^Picked up" "$W/out"
exit $rc
