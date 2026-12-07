# Kilowatch

An EV charging dashboard for Hyundai/Kia/Genesis **Gen5W** head units (Android 4.4),
installed as a NEMESIS package or as an HMG-API mod. Built for the Ioniq 5 first.

**0.1.0 is read-only:** it reads the car's EV service and never sends anything to the car.
Changing charge limits, current, off-peak hours and departure times comes later, one
reviewed setting at a time.

![Charging screen (mockup)](docs/mockups/charging.png)

![Places and schedules (mockup)](docs/mockups/places.png)

Mockups of where the app is going: the charging screen, and the planned places and
schedules editor with 1% charge-limit steps (not in 0.1.0, which is read-only).

## What it shows

- **Charging:** battery ring with your limit, charging power, time left and when it'll be
  done, range now and at the limit, and V2L output. The battery inside the car drawing
  lights to the charge level and pulses slowly while energy flows.
- **Schedule:** the charge settings the car has now (read-only in this version).
- **History:** every charging session with energy and cost (your home and DC rates), and
  what charged while the car was off (the head unit is suspended then, so that one is
  worked out from the battery level before and after).
- **Signals:** every raw value the car reports, with **Save to USB**, for checking the
  readings.

## Install

- **NEMESIS:** extract `gen5w-Kilowatch-USB.zip` to the top of a FAT32/exFAT USB drive and
  install from NEMESIS Manager, or install `kilowatch.zip` from the Package Store.
- **HMG-API:** install `kilowatch-<version>.zip` from the HMG-API app (or
  `kilowatch-<version>-nemesis.zip` on a stick). Use one or the other: the NEMESIS package
  refuses to install while the HMG-API mod is on.

Cars: Ioniq 5, Ioniq 6, EV6 (any firmware: every reading is looked up by name on the
unit). Only tested off-car so far.

## Readings still being checked

Only the battery level's scaling is known for sure. Every other scaling and the charging
state rules are best guesses from the signal names, kept in one file
(`app/src/com/nemesis/kilowatch/core/Decoder.java`, marked "TO CHECK") until logs from a
parked, an AC-charging and a DC-charging car confirm them. AC charging power shows a dash
until then. Signals → Save to USB writes those logs.

## Build

```
ANDROID_SDK=<sdk> tools/build_apk.sh       # tests, then app/kilowatch.apk (JDK 17 for d8)
tools/make_package.sh                       # dist/kilowatch.zip + USB bundle
tools/make_hmgapi_mod.sh "$(tools/get_hmgapi_sdk.sh /tmp/sdk)" <mod key>
sh tests/run.sh                             # off-car tests only
```

Copyright (C) 2026 Nicholas Torkos. AGPL-3.0 (see `LICENSE`), the same licence as HMG-API. The car drawing is our own; no manufacturer files are in this repo.
