<p align="center"><img src="docs/icon.png" alt="Kilowatch icon" width="128"></p>

# Kilowatch

[![Support on Ko-fi](https://img.shields.io/badge/Ko--fi-Support%20Kilowatch-FF5E5B?logo=kofi&logoColor=white)](https://ko-fi.com/zpoon) [![GitHub Sponsors](https://img.shields.io/badge/GitHub%20Sponsors-zpoon-EA4AAA?logo=githubsponsors&logoColor=white)](https://github.com/sponsors/zpoon)

**A charging dashboard for Hyundai, Kia and Genesis EVs with the Gen5W navigation head unit.** See exactly how your car is charging, set it up the way you want for each place you charge, let it learn your routine and charge just in time, warm the battery before a fast charge, see where your energy goes on every drive, and keep track of every session and what it cost, right on the car's screen.

Kilowatch installs from the [NEMESIS](https://github.com/xwtk/hmg_nemesis) Package Store or a USB drive, or as an [HMG-API](https://github.com/Open-HMG/HMG-API) mod. It reads everything through the car's own services and never touches the car's software.

![Charging](docs/mockups/charging.png)

## <img src="docs/smart-charging-icon.png" alt="" width="36" align="top"> Smart charging

**Kilowatch learns your routine and charges around it.** It notices when you usually leave each place, then has the car wait so charging finishes just before you go, charges only as much as tomorrow needs, and warms the car on cold mornings. *Tonight's plan* shows exactly what changes:

![Tonight's plan: on its own, the battery sits at 80% for almost 10 hours; with Smart charging it charges just in time to 65%](docs/mockups/tonight.png)

[More about Smart charging ↓](#smart-charging)

## Features

### See your charging
- **Live charging:** power, time left and when it'll be done, the charge limit, and range now and at the limit, for AC and DC charging and V2L.
- **The battery pack lights up** to the charge level and pulses while energy flows.
- **Energy in the battery:** about how many kWh it holds now and how many it takes to reach the limit.
- **Battery temperature** (the coldest cell) and whether the car is conditioning it, with heater power.
- **Open and close the charge port** from the screen or a ★ key, in Park, with one tap. The screen shows when the port is open, and warns if it's open when you drive off.
- **Stop charging,** AC or fast charging, with one button (the car has none of its own). Kilowatch lowers the charge limit to just below the battery level, and puts your limits back when you unplug or tap *Put limits back*. Works above 50%, the car's lowest limit.
- **A pop-up when a charge ends** while you're in the car: complete, or stopped short of the limit (over any screen; can be switched off).
- **A plug-in reminder** (off until you switch it on): arriving at one of your places below a level you choose, the car's pop-up reminds you to plug in.
- **Opens when you want it:** from a ★ key, or by itself when you plug in with the head unit's screen on (off until you switch it on). Both are in Settings > Keys and pop-ups.
- **Charged while the car was off?** Kilowatch works out what was added from the battery level before and after, and logs it as a session.

| Fast charging | Charge port |
|---|---|
| ![Fast charging](docs/mockups/fast-charging.png) | ![Not plugged in, with the charge port open and a button to close it](docs/mockups/charge-port.png) |

<a id="smart-charging"></a>

### <img src="docs/smart-charging-icon.png" alt="" width="32" align="top"> Smart charging
Kilowatch learns your routine from when you plug in and unplug at each of your places: when you usually leave (per day of the week), how fast each place charges, and how much a usual day out takes. Then, each part with its own switch in Settings > Smart charging (all off until you turn them on):
- **Ready just in time:** the car waits, and charging ends 30 minutes before you usually leave, instead of the battery sitting full all night. It uses the car's own off-peak schedule, so it works while the head unit sleeps, and stays inside off-peak hours you've set yourself (finishing before they end). Below a level you choose (30 to 80%) it never holds the charge back: the car charges as it would without Kilowatch (right away, or in your own off-peak hours). It holds back only at Home (your first place), since a shared or public charger may end an idle session or charge idle fees.
- **Your charger's speed:** Kilowatch learns it from your charges, or type what the charger or car shows (*Set charger speed*) and it plans with that, charging losses taken off.
- **Just enough for tomorrow:** the AC limit goes down to what that day usually takes plus a margin (+20, 30 or 40%), or the car doesn't charge at all when the battery already covers it.
- **Warm the car before I leave:** on cold nights (below 50°F, 32°F, or always), a departure with climate at your usual time and the temperature you choose, with defrost below freezing, so the car warms up from the wall.
- **Tonight's plan** shows the night as a picture: what the car would do on its own next to what Smart charging set, and how much less time the battery waits charged.
- **Your own settings come back** when you unplug or leave, or when you switch a part off. Anything you change by hand overnight stays as you set it.
- **Built not to leave you short:**
  - **Skip tonight**, on the Charging page while the car waits or has stopped at tonight's lower limit, puts your own schedule and limit back at once (leaving early, an unplanned trip).
  - Raise the limit after it planned (by hand, a preset, *100% once*) and it plans again for the new limit.
  - If a night ends well short of its plan (a charger that didn't start, slower charging than learned), *Ready just in time* pauses at that place until you resume it in Settings.
  - The warm-up is only set while plugged in, or at 50% or more, since unplugged it runs on the battery.

It needs about a week of overnight charges at a place before it plans anything there, and only plans for a usual departure in the next day.

While the car waits, the Charging page shows when it starts and when it'll be ready, with *Skip tonight* one tap away:

![Smart charging waiting: starts 4:40 AM, ready by 7:10 AM, with Skip tonight](docs/mockups/smart-waiting.png)

![Settings > Smart charging: ready just in time, just enough for tomorrow, warm the car before I leave, and what Kilowatch has learned](docs/mockups/smart-charging.png)

### Warm the battery before a fast charge
- **One button to precondition.** Kilowatch asks the car to warm the battery the way its own navigation does when you route to a fast charger, with no route needed. Based on paytondev's [Launchpad](https://github.com/paytondevs/gen5w-preconditioning). You can also put it on the ★ key: with HMG-API, choose *Kilowatch: Precondition* in the car's button settings; with the NEMESIS package, choose *Precondition* for the head unit or steering wheel star key in Settings > Keys and pop-ups. A star key can open and close the charge port instead (*Kilowatch: Charge port*), or open Kilowatch (*Kilowatch: Open*).
- **Watch it warm:** a bar shows the battery temperature climbing to 70°F (21°C, where the car stops heating), with the time left.
- **Stops on its own** when you tap it again, when the car is switched off, or if the car doesn't start conditioning within 2 minutes (5 on an EV6). The car always decides whether it actually heats.

![Warming the battery](docs/mockups/conditioning.gif)

### Charge your way
- **Charge limits in 1% steps** for AC and DC (the car's own screen only goes in 10% steps), plus AC charging current, off-peak hours, two departure times with climate (and its temperature) and defrost, and battery conditioning on or off.
- **Quick presets:** Daily, Road trip, Battery care and Quiet, one tap each. Fast charging goes to 100% in all but Battery care (80%), so it doesn't stop early and cost idle fees. Tap *Edit*, then a preset, to rename it or change its limits and current.
- **Every change goes straight to the car** when you tap it; a short pop-up shows what the car read back, and every change is logged.
- **100% once:** charge to full for a trip, then your usual limits come back on their own.
- **Full charge once a month** (optional): the owner's manual recommends charging to 100% once a month, on AC. Kilowatch raises the AC limit when it's due and puts your limit back once the battery is full.

![Charge plan](docs/mockups/plan.png)

### Places
- **Settings for each place you charge.** Home, Work and up to seven of your own, plus "Anywhere else".
- **Sent automatically when you arrive.** Save a spot (park there, tap *Save this spot*, pick a radius), and the place's limits, current and schedule go to the car when you get there. "Anywhere else" is sent when you plug in clearly away from all of them.
- **A charging cost per place.** Free at work, your home rate at home: each session uses the cost of the place it charged at.
- **Charging losses counted.** On AC, some of the power you pay for never reaches the battery. Kilowatch measures how much on your own car (about 15% until it has) and prices what came from the wall. DC sessions are priced on the energy added.
- **Time-of-use costs.** Give a place up to six time windows with their own rates on chosen days, e.g. free from 9 AM to 5 PM while your solar covers it, or your plan's peak and off-peak hours, and your usual rate the rest of the time. Energy is priced by when it went in, so a charge that runs from the afternoon into the evening is split, and History shows how much came in free hours.
- **Your position stays on the car.** It's only used to tell which place you're at, and is never logged, exported or sent anywhere.

![Places](docs/mockups/places.png)

### See where your energy goes
- **Energy page:** what the drivetrain, climate, electronics and battery care use right now, with regen flowing back to the battery in green.
- **This drive so far:** energy, distance and efficiency next to your usual, plus the last 10 minutes as a graph.
- **What climate costs you,** as the miles (or km) of range it's taking.
- **Drive log** (History > Drives): each drive's distance, energy, cost and efficiency. Tap one to see where the energy went and what made it better or worse than your usual.
- **Only place names are kept,** never where you drove.

![Energy page: live power to the drivetrain, climate, electronics and battery care, this drive so far, and the last 10 minutes](docs/mockups/energy.png)

| Drive log | One drive |
|---|---|
| ![Drive log](docs/mockups/drives.png) | ![One drive: where the energy went, compared with your usual](docs/mockups/drive.png) |

These come from the car's own energy readings. Some older cars don't give them, and those parts stay empty there.

### History and costs
- **Every charging session** with energy, cost and where it charged; tap one for its power and battery graph.
- **This month at a glance:** energy, cost, and how much was AC and DC, plus the last six months.
- **kWh that fit your battery:** the car's battery health is counted in when the car gives it, or set your own usable size (Settings > Rates and battery).
- **Your rates:** one for AC at home, one for DC, and any place's own. Type them in dollars or cents (0.14 or 14).
- **Battery care:** hours each month the battery sat plugged in above 90% (or 80% or 85%, your choice), and its average level while plugged in, so you can see Smart charging's effect.
- **Driving efficiency** from the odometer: mi/kWh (or kWh/100 km) over your recent driving, a monthly chart with the outside temperature to show the winter drop, and the drive before each charge on its session page.

| History | Battery care |
|---|---|
| ![History](docs/mockups/history.png) | ![Battery care](docs/mockups/care.png) |

### From your phone and Home Assistant
- **A status page for your phone** on the same Wi-Fi as the car, behind a PIN (scan the QR code). It can also stop and resume a charge if you allow it.
- **Home Assistant over MQTT:** every value as a sensor, set up automatically (publish only), including the odometer, outside temperature and driving efficiency. **[Set it up](docs/home-assistant.md)**
- **Your own server** (optional, free, Docker or a Raspberry Pi): see the last charging status from anywhere, and stop or resume a charge at the car's next check-in. **[Set it up](server/README.md)**

All three are off by default. The phone page and Home Assistant need the head unit's Wi-Fi to be connected (see the tips below).

| Status page on your phone |
|---|
| ![Remote page](docs/mockups/remote-page.png) |

### Made for the car's screen
- **Easy to read and press:** large, bright text and big buttons, and a near miss still counts. Hold − or + to keep going.
- **Everything in Settings,** in six sections: changing settings, smart charging, keys and pop-ups, rates and battery, remote access (phone page, Home Assistant, your server) and help.
- **Feels like the car's own apps:** taps click like the stock buttons (following the car's touch-sound setting), what you touch lights up straight away, screens slide in, and the car's top bar (time, back, home) stays visible.
- **Smooth drawing** on the head unit's graphics chip. If anything looks wrong, switch off *Hardware drawing* in Settings > Help.

### Safe to try
- **You decide what changes.** Kilowatch changes the car's charge settings only when you tap something, or with features you set up yourself (places, full charges, Smart charging). To make it read-only, switch off *Let Kilowatch change charge settings* in Settings.
- **Only reviewed settings, through the car's own services.** Each one was checked on its own (`notes/vehicle-commands.md`), and nothing else is ever sent.
- **Your data stays yours.** Kilowatch never reads your VIN, serial numbers or Plug & Charge contract IDs.
- **Updates keep your history, places and settings.**

Screens shown here are drawn off-car with made-up data.

## Supported cars

Hyundai Ioniq 5, Ioniq 6 and Kia EV6 with the Gen5W navigation head unit, on any firmware: every reading is looked up by name on the car.

| Car | Status |
|---|---|
| Hyundai Ioniq 5 (US, 260903) | Used daily: charging, plans, presets, preconditioning, the charge port and star keys confirmed. the Energy page and drive log are new, like Smart charging: reports welcome |
| Hyundai Ioniq 5 (Canada, 260206) | Reported running by an owner: AC charging sessions logged and charge limits set |
| Kia EV6 | Reported running by an owner |
| Hyundai Ioniq 6, and other regions and firmware | Expected to work, not yet tested |

DC charging and V2L readings are still being checked against real logs. If yours look wrong, please [open an issue](../../issues) with an export (Settings > Help > Save to USB).

**Ioniq 5, Ioniq 6 and EV6 only.** NEMESIS Manager and HMG-API show Kilowatch as not compatible on other cars, including other Hyundai and Kia EVs (Kona Electric, Niro EV, Soul EV, Ioniq Electric): they share the same software, but nothing has been checked on them yet. If you'd like to help bring one in, please [open an issue](../../issues).

**Navigation trims only.** Cars without built-in navigation have a different head unit ("Display Audio") that isn't supported.

## Install

**NEMESIS Package Store (easiest):**
1. Connect the head unit to the internet: in NEMESIS Manager tap the **WiFi** button (or use the car's Wi-Fi settings) and join your phone's hotspot or your home Wi-Fi. Do this while parked: wireless CarPlay and Android Auto can drop while the head unit's Wi-Fi is connected to a network.
2. In NEMESIS Manager, open the **Store**, find **Kilowatch** and tap **Install**.
3. Open **Kilowatch** from NEMESIS Manager's home screen.
4. Turn the head unit's Wi-Fi off again if you use wireless CarPlay or Android Auto.

Updates show up in the Store the same way. The Store can lag a little behind the [latest release](../../releases); a USB drive always has the newest.

**NEMESIS from a USB drive:**
1. Download **gen5w-Kilowatch-USB.zip** from the [latest release](../../releases).
2. Unzip it onto a USB drive formatted exFAT or FAT32, so `NEMESIS.data` and `packages/` are at the top level.
3. With the car on, plug in the drive and confirm the install.
4. Open **Kilowatch** from NEMESIS Manager's home screen.

**HMG-API:** install `kilowatch-<version>.zip` from the HMG-API app, or `kilowatch-<version>-nemesis.zip` from a USB drive. Use either the NEMESIS package or the HMG-API mod, not both.

**Updating:** install the new version over the old one (from the Store, a USB drive or the HMG-API app). Your history, places and settings are kept. (Updating from a test build older than 0.1.0-beta starts fresh.) If an earlier update lost your history, run the [rescue stick](tools/rescue-stick) *before* installing a new version, as updating can overwrite the saved copy.

**Uninstalling:** in NEMESIS Manager go to My Packages → Uninstall. A copy of your data stays on the head unit and comes back if you install again; delete `/data/nemesis/state/kilowatch/keep` to start fresh.

## Tips

- **Changing settings is on from the start.** Kilowatch still only sends something when you tap it, or for places, full charges and Smart charging you set up. For read-only, switch off *Let Kilowatch change charge settings* in Settings > Changing settings.
- **Smart charging learns per place,** so save your places' spots first: it needs to know where it is.
- **Save a place's spot while parked there:** Plan > *Edit*, tap the place, *Save this spot*. Settings > Help shows whether the GPS has a position.
- **Preconditioning needs the car on (READY)** and *Battery conditioning* switched on, which you can do from the Charge plan page. The car also won't warm the battery below 20%, or in utility mode.
- **The phone page, Home Assistant and your server need the head unit's Wi-Fi.** While it's connected to a network, wireless CarPlay can drop every minute or two, so you may want to turn it on only at home.
- **The head unit sleeps when the car is off,** so live readings stop then. Charging that happens while it's asleep is still logged once it wakes.

> [!CAUTION]
> **Don't use NEMESIS's Settings → Use Telematics Internet** for the phone page or your server. It uses the car's built-in modem and SIM, which the manufacturer provides only for its own services.

Having a problem? [Open an issue](../../issues) and attach an export from Settings > Help > Save to USB.

## Contributing

Reports from other cars (especially DC charging and V2L logs) and bug reports help most. Building, testing and how the car's settings are reviewed are in [CONTRIBUTING.md](CONTRIBUTING.md).

## Credits and licences

- Kilowatch is made by [zpoon](https://github.com/zpoon). Copyright (C) 2026 Nicholas Torkos. If it helps you, you can support it on [Ko-fi](https://ko-fi.com/zpoon) or [GitHub Sponsors](https://github.com/sponsors/zpoon).
- Preconditioning follows paytondev's [Launchpad](https://github.com/paytondevs/gen5w-preconditioning) (GPL-3.0); the charge port button follows eclipseempire's [hkmc-chargeport-button](https://github.com/eclipseempire/hkmc-chargeport-button) (MIT); see `NOTICE.md`.
- Runs through [NEMESIS](https://github.com/xwtk/hmg_nemesis) by xwtk, or as an [HMG-API](https://github.com/Open-HMG/HMG-API) mod.
- Kilowatch is AGPL-3.0 (see `LICENSE`). The Ioniq 5 picture on the charging screen (`app/assets/car_top.png`) is used under a license held by the maintainer and isn't covered by the AGPL; see `app/assets/NOTICE.md`.
- Not affiliated with Hyundai, Kia or Genesis. Changing your car's settings is at your own risk.
