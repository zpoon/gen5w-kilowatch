# Kilowatch

<img src="docs/icon.png" width="96" alt="Kilowatch icon">

An EV charging dashboard for Hyundai/Kia/Genesis **Gen5W** head units (Android 4.4),
installed as a NEMESIS package or as an HMG-API mod. Built for the Ioniq 5 first.

**Changing settings is off by default.** Switched on (Remote page), Kilowatch can send charge
limits, AC current, off-peak hours, departure times and battery conditioning on/off to the
car through the car's own settings service: it shows every change first, logs it and reads
it back. Each of these five was reviewed on its own (`notes/vehicle-commands.md`). Nothing else is ever sent to the car.

![Charging](docs/mockups/charging.png)

![Fast charging](docs/mockups/fast-charging.png)

![Warming the battery](docs/mockups/conditioning.gif)

| | |
|---|---|
| ![Charge plan](docs/mockups/plan.png) | ![Places editor](docs/mockups/places.png) |

| Remote page on your phone |
|---|
| ![Remote page](docs/mockups/remote-page.png) |

Screens drawn off-car by `tools/preview` with made-up car data.

## What it shows

- **Charging:** battery ring with your limit, charging power, time left and when it'll be
  done, range now and at the limit, and V2L output. The battery inside the car drawing
  lights to the charge level and pulses slowly while energy flows. Under the battery: its
  temperature (lowest cell) and whether the car is conditioning it, with heater power. While
  it warms, the pack glows amber and a bar shows the battery temperature rising to about
  70°F (21°C, where the car stops heating), with the time left at the rate so far. A **Precondition** button warms the battery for fast
  charging: with the car on (READY), Battery conditioning on in the plan and the battery
  under 70°F, it asks the car to condition as if you were navigating to a fast charger, and
  cancels when you tap it again, when the car turns off, or if the car hasn't started within
  2 minutes (5 on an EV6). The car decides whether it actually heats. Needs "Let Kilowatch
  change charge settings" on. Based on paytondev's [Launchpad](https://github.com/paytondevs/gen5w-preconditioning).
- **Plan:** the charge settings the car has now, four quick presets (Daily, Road trip,
  Battery care, Quiet) and three places (Home, Work, Anywhere else) with limits in 1% steps,
  AC current, off-peak hours and two departures with climate and defrost. Tap one to see
  what it would change, then send it. Battery conditioning switches on or off from its row.
- **Places:** Home, Work and up to seven of your own (add, rename and delete them on the
  places page), plus Anywhere else. Each can have its own charging cost, e.g. free at work:
  sessions logged while the car is at that place's spot use it, everywhere else your AC/DC rates.
- **Full charges:** **100% once** raises both limits to 100% until the battery is full, then
  puts your limits back. **Full charge once a month** (off by default) does the same for the AC
  limit 30 days after the last full charge, as the owner's manual recommends (100% once a
  month, on AC). Changing the limit yourself meanwhile ends it and leaves your limit.
- **History:** every charging session with energy and cost (your home and DC rates), and
  what charged while the car was off (the head unit is suspended then, so that one is
  worked out from the battery level before and after). Tap a session for its power and
  battery graph.
- **Remote:** the switch for changing settings, your rates, a status page for your phone
  on the same Wi-Fi as the car (PIN, QR code), which can also stop and resume a charge if
  you allow it (it lowers the charge limit; Resume puts it back), and Home Assistant over MQTT
  (publish only, with discovery). Both off by default. Either needs the head unit's Wi-Fi
  client, and while that's connected wireless CarPlay can drop every 1–2 minutes.
- **Signals:** every raw value the car reports, with **Save to USB**, for checking the
  readings.

## Your own server

See the car's charging from anywhere and stop or resume a charge, even after the head unit
has gone to sleep (it shows the last values the car sent, and a stop waits for the car's
next check-in). Run `server/` on your own machine (Docker, a Raspberry Pi, a NAS; free),
press **Link a car** on its page and type the code on the car (Remote › Your server ›
Link). See `server/README.md`. A hosted option may come later.

The car needs internet while it's awake (the head unit's Wi-Fi client). The server never
gets the car's position, VIN or raw signals.

## Places by position

Save a spot for Home or Work (park there, **Save this spot**, pick a radius). Arriving there
sends that place's charge settings automatically (with changing settings switched on);
**Anywhere else** is sent when you plug in clearly away from them, once at least one spot is
saved (until then it's never sent, and its card doesn't say "auto"). Set each place's limits
before saving its spot. The position stays on the car: never logged, exported or sent.

## Install

- **NEMESIS:** extract `gen5w-Kilowatch-USB.zip` to the top of a FAT32/exFAT USB drive and
  install from NEMESIS Manager, or install `kilowatch.zip` from the Package Store.
- **HMG-API:** install `kilowatch-<version>.zip` from the HMG-API app (or
  `kilowatch-<version>-nemesis.zip` on a stick). Use one or the other: the NEMESIS package
  refuses to install while the HMG-API mod is on.
- **Updating:** install the new version over the old one; your history, places and settings
  are kept. (NEMESIS removes the old app before installing the new one, so the package saves
  them first and puts them back. Versions before this one didn't, so updating from those
  starts fresh.) After an uninstall the saved copy stays in `/data/nemesis/state/kilowatch/keep`
  and comes back with the next install; delete that folder to start fresh.

Cars: Ioniq 5, Ioniq 6, EV6 (any firmware: every reading is looked up by name on the
unit). Only tested off-car so far.

## Readings still being checked

Driving and Level 2 AC readings come from a real Ioniq 5 log. DC charging and V2L are
still best guesses from the signal names, kept in one file
(`app/src/com/nemesis/kilowatch/core/Decoder.java`, marked "TO CHECK"). Signals → Save to
USB writes the logs that check them, and the log of every change sent to the car.

## Build

```
ANDROID_SDK=<sdk> tools/build_apk.sh       # tests, then app/kilowatch.apk (JDK 17 for d8)
tools/make_package.sh                       # dist/kilowatch.zip + USB bundle
tools/make_hmgapi_mod.sh "$(tools/get_hmgapi_sdk.sh /tmp/sdk)" <mod key>
sh tests/run.sh                             # off-car tests only
tools/preview/run.sh build/preview          # every screen drawn off-car, as PNGs
tools/make_icons.sh                         # every icon, from docs/assets/*.svg
```

Copyright (C) 2026 Nicholas Torkos. AGPL-3.0 (see `LICENSE`), the same licence as HMG-API. The Ioniq 5 render on the charging screen (`app/assets/car_top.png`) is used under a license held by the maintainer and isn't covered by the AGPL; see `app/assets/NOTICE.md`. No other manufacturer files are in this repo.
