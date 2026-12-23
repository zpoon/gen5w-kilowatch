#!/bin/sh
# dist/nightshift.zip: Nightshift, which the NEMESIS package depends on, built from the commit
# nightshift.json pins. ANDROID_SDK and JAVA_HOME as for tools/build_apk.sh.
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
get() { python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))[sys.argv[2]])' "$ROOT/nightshift.json" "$1"; }
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
git -C "$T" init -q
git -C "$T" fetch -q --depth 1 "https://github.com/$(get repo)" "$(get commit)"
git -C "$T" checkout -q FETCH_HEAD
[ "$(cat "$T/VERSION")" = "$(get version)" ] || { echo "nightshift.json says $(get version), that commit is $(cat "$T/VERSION")"; exit 1; }
NS_SUFFIX= sh "$T/tools/build.sh" > /dev/null
mkdir -p "$ROOT/dist"
cp "$T/dist/nightshift.zip" "$ROOT/dist/nightshift.zip"
echo "wrote dist/nightshift.zip ($(get version))"
