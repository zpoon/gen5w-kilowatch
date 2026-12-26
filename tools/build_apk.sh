#!/bin/bash
# Build + sign the Kilowatch APK (com.nemesis.kilowatch) for the Gen5W head unit (Android 4.4).
#
#   ANDROID_SDK   Android SDK root (needs a platform android.jar and build-tools with
#                 aapt, d8, zipalign, apksigner)
#   BUILD_TOOLS   build-tools version (default 34.0.0)
#   PLATFORM      platform for android.jar (default android-19)
#   JDK17         a JDK 17 for javac and d8 (default /usr/lib/jvm/java-17-openjdk-amd64)
#   KWT_KEYSTORE_B64  the release signing key (CI secret); without it a throwaway key
#                 is made, which works but makes each update a reinstall
set -e
export LC_ALL=C.UTF-8
# d8 (build-tools 34) crashes on inner classes when it runs on JDK 21: use a JDK 17 when there is one
J17=${JDK17:-/usr/lib/jvm/java-17-openjdk-amd64}
[ -x "$J17/bin/java" ] && export JAVA_HOME="$J17" PATH="$J17/bin:$PATH"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
: "${ANDROID_SDK:?set ANDROID_SDK to your Android SDK root}"
: "${BUILD_TOOLS:=34.0.0}"
: "${PLATFORM:=android-19}"
BT="$ANDROID_SDK/build-tools/$BUILD_TOOLS"
AJ="$ANDROID_SDK/platforms/$PLATFORM/android.jar"
APP="$ROOT/app"; OUT="$APP/build"; KS="$APP/release.jks"
[ -x "$BT/d8" ] || { echo "no d8 in $BT"; exit 1; }
[ -f "$AJ" ] || { echo "no android.jar at $AJ"; exit 1; }
rm -rf "$OUT"; mkdir -p "$OUT/classes" "$OUT/gen" "$OUT/dex"

if [ -z "$KWT_TESTED" ]; then
  echo "== tests (off-car) =="
  sh "$ROOT/tests/run.sh" | tail -n 1 | grep -q "all passed" || { sh "$ROOT/tests/run.sh"; exit 1; }
fi

echo "== R.java =="
"$BT/aapt" package -f -m -J "$OUT/gen" -M "$APP/AndroidManifest.xml" -S "$APP/res" -I "$AJ"
echo "== javac =="
javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options -bootclasspath "$AJ" -classpath "$AJ" -d "$OUT/classes" $(find "$APP/src" "$OUT/gen" -name '*.java')
echo "== dex (d8, min-api 19) =="
"$BT/d8" --release --min-api 19 --lib "$AJ" --output "$OUT/dex" $(find "$OUT/classes" -name '*.class')
V=$(sh "$ROOT/tools/version.sh" name); C=$(sh "$ROOT/tools/version.sh" code)
echo "== package (version $V, code $C) =="
sed -e "s/android:versionName=\"[^\"]*\"/android:versionName=\"$V\"/" \
    -e "s/android:versionCode=\"[^\"]*\"/android:versionCode=\"$C\"/" "$APP/AndroidManifest.xml" > "$OUT/AndroidManifest.xml"
"$BT/aapt" package -f -M "$OUT/AndroidManifest.xml" -S "$APP/res" -A "$APP/assets" -I "$AJ" -F "$OUT/base.apk"
cp "$OUT/dex/classes.dex" "$OUT/classes.dex"
( cd "$OUT" && "$BT/aapt" add base.apk classes.dex >/dev/null )
"$BT/zipalign" -f 4 "$OUT/base.apk" "$OUT/aligned.apk"
echo "== sign (v1 for KitKat) =="
if [ -n "$KWT_KEYSTORE_B64" ] && [ ! -f "$KS" ]; then echo "$KWT_KEYSTORE_B64" | base64 -d > "$KS"; fi
if [ ! -f "$KS" ]; then
  echo "warning: no signing key (KWT_KEYSTORE_B64), using a throwaway one"
  keytool -genkeypair -keystore "$KS" -storepass android -keypass android -alias kwt -keyalg RSA \
    -keysize 2048 -validity 10000 -dname "CN=kilowatch" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks "$KS" --ks-pass pass:android --key-pass pass:android \
  --v1-signing-enabled true --v2-signing-enabled true --min-sdk-version 19 --out "$APP/kilowatch.apk" "$OUT/aligned.apk"
mkdir -p "$ROOT/package/app" && cp "$APP/kilowatch.apk" "$ROOT/package/app/kilowatch.apk"
echo "== done: app/kilowatch.apk (also copied to package/app/) =="
