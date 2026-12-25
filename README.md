<p align="center"><img src="docs/icon.png" alt="Kilowatch icon" width="128"></p>

# Kilowatch

[![Support on Ko-fi](https://img.shields.io/badge/Ko--fi-Support%20Kilowatch-FF5E5B?logo=kofi&logoColor=white)](https://ko-fi.com/zpoon) [![GitHub Sponsors](https://img.shields.io/badge/GitHub%20Sponsors-zpoon-EA4AAA?logo=githubsponsors&logoColor=white)](https://github.com/sponsors/zpoon)

**A charging dashboard for Hyundai, Kia and Genesis EVs with the Gen5W navigation head unit.** See how your car is charging, set it up for each place you charge, and see where your energy goes, right on the car's screen.

![Charging](docs/mockups/charging.png)

## Features

**Charging**
- Live power, time left, charge limit and range, for AC, DC and V2L
- Stop a charge with one button (above 50%)
- Open and close the charge port in Park
- Pop-up when a charge ends, and an optional reminder to plug in
- Charges that happen while the car is off are logged too

**Smart charging** ([how it works](docs/smart-charging.md))
- Learns when you leave, and finishes charging just before you go
- Charges only as much as tomorrow needs
- Warms the car on cold mornings
- Your own settings come back when you unplug

![Tonight's plan: on its own, the battery sits at 80% for almost 10 hours; with Smart charging it charges just in time to 65%](docs/mockups/tonight.png)

**Energy**
- Live power to the drivetrain, climate, electronics and battery care
- How much range climate is costing you
- Drive log: each drive's energy, cost and efficiency against your usual

![Energy page: live power to each part of the car, this drive so far, and the last 10 minutes](docs/mockups/energy.png)

**Preconditioning**
- Warm the battery for a fast charge with one tap, no route needed
- Shows the battery temperature and time left

![Warming the battery](docs/mockups/conditioning.gif)

**Limits and places**
- Charge limits in 1% steps, charging current, off-peak hours and departures
- One-tap presets, and *100% once* for a trip
- Settings and prices for each place you charge, sent automatically when you arrive
- Up to six time-of-use rates per place

**History**
- Every charge with its energy, cost and power graph
- Costs include AC charging losses, measured on your own car
- Monthly energy, cost, efficiency and battery care

| Charge plan | Places |
|---|---|
| ![Charge plan](docs/mockups/plan.png) | ![Places](docs/mockups/places.png) |
| **History** | **Drive log** |
| ![History](docs/mockups/history.png) | ![Drive log](docs/mockups/drives.png) |

**More**
- ★ key shortcuts for preconditioning, the charge port or opening Kilowatch
- Status page for your phone, behind a PIN
- [Home Assistant](docs/home-assistant.md) over MQTT
- [Your own server](server/README.md) to check on the car from anywhere

The pictures are drawn off-car with made-up data.

## Safety and privacy

- Charge settings change only when you tap something, or through features you set up. For read-only, switch off *Let Kilowatch change charge settings* in Settings.
- Commands go only through the car's own services, and [each one was reviewed](notes/vehicle-commands.md). The car's software isn't modified.
- It never reads your VIN, serial numbers or Plug & Charge contract IDs.
- Your position stays on the car and is never logged or sent.
- The drive log stays on the head unit unless you export it. It keeps each drive's times, distance, energy and place names, not the route.

## Supported cars

Ioniq 5, Ioniq 6 and EV6 with built-in navigation (the Gen5W head unit), on any firmware. Other cars show as not compatible.

| Car | Status |
|---|---|
| Hyundai Ioniq 5 (US, 260903) | Used daily: charging, plans, presets, preconditioning, the charge port and star keys confirmed. the Energy page and drive log are new, like Smart charging: reports welcome |
| Hyundai Ioniq 5 (Canada, 260206) | Reported running by an owner: AC charging sessions logged and charge limits set |
| Kia EV6 | Reported running by an owner |
| Hyundai Ioniq 6, and other regions and firmware | Expected to work, not yet tested |

DC charging and V2L readings are still being checked. The Energy page and drive log stay empty on some older cars.

## Install

Use the NEMESIS package or the HMG-API mod, not both.

**[NEMESIS](https://github.com/xwtk/hmg_nemesis) Store:** while parked, connect the head unit to Wi-Fi, then install **Kilowatch** from the Store in NEMESIS Manager. Turn Wi-Fi off afterwards if you use wireless CarPlay or Android Auto.

**USB drive:**
1. Download **gen5w-Kilowatch-USB.zip** from the [latest release](../../releases/latest).
2. Unzip it to the top level of an exFAT or FAT32 drive.
3. With the car on, plug it in and confirm the install.

**[HMG-API](https://github.com/Open-HMG/HMG-API):** install `kilowatch-<version>.zip` from the HMG-API app.

**Updating:** install over the old version. Your history, places and settings are kept. If an earlier update lost your history, run the [rescue stick](tools/rescue-stick) *before* updating again.

**Uninstalling:** NEMESIS Manager > My Packages > Uninstall. A copy of your data stays on the head unit in case you reinstall; delete `/data/nemesis/state/kilowatch/keep` to remove it.

## Tips

- **Save each place's spot while parked there:** Plan > *Edit*, tap the place, then *Save this spot*. Automatic settings and Smart charging need it.
- **Preconditioning** needs the car on (READY), *Battery conditioning* switched on, and at least 20% battery.
- **The phone page, Home Assistant and your server** need the head unit's Wi-Fi, which can make wireless CarPlay drop every minute or two.

> [!CAUTION]
> **Don't use NEMESIS's Settings → Use Telematics Internet** for the phone page or your server. It uses the car's built-in modem and SIM, which the manufacturer provides only for its own services.

## Help and contributing

Something wrong? [Open an issue](../../issues) with an export from Settings > Help > Save to USB (see the note below). DC charging, V2L and reports from other cars help most. To build or test it, see [CONTRIBUTING.md](CONTRIBUTING.md).

> [!IMPORTANT]
> **Issues are public, and an export shows your routine:** when the car drove and charged, the odometer, and the names of your places. It never holds your VIN or your position. Attach only the files the problem needs, leave out `drives.csv` and `trips.csv` unless asked, and check `sessions.csv` and `commands.log` for place names or your server's address first.

## Credits and licences

- Kilowatch is made by [zpoon](https://github.com/zpoon). Copyright (C) 2026 Nicholas Torkos. If it helps you, you can support it on [Ko-fi](https://ko-fi.com/zpoon) or [GitHub Sponsors](https://github.com/sponsors/zpoon).
- Preconditioning follows paytondev's [Launchpad](https://github.com/paytondevs/gen5w-preconditioning) (GPL-3.0); the charge port button follows eclipseempire's [hkmc-chargeport-button](https://github.com/eclipseempire/hkmc-chargeport-button) (MIT); see `NOTICE.md`.
- Runs through [NEMESIS](https://github.com/xwtk/hmg_nemesis) by xwtk, or as an [HMG-API](https://github.com/Open-HMG/HMG-API) mod.
- Kilowatch is AGPL-3.0 (see `LICENSE`). The Ioniq 5 picture on the charging screen (`app/assets/car_top.png`) is used under a license held by the maintainer and isn't covered by the AGPL; see `app/assets/NOTICE.md`.
- Not affiliated with Hyundai, Kia or Genesis. Changing your car's settings is at your own risk.
