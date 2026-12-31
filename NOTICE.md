# Notices

Kilowatch is licensed under the GNU AGPL-3.0 (`LICENSE`).

## Launchpad

The Precondition button's car requests (`PrecondControl`: which of the car's route-conditioning
commands, their values, order, timing, keep-alive and cancel) follow paytondev's Launchpad,
https://github.com/paytondevs/gen5w-preconditioning, licensed under the GNU GPL-3.0 (added
2026-12-08). Its own README and TEMPERATURE-AND-TIMEOUT.md describe them. Earlier, Launchpad also
gave the idea of reading the conditioning indicator and the cluster's battery temperature
(`BatteryInfo`). Kilowatch's code for both is its own; the GPL-3.0 and the AGPL-3.0 allow
combining (section 13 of each).

## hkmc-chargeport-button

The Open charge port button uses the same two calls as eclipseempire's hkmc-chargeport-button,
https://github.com/eclipseempire/hkmc-chargeport-button (MIT, Copyright (c) 2026 Gregory
Taylor): the body control service's `requestChargeLockDoor(false)` and the system service's
`getGearPStatus()`. Kilowatch's code (`ChargePort`) is its own.

## ccNC for Gen5W

From JacobPantuso's ccNC for Gen5W, https://github.com/JacobPantuso/ccnc-gen5w (MIT, Copyright (c) 2026
Jacob Pantuso; `licenses/ccnc-gen5w-MIT.txt`), at its author's invitation: the bars in `CcncBar` (its Chrome's
layout, sizes and colours), the now-playing feeds in `CcncMedia`, and in `CcncLook` its built-in themes' colours,
its day and night rule and how it tells the makes apart. The owner's theme, wallpaper, font and
icons are read on the head unit from the ccNC Home installed there; none of those files are in this repository.
How the charge light drives the car's ambient light (`ChargeGlow`) follows ccNC's `GlowService` and `QuickAmbient`.
`app/src/dev/ccnc/sdk/CcncExtension.java` is ccNC's SDK file (from its release/2.1.2.1 branch), unchanged, as its guide says to use it.

## Images

`app/assets/car_top.png`, `car_top_ev6.png` and `car_top_ioniq6.png`: see `app/assets/NOTICE.md`.
