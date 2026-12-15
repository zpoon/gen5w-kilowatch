# Contributing to Kilowatch

## Builds

GitHub Actions builds everything (`.github/workflows/build.yml`): every pull request and push to `main` runs the tests and builds the signed APK, the NEMESIS package and USB bundle, and the HMG-API mod, as `0.1.0-beta.<n>`. Download them from the run's *Artifacts*, along with every screen drawn by the preview. A release tagged `v<VERSION>` (or a pre-release tagged `v<VERSION>-beta.<n>`) gets its files attached by CI.

To build locally:

```
ANDROID_SDK=<sdk> tools/build_apk.sh       # tests, then app/kilowatch.apk (JDK 17 for d8)
tools/make_package.sh                       # dist/kilowatch.zip + USB bundle
tools/make_hmgapi_mod.sh "$(tools/get_hmgapi_sdk.sh /tmp/sdk)" <mod key>
sh tests/run.sh                             # off-car tests
sh tests/test_keep.sh                       # the package keeping data across an update
python3 -I server/test_cloud.py             # the server
tools/preview/run.sh build/preview          # every screen drawn off-car, as PNGs
tools/make_icons.sh                         # every icon, from docs/assets/*.svg
```

A local build without the signing key uses a throwaway one, which won't install over a release.

## Readings still being checked

Driving and Level 2 AC readings come from a real Ioniq 5 log. DC charging and V2L are still best guesses from the signal names, kept in one file (`app/src/com/nemesis/kilowatch/core/Decoder.java`, marked "TO CHECK"). Signals → Save to USB writes the logs that check them, and `commands.log`, the log of every change sent to the car.

## Car settings

Kilowatch only sends the settings reviewed in `notes/vehicle-commands.md`, only through `CarWriter`, and only with *Let Kilowatch change charge settings* on. A new one needs its own review there first: what the car's own apps send, the service's handling, and what could go wrong.
