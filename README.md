<p align="center"><img src="docs/icon.png" alt="Kilowatch icon" width="128"></p>

# Kilowatch

[![Support on Ko-fi](https://img.shields.io/badge/Ko--fi-Support%20Kilowatch-FF5E5B?logo=kofi&logoColor=white)](https://ko-fi.com/zpoon) [![GitHub Sponsors](https://img.shields.io/badge/GitHub%20Sponsors-zpoon-EA4AAA?logo=githubsponsors&logoColor=white)](https://github.com/sponsors/zpoon)

**A charging dashboard for Hyundai, Kia and Genesis EVs with the Gen5W navigation head unit.** See how your car is charging, set it up for each place you charge, and see where your energy goes, right on the car's screen.

![Charging](docs/mockups/charging.png)

## Features

**Charging**
- Live power, time left, charge limit and range, for AC, DC and V2L
- Shows your own car: Ioniq 5, Ioniq 6 or EV6, in its own color
- Stop a charge and start it again with one button (DC: stop only, above 50%)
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
- Drive log: each drive's energy, cost and efficiency against your usual, with green for better and amber or red for worse
- Energy recovered by slowing down, for each drive and live
- Driving style: whether your speed, starts and braking helped or hurt a drive's efficiency
- Regular trips: what each usually takes, and whether you have enough to get there and back

![Energy page: live power to each part of the car, this drive's efficiency, and the last 10 minutes](docs/mockups/energy.png)

**Preconditioning**
- Warm the battery for a fast charge with one tap, no route needed
- Shows the battery temperature and time left
- Tells you if a fast charge starts on a cold battery, so you can warm it next time
- Notices when the car's Battery Conditioning setting has turned itself off, which may be a bug when sending Bluelink or Kia Connect commands: asks you, or turns it back on by itself if you like

![Warming the battery](docs/mockups/conditioning.gif)

**Limits and places**
- Tap your limits to change them, in 1% steps, and the charging current with them
- Off-peak hours and departures for each place; the cheapest hours can come straight from its prices
- While it charges: drag the limit on the bar, tap the kW for the charging speed, or tap the time left to pick when it should finish
- One-tap presets, and *100% once* for a trip
- Settings and prices for each place you charge, sent automatically when you arrive
- Up to six time-of-use rates per place, with separate summer and winter prices and holidays if your plan has them
- Asks what a charge costs away from your places (per kWh, per hour, the total, or free), and remembers it for that charger
- Opens by itself when you park at home (off until you turn it on)
- V2L: choose the battery level it stops at (20–80%)
- Utility Mode: run the climate and electronics from the main battery while parked, until you press the power button

**History**
- Every charge with its energy, cost and power graph
- Costs include AC charging losses, measured on your own car
- Your battery's size measured from your drives, to compare with the car's figure
- Monthly energy, cost, efficiency and battery care

| Charge plan | Places |
|---|---|
| ![Charge plan](docs/mockups/plan.png) | ![Places](docs/mockups/places.png) |
| **History** | **Drive log** |
| ![History](docs/mockups/history.png) | ![Drive log](docs/mockups/drives.png) |
| **One drive** | **A regular trip** |
| ![One drive: 22% more than usual, mostly climate](docs/mockups/drive.png) | ![A regular trip and its last drives](docs/mockups/trips.png) |
| **Your driving** | |
| ![Your driving: about 15% more than usual, mostly by going faster](docs/mockups/driving.png) | |

**Works with [ccNC](https://github.com/JacobPantuso/ccnc-gen5w)**
- Takes on ccNC's theme, font and wallpaper, full screen between its bars (switch it off in Settings > Changing settings)
- From ccNC 2.1.2.1: Kilowatch widgets, and steps, conditions and triggers for your routines ([the full list](docs/integration.md#in-ccnc))
- Never undoes a charge setting you change in ccNC or another app

![Kilowatch in ccNC's look](docs/mockups/ccnc.png)

**More**
- Warns you if something keeps waking the parked car, which could strain the 12V battery
- ★ key shortcuts for preconditioning, the charge port or opening Kilowatch
- Status page for your phone, behind a PIN
- [Home Assistant](docs/home-assistant.md) over MQTT
- [Your own server](server/README.md) to check on the car from anywhere
- Backups to a USB drive or your server: charges, drives, places and settings

The pictures are drawn off-car with made-up data.

## Safety and privacy

- Charge settings change only when you tap something, or through features you set up. For read-only, switch off *Let Kilowatch change charge settings* in Settings.
- Commands go only through the car's own services, and [each one was reviewed](notes/vehicle-commands.md). The car's software isn't modified.
- It never reads your VIN, serial numbers or Plug & Charge contract IDs.
- Your position stays on the car and is never logged or sent. It remembers where your saved places are, and a charger once you give it a price; only a USB backup holds your places' positions.
- The drive log stays on the head unit unless you export it, back it up, or set up your own server or Home Assistant. It keeps each drive's times, distance, energy, place names and how it was driven (average speed, hard starts and braking), not the route or a top speed. Switch it off or delete it in Settings > Help and privacy.

## Supported cars

Any **Hyundai Ioniq 5**, **Hyundai Ioniq 6** or **Kia EV6** with built-in navigation (the Gen5W head unit), on any firmware. Owners have confirmed it running on all three. The **Kia Niro EV** (2020 and newer) is in testing. Other cars show as not compatible.

DC charging and V2L readings are still being checked. The Energy page and drive log stay empty on some older cars.

## Install

Use the NEMESIS package or the HMG-API mod, not both.

**[NEMESIS](https://github.com/xwtk/hmg_nemesis) Store:** while parked, connect the head unit to Wi-Fi, then install **Kilowatch** from the Store in NEMESIS Manager. Turn Wi-Fi off afterwards if you use wireless CarPlay or Android Auto.

**USB drive:**
1. Download **gen5w-Kilowatch-USB.zip** from the [latest release](../../releases/latest).
2. Unzip it to the top level of an exFAT or FAT32 drive.
3. With the car on, plug it in and confirm the install.

**[HMG-API](https://github.com/Open-HMG/HMG-API):** put `kilowatch-<version>.zip` in `HMGAPI/updates` on a USB drive, then in the HMG-API app tap *Check USB updates*, Kilowatch, and *Apply changes*.

**Moving from NEMESIS to HMG-API:** back up first (Settings > Backup), uninstall the NEMESIS package as below, install the mod, then restore. HMG-API leaves an app that's already there alone, so the mod wouldn't replace it.

**Updating:** install over the old version. Your history, places and settings are kept. If an earlier update lost your history, run the [rescue stick](tools/rescue-stick) *before* updating again.

### Set it up on a computer

Typing prices and hours is easier with a keyboard. The **[setup page](https://zpoon.github.io/gen5w-kilowatch/setup/)** fills in your places, limits, prices, hours, departures and settings, and saves them to a file for the car.

1. Already using Kilowatch? Back up to USB first (Settings > Backup) and open that file on the page, so you start from what you have.
2. Save the file to the USB drive.
3. In the car, open Settings > Backup, restore from the USB drive and choose *History and settings*. Your places and settings become the file's.

What you type stays in your browser. Only the map, if you open it, gets its pictures and searches from OpenStreetMap. The file holds your places' positions, so keep it private.

### Uninstalling

**First, let Kilowatch put your car's settings back.** Smart charging, *100% once* and a stopped charge can change your limits or off-peak hours for a while, and only Kilowatch knows what they were.

1. With the car on, open Settings > Changing settings and switch off *Let Kilowatch change charge settings*.
2. Wait until it shows as off. If something has to go back, it says so and takes up to a few minutes. If you stopped a charge by its limit and you're still plugged in, it may start again.
3. On 0.2.2 or older, do this before step 1: cancel *100% once*, and tap *Resume* if you stopped a charge.

Limits, hours and departures you chose yourself, or that a place set, stay as they are.

**Then remove it:**
- **NEMESIS:** NEMESIS Manager > My Packages > Uninstall. A copy of your data stays on the head unit in case you reinstall; delete `/data/nemesis/state/kilowatch/keep` to remove it.
- **HMG-API:** in the HMG-API app, tap Kilowatch, *Remove*, then *Apply changes*. This deletes your history, so back up first if you want to keep it. On 0.2.2 or older, also set the head unit's star key to something else in the car's button settings.

## Tips

- **Save each place's spot while parked there:** Plan > *Edit*, tap the place, then *Save this spot*. Automatic settings and Smart charging need it.
- **Preconditioning** needs the car on (READY), the car's *Battery Conditioning* setting on, and at least 20% battery. A cold battery can take 45 minutes or more, so start early.
- **The phone page, Home Assistant and your server** need the head unit's Wi-Fi, which can make wireless CarPlay drop every minute or two.

> [!CAUTION]
> **Don't use NEMESIS's Settings → Use Telematics Internet** for the phone page or your server. It uses the car's built-in modem and SIM, which the manufacturer provides only for its own services.

## Backup

**Settings > Backup** saves your charges, drives, places and settings to one file.

- **USB drive:** *Back up* and *Restore*. The file has the positions of your places, so keep it private and don't attach it to an issue.
- **Your server:** once linked, it backs up about once a day when something changed. Positions are left out.
- **Restoring** never deletes a charge or drive. Choose whether your places and settings come back too. Passwords, the PIN and the link to your server aren't in a backup.

![Settings > Backup](docs/mockups/backup.png)

## Help and contributing

Something wrong? [Open an issue](../../issues) with an export from Settings > Help and privacy > Save to USB (see the note below). DC charging, V2L and reports from other cars help most. To build or test it, see [CONTRIBUTING.md](CONTRIBUTING.md).

> [!IMPORTANT]
> **Issues are public, and an export shows your routine:** when the car drove and charged, and the odometer. It never holds your VIN or position. From 0.2.0, place names and addresses are replaced, and the drive log is left out unless you choose *Drives: yes*. On older versions, leave out `drives.csv` and `trips.csv`, and check `sessions.csv` and `commands.log` for place names or your server's address first.

## Credits and licences

- Kilowatch is made by Nicholas Torkos ([zpoon](https://github.com/zpoon)). Copyright (C) 2026 Nicholas Torkos. If it helps you, you can support it on [Ko-fi](https://ko-fi.com/zpoon) or [GitHub Sponsors](https://github.com/sponsors/zpoon).
- Manual preconditioning on these cars exists thanks to the [Ioniq5_CAN](https://github.com/tylerharvey/Ioniq5_CAN) project: Tyler Harvey and Roy ([dragz](https://github.com/dragz)) found the messages that start it, and Liz ([L1Z3](https://github.com/L1Z3)) wrote most of the [firmware](https://github.com/L1Z3/wicant-i-precondition) for their hardware button, with help from others listed there. Prefer a button that doesn't change your head unit? It's sold at [electroniqbuttons.com](https://electroniqbuttons.com/).
- Kilowatch's own way of asking the car follows paytondev's [Launchpad](https://github.com/paytondevs/gen5w-preconditioning) (GPL-3.0), which credits Ioniq5_CAN too.
- The charge port button follows eclipseempire's [hkmc-chargeport-button](https://github.com/eclipseempire/hkmc-chargeport-button) (MIT); see `NOTICE.md`.
- Runs through [NEMESIS](https://github.com/xwtk/hmg_nemesis) by xwtk, or as an [HMG-API](https://github.com/Open-HMG/HMG-API) mod.
- Kilowatch is AGPL-3.0 (see `LICENSE`). The Ioniq 5, EV6 and Ioniq 6 pictures on the charging screen (`app/assets/car_top.png`, `car_top_ev6.png`, `car_top_ioniq6.png`) are used under a license held by the maintainer and aren't covered by the AGPL; see `app/assets/NOTICE.md`.
- Not affiliated with Hyundai, Kia or Genesis. Changing your car's settings is at your own risk.
