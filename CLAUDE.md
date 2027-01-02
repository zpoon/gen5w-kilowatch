# Kilowatch: notes for Claude

EV charging dashboard for Gen5W head units (Android 4.4, Dalvik), as a NEMESIS package
(`package/`, id `kilowatch`) and an HMG-API mod (`kilowatch/`, mod id `kilowatch`, UUID
334060c0-79ea-8420-8fec-9cd56190e9f0). One app for both: `com.nemesis.kilowatch`.
Maintainer: zpoon (Nick). Reference car: 2023 Ioniq 5 SEL, US, 260903.

## Before adding anything (Nick, 2026-12-29)

For every request, new option or screen, in this order:
1. Can Kilowatch do this already, even if it's called something else? Then make that easier to find, or name it better. No second way to do the same thing.
2. Can the app work it out itself, from what it knows or the owner already typed? Then no option. Nothing is ever typed in twice.
3. If it still needs an option: simple, everyday changes are front and center; the rest is a level down, out of the way but there for who wants it.

Adding something is also the time to look for what it makes unnecessary. A request says what an owner is after, not how to build it.

## Rules

- Only the reviewed setters in `Signals.SETTERS` (`setTargetSOC`, `setVCMSCurrent` (owner's OK 2026-12-26, in place of `setOBCCurrent`, which his car ignored),
  `setEconomicChargeTime`, `setDepartTimeNClimateSet`, `setBatteryConditioning`, and for the
  Precondition button only `setBattCondRouteDis`, `setBattCondRemainTime`, `setBattCondEvStation`,
  and for the charge port button only the body control service's `requestChargeLockDoor(false)` (open)
  in Park, and `requestChargeLockDoor(true)` (close) in Park, unplugged, with the door reading open (`ChargePort`, 2026-12-21); reviews in `notes/vehicle-commands.md`),
  since 2026-12-26 `requestImmediatelyCharging` (AC stop, its release, and start: `core/ChargeSwitch`'s three requests only, through `ChargeNow`), and `setV2XDischrgLimSocVal` (20-80 % in tens) and `setUtilModeSet(2)` (on only; READY and Park; two taps), both from Plan > V2L and Utility Mode only, never by a routine, a place or remotely (`core/CarPower`);
  only through `CarWriter`, only while "Let Kilowatch change charge settings" is on (default on
  since 2026-12-18, owner's call; an owner can switch it off), each sent on the owner's tap (or
  the owner's own automations: places on arrival, full charges, Smart charging), logged (`commands.log`) and read back. A new setter (
  `setChgStopSta`, DC power, route conditioning, ...) needs its own review first; the notes
  say what is known about each (from the car's own EV app, `HKMC_TAppEV3`). With HMG-API, commands go through `hmgapid vehicle-do`
  once HMG-API offers them.
- Remote viewing shows the status behind a PIN, never on the CarPlay hotspot, wherever it is (`core/HomeNet`, 0.2.3: HMG-API 2.0 moves it; only `wlan0`'s home address, IPv4).
  Its one action is stop/resume a charge (owner's call, 2026-12-07): POST `/api/stop` and
  `/api/resume`, logged in, with our `X-Kilowatch` header and same origin, only with its own
  switch (`remoteStop`) and "allow changes" both on (off by default). AC is stopped with the car's
  own remote request and started again by Resume (`CarWriter.cancel`/`restart`, 0.2.0; limits untouched; the request must always be released: `cancelSent`,
  `releaseLeft`); DC, or a car that doesn't take it, by lowering
  the limit in use with the reviewed `setTargetSOC` (`core/Stop`), not `setChgStopSta(1)`
  (offered by the car only while `VCMS_CHGSTOP_STA` is 1, not yet seen). Home Assistant (MQTT) only publishes. Both off by default.
- Kilowatch server (`server/`, owner's call 2026-12-07): self-hosted (Docker, free). The paid
  hosted option (Fly.io, Lemon Squeezy, $15 a year) is shelved (2026-12-08): core app and
  self-hosting first. Its server code stays and is tested, but the app has no hosted default
  and nothing advertises it. The car sends decoded status and
  sessions and runs queued stop/resume only under the same two switches; the server keeps
  only known status keys. Off until the owner links a car.
- Location (owner's call 2026-12-07): read for geofenced places only (`core/Geofence`,
  `Monitor`); kept in memory, never logged, exported or sent (the cloud gets the place name).
  Since 2026-12-29 (Nick's OK) also a charger away from the places, only once its owner types a price there (`ChargeCost`, setting `chargers`): on the head unit only,
  never in a log, export, backup or on the server; Settings > Rates and battery forgets them.
  Arriving at a saved spot sends that place's settings automatically (owner's choice), only
  with "allow changes" on. Waking the head unit by SMS is allowed in principle by the owner;
  not built (needs the car's number and a test that an SMS wakes it).
- Never read the Plug & Charge contract ids (`CCM_*PCID*`, `Signals.forbidden`), VIN or
  serials. No manufacturer files in the repo. Image exceptions: `app/assets/car_top.png`
  (Ioniq 5, 2026-12-07) and `car_top_ev6.png` (EV6, 2026-12-26; shown when `ro.build.product` starts with `CVEV`, `DashView.carFile`; `car_top_ioniq6.png` for `CEEV`, with the charge port further forward), top-down renders
  the owner holds a license for; they aren't covered by the AGPL (`app/assets/NOTICE.md`). Another car's picture: 760 x 391, body spanning x 5-723 and y 28-318. No other manufacturer images.
- Version: 0.2.3 released 2026-12-31. The next is 0.2.4, fixes only (Nick, 2027-01-01): #108, #110, #111, #115, a new car's first backup and the star key's second press (#121, his call), on `release-0.2.4`, to be tried on his car before he releases it. Also History's months, Older/Newer when restoring and the Home place (#122) (his OK, 2027-01-01). Features wait for the one after: #98, #81, #113, #116, #118, #120.
  Bump once per release, not per change (`VERSION`, the manifest,
  `kilowatch/mod.json`, and the server's own in `server/kilowatch_cloud.py`: nodiaque's Unraid image is built from `main` only when that one changes, so a bump goes in with the last of a release's server changes; `server/test_cloud.py` checks it), with `WhatsNew`'s `ID` and `LINES`. Builds come from GitHub Actions
  (`.github/workflows/build.yml`, owner's call 2026-12-15), not from a session: every push to
  `main` and every PR builds `<VERSION>-beta.<n>` with versionCode n = run number + 20 (above
  the hand-made test1-test13, codes 1-13); a pre-release tagged `v<VERSION>-beta.<k>` builds
  that name; a release tagged `v<VERSION>` builds plain VERSION (code ...999, above every beta).
  The release's files are attached by CI, once: it refuses a release that has them already, as HMG-API's catalogue pins the mod's zip by SHA-256. Secrets: `KWT_KEYSTORE_B64` (base64 of
  `kilowatch.jks`), `HMGAPI_MOD_KEY` (`kilowatch-mod.key`). Don't hand out builds made here.
- Commits authored as Nick (`Nick <n.torkos@gmail.com>`); Claude only as co-author; no links to Claude sessions.

## Layout

- `app/src/.../core/`: plain Java (no Android): `Signals` (every name read), `Decoder`
  (scaling and state rules; everything provisional is marked TO CHECK), `Sessions`
  (session log, "while the car was off" estimate). Tested by `tests/run.sh`.
- `HevSource`: the car's EV service by name (reflection): `com.hkmc.Service.HEV_SERVICE`,
  `HEVManager$HEVFlag`, `getHEVStatus(int)` and allowlisted `get*` groups only.
- `core/ChargePlan` (the car's charge settings from `getLastEconomicChargeTime`/
  `getLastDepartTimeNClimateSet`, and wanted plans; unknown fields carried as read),
  `core/Changes` (what a plan would change, which setters), `core/StatusJson`, `core/Mqtt`
  (publish-only client, Home Assistant discovery), `core/Qr` (QR maker for the remote URL).
- `Monitor`: service, polls every 5 s (1 s while the screen is open), logs sessions (with
  30 s samples for the graph. Missing a charge is the worst bug here (owner, 2026-12-21, #47):
  `Sessions.find` works from the level alone, as a parked car's level only rises by charging:
  `base` is the lowest level since the car stopped or the last logged charge, kept in `last.txt`
  with the odometer; a rise above it that no session has is logged, whatever the plug and
  charging signals say, and whether the head unit restarted or only slept. Jumps over 5 % need a
  second reading; READY and unplugged resets `base` (regen); with no gap, plug or charging signal
  only from 3 %. Files are swapped in whole, the log and the open session synced, and `open.csv`
  is deleted only once the log has the session. Test: `CoreTest.gaps` and `randomDays` (thousands of
  random days, every charge compared with the log): run it with more seeds after any change there.
  A charge left open when the head unit went off goes on after the restart (`recover`, `carryOn`, 0.1.3: still plugged in, not moved, no
  lower level, same kind; before, it was logged there and a second one began at 0 kWh); its file stays until the first reading decides.
  Still missed: a charge between drives the app didn't see, if the level ended up no higher;
  nothing is logged while the clock is still in 2015) and raw signal and group changes (`signals.csv`); starts
  `Remote` (web page, port 8080) and `HomeAssistant` (MQTT) when on. `CarWriter`: the only
  writer. `Plans`: three quick presets (a fourth, Road trip, only shows once its owner has changed it, `Plans.shown`: as it came it did what "Charge to 100% once" does, without putting the limits back; limits and current only; the Plan page's Edit button turns on edit mode, `planEdit`, where a tap on a preset opens its sheet, `presetSheet`, and on a place the places editor, instead of sending it; "+ Add place" there; per-card Edit buttons were too small to hit on a car; sheet: name, AC/DC limit, current, Reset to the one it came with; saved as `preset<i>`, removed when back as it came) and places (Home, Work and up to `MAX_OWN` = 7 of the owner's
  own, then "Anywhere else" always last; each with an optional cost per kWh, `ChargePlan.rate`,
  used for sessions logged while the car is at its spot: `Session.where`/`rate`; and optional
  time-of-use hours, `core/TimeOfUse`: up to `MAX` = 6 windows (the object is the first, `more` the rest; first match wins; #54) on chosen days, each with its own rate, e.g. free
  solar hours; `Sessions.price` prices each rise in the level by the time it went in, a
  charged-while-off session splits by the share of its time in the window; `Session.touKwh`/
  `touRate` (the average when `touMixed`)/`freeKwh`; prices are typed as dollars or cents, `typedRate`, and rate boxes never open empty: the head unit's number keys had no decimal point then; edited on the places page's cost sheet). `DashView`: the whole UI drawn at 1920x720 (pages:
  Charging, Plan + places editor, History + session, Settings: seven sections on the left,
  `SECTIONS`/`section` (Changing settings, Smart charging, Keys and pop-ups, Rates and battery, Remote access with its three pages in `remotePage`, Backup, Help and privacy), the chosen one on the right; new settings go in a section there; the raw-signal page is gone, `signals.csv` still logs them for the
  export). `core/ChargeEnd` + `Monitor.chargeEnded`: the car's toast when a charge ends while
  still plugged in (complete, or stopped short; a minute off first; not after our own stop;
  Settings > Keys and pop-ups, `chargeEndPopup`, on by default). `core/PlugReminder` +
  `Monitor.plugReminder`: on a geofence arrival at an own place (not "Anywhere else"), unplugged
  and below `plugBelow` (default 50 %), the car's toast says so; read-only; `plugReminder`, off
  by default, same section. `WhatsNew`: a screen of its own once after an update: six things in a few words each (no icons: too much to keep up, Nick), and a code for that version's release notes on GitHub, which have the rest (Nick, 2026-12-30). Preview `15-*`
  (`seenNews` = `WhatsNew.ID`; not on a fresh install), again from Settings > Help; change `ID`
  with `LINES` for each beta. The battery card's energy line (`core/Energy`: level x pack size,
  "≈", hidden while warming).
- Smart charging (2026-12-21, Settings > Smart charging, off by default): "Ready just in time".
  `core/Habits` learns from `trips.csv` (every plug-in and unplug: time, place name, level; never
  the position; exported with the logs): the usual departure per weekday at each own place
  (unplugging after a stay of 3 h or more; a day's own departures from 3, else its group's,
  weekdays or weekend, from 4; at least 60 % within 2 h of the median; the early quarter is taken),
  the place's AC speed (median of its last sessions of an hour or more; at Home the owner can type the charger's own figure, `smartKw`, planned at x 1/1.15 (`Wall`), not below the learned one unless the figure typed is, and at most 15 % over it, `Habits.planKw`) and an outing's usual use.
  `core/JustInTime` plans the night: start = departure - margin (30 min, not a choice; a longer `smartBuffer` from 0.1.0 is kept) -
  energy needed / speed x 1.15 - 10 min, in 10-minute steps; window to departure + 2 h; only for a
  departure within the next day, and not for under 30 min of waiting. Never below the floor
  (`smartFloor`, 30-80 % in 5 % steps, default and lowest 30): plugged in below it, "Ready just in time" sends nothing and the car's own schedule decides (at once, or the owner's off-peak hours; the car's
  schedule can't "charge to the floor, then wait" without the head unit awake mid-charge); the other parts still apply. With the owner's own
  off-peak schedule on it only starts later inside it (never outside; the owner's end kept with
  "only"), and since 0.2.3 it's planned to be done by the end of those hours with "Prioritize off-peak" too, as it would go on at a dearer rate. `SmartCharge` carries it out through the car's own off-peak schedule
  (`setEconomicChargeTime`, mode 3 "charge only during off-peak", both windows; `ChargePlan.exactMode`
  lets it set and later put back any mode 0-3, plans and places never do), 30 s after arriving
  at an own place or on plugging in there, so the car waits by itself while the head unit sleeps.
  The car's schedule as it was (`smartPrev`: mode and both windows; a window the car never had
  set stays, unused with the mode back off) goes back on unplugging, leaving the place unplugged,
  or the switch going off. Logged in commands.log. The Charging page's waiting state reads
  "Smart charging · Starts ... · ready by ...". Not yet on a car.
  A plug-in counts 10 s later (`plugWait`, `smartPlugAt`), and hours the car leaves unanswered are sent again (`notTaken`; an EV6 ignored four
  sent in the second it was plugged in, `notes/vehicle-commands.md`). A plan the car doesn't have is never shown for long. The same car reads "unplugged" for a second as its schedule goes back: within 2 min of our sending one, an unplug counts
  from 3 s and a second reading (`wroteAt`, `unplugAt`), else "Skip tonight" undid itself. Test: `SmartSim.plugIn`.
  Not leaving the car short (2026-12-21, edge-case review; aim: a minimum charge first, at the lowest
  cost, battery health after): with the owner's "only" window the charge must be done by its end
  (`JustInTime`: ready = min(ready, owner's end)); a limit above the one planned for (`smartFor`,
  2 min after planning, `smartAt`) puts the schedule back and plans it again (`smartReplan`, schedule
  only, `plan(..., SCHED)`); "Skip tonight" (Charging page, in place of Precondition;
  `SmartCharge.skip`, `smartSkip` = the place) puts the schedule and limit back and plans nothing
  more until unplugged or away, the warm-up stays; holding back only at Home (Plans' first place)
  (`holdsAt`); at unplugging, a plan past its ready time more than
  `MISS_MARGIN` (5) under its limit (or a lower limit since, e.g. a stop) pauses "Ready just in time"
  at that place (`smartPaused:<place>`, Settings shows it with Resume); switching "allow changes" off
  with anything pending puts it all back first (`putBackThenOff`, `smartOffAfter`), then goes off;
  since 0.2.3 a stop's and a full charge's limits go back first too (`putBackOthers`, `CarWriter.stopBack`, `FullChargeControl.putBack`: whichever is in the car first, forgotten only once the car shows the owner's; test `SmartSim.changesOff`), so that switch is what an owner turns off before uninstalling (README);
  the warm-up only while plugged in or at `WARM_UNPLUGGED_MIN` (50 %) or more, else it waits for the
  plug (`smartWarmLater`, planned with `plan(..., DEP)` at plug-in). Not handled yet: cold nights
  (speed learned in milder weather, more use per day), a lower charging current than when the speed
  was learned, irregular early departures, and the floor's all-or-nothing (it can't charge to the
  floor, then wait, without the head unit awake). Tests: `tests/test_smart.sh` nights 9-13.
  The settings screen stays simple (owner's call, 2026-12-21): a switch per part, its choices only while
  on, no choice riskier than the default (lower ones saved by 0.1.0 are lifted), and one amber line with
  a button when something stops it (changes off, no spot saved, paused), else tonight's plan or "Still
  learning". "Skip tonight" shows while our schedule or limit is in the car and it isn't charging
  (`SmartCharge.holding`), so also when it's done at a lowered limit.
  Two more parts there, each with its own switch (2026-12-21): "Just enough for tomorrow"
  (`smartEnough`, `smartExtra` +20/30/40 %): `Habits.dayNeed` learns a day out from each own place
  per weekday (level at unplugging there minus the lowest plug-in level before the car is back,
  within 36 h; the busier quarter; own day from 3, group from 4, all from 5), and
  `JustInTime.enough` lowers the AC limit (`setTargetSOC`) to need + extra in 5 % steps, at least
  50 %, only below the owner's limit; none during a full charge; at or above it the car doesn't
  charge that night. "Warm the car before I leave" (`smartWarm`, `smartWarmBelow` 10 °C / 0 °C /
  always): below that outside temperature, a departure (`setDepartTimeNClimateSet`) with climate
  (defrost below 0 °C) at the usual time rounded down to 10 min, only that weekday, in a free slot
  (none when both are in use), not when the car's own departure already warms it then; to
  `smartWarmTemp` (none: the car's own). Departure climate temperature (`Departure.temp`, the car's
  coding 2-36 = 58-92 °F = 15-32 °C in halves, `ChargePlan.temp`): the places editor has a stepper
  per departure while climate is on; saved with places (older lines: none, the car's). What each part changed is
  kept (`smartPrev`, `smartLimitPrev`/`smartLimitSet`, `smartDepPrev`/`smartDepSlot`) and put back
  on unplugging or leaving (all), or its switch going off (that part); a limit changed since stays,
  and a departure only while its slot still has ours. An unplug is remembered (`smartBack`) until
  everything is back. Tonight as a picture (`core/Tonight`, `smartTonight`, cleared with the rest):
  the car on its own (from plug-in or its own off-peak start to the owner's limit, then waiting
  there) next to Smart charging (waiting, charging to the limit for tomorrow, ready, warming), at
  the place's learned speed (7.2 kW assumed until learned); the "Tonight's plan" sheet
  (`tonightOpen`, `tonightSheet`: each night as the battery level, waiting flat, an eased rise while charging, flat at the end level; the night 9 PM-6 AM shaded; figures: time less waiting charged, tonight's limit, warm-up; gradients kept in `sheetShaders`) from the Charging page's headline chip and Settings > Smart
  charging. Test: `tests/test_smart.sh` (a week of nights against a stand-in car,
  `tests/smart`; CI).
- Woken while parked (Nick, 2026-12-31; `core/Wakes`; not on a car): an owner's openHAB asked Bluelink for a fresh status every 5 min and started his head unit 58 times a day. Starts more than 3 h after the car was last on are counted
  (the head unit wakes itself for 2 h or so after parking; other owners' logs: 2 to 7 in 24 h); from 15 in 24 h: the car's toast once at the next drive, and a card in Kilowatch (`wakeSheet`, with the main battery's drop while parked from 3 %), again after a week at the earliest. No setting; "Don't warn me again" is `wakeWarn`. Test `CoreTest.wakes`; preview `30-woken`.
- Cold fast charge (0.2.3; Nick, 2026-12-31; `core/ColdCharge`; not on a car): a fast charge begun under 10 C and at 70 % or less, not preconditioned (or tried) in the last hour, is said once while it charges, with Precondition (and the setting, if off) for next time; every two weeks at most (`coldSaid`).
  No setting. One owner's charge behind it (6 C: 66 kW, 108 at most): check the 10 C with more logs. Test `CoreTest.coldCharge`; preview `31-*`.
- Put back, then forget (0.2.4; HMG-API's review of 0.2.3, 2026-12-31): what the owner had (Smart charging's, a stop's, a full charge's) is forgotten only once the car reads back as it was, else kept and sent again a minute later. Hours given up on after three tries (`smartDropped`) are kept until the unplug,
  and go back if the car takes ours late. While changes are going off (`SmartCharge.offPending`) nothing else is sent. Opened by itself and untouched, Kilowatch goes back to what was on the screen as the car leaves Park (`Monitor.byItself`); messages that can wait hold until the gear has been left alone for a minute (`core/Calm`).
  An hourly price isn't used for a charge that ran while the head unit was off. A new setting in `Backup.KEEP` also goes in its type's list (`fits`). Tests: `CoreTest.review`, `SmartSim.plugIn`/`changesOff`. Not on a car.
- Keep battery conditioning on (0.2.3; Nick, 2026-12-30; Settings > Changing settings, `keepConditioning`, off by default): Bluelink can leave the car's setting off; `core/KeepConditioning` puts it back at
  the next drive, only if it went off with nobody at the screen (`keepWanted`). Never undoes the owner's own off. Without the switch it asks, in Park (`condSheet`). Rules in `notes/vehicle-commands.md`. Tests: `CoreTest.keepConditioning`, `askConditioning`; preview `28-*`. Not on a car.
- Pop-ups (0.2.3; Nick, 2026-12-30): five kinds, `core/Say`: INFO (blue i), DONE (green tick), NOTICE (amber triangle, !), ERROR (red cross), ASK (accent ?). `DashView.sign` and `kindColor` are the only place they're drawn: the pop-up at the top (`show`, sorted by
  `Say.of` from what it says; a notice or error stays 9 s) and the cards that inform or ask (`away`, `condSheet`, `paidSheet`, `restoreSheet`); editors and pages have none. Anything said from outside the screen goes through `StarKey.say`: our pop-up while Kilowatch is open, else the car's own, which can't be styled.
  A new sentence goes in `CoreTest.said`. Say "Battery Conditioning setting" for the car's checkbox, "preconditioning" or "warming" for the battery being warmed: owners mixed them up. Preview `28-*`, `29-*`.
- Battery size (`core/PackSize`, 2026-12-22, an EV6 owner's report: 43.3 kWh shown, 35.4 on OBD): `BMS_EVENERGYCAPA`
  is the size when new (77.4 whatever the wear). Every kWh uses `Snapshot.capacityKwh`: the owner's own size
  (`packOwn`, Settings > Rates and battery), else new x the car's battery health (`HS_BMS_SOH`, the telematics CAN
  service's `getXEV_Bms_GDS_SOH`, whole %, only while on, the last kept in `packHealth`; 0 on a 2022 EV6, Battery
  Watchdog #31), else new. Logged sessions keep their kWh; Smart charging's learned speed is worked out from the
  level's rise at the size now, so a new size doesn't make it start late.
  A car that gives no size: the maker's (`CarKind`), else 77.4 kWh, and then Settings > Rates and battery says so in amber (`PackSize.from`; Nick, 2027-01-01). Every real log so far with a size says 77.4; a 58 kWh car should read 29000: wanted, one owner's log.
- Battery size by the owner's drives (`core/PackMeasure`, 0.2.3; Nick, 2026-12-28, after an owner's 76 kWh here and 69.5 in Car Scanner): the car's own energy total over the level's drop, from one step of the total
  (whole kWh) to a later one, only between 80 and 20 % (each percent holds more near the top: owners' logs gave 84-86 kWh from 98 and 90 % down to 77 and 80, 73-76 from 77 to 50, 70 +-3.5 from 44 to 34 on a car at 95 % health), stretches of
  4 % or more, a figure from 30 % driven, looking back over 150 %. Settings > Rates and battery, "By your drives": only shown, nothing uses it. `pack.csv` (exported): from and to %, kWh, battery temperature, health; no time or place, keep it so.
  These logs fit the size when new x health; Car Scanner's "Remaining Energy" at 100 % (the battery's own estimate, about 73 kWh on new 77.4 kWh packs by owners' posts) comes out lower, not known why. Compare more owners' `pack.csv` with their Remaining Energy
  before using either. Test: `CoreTest.packMeasure`.
- Charging losses (`core/Wall`, 2026-12-23): AC sessions cost what came from the wall (`Session.wallKwh`, CSV column 17), `kwh`
  stays what the battery gained. Measured by adding up the car's AC power (`OBC_ACPWRDIS`) between two steps of the level at least
  5 points apart, with no reading missing for over a minute; kept per session as kWh for a full battery (`wallFull`, column 18, so a changed pack
  size doesn't spoil it). Not measured (a short charge, or one while the head unit was off): the middle of the last eight, else 1.15 (two owners'
  charges in our logs: 84 and 87 % reached the battery; Ioniq5_CAN's 95 % is the converter alone). DC, and "away" faster than 12 kW: nothing added.
  Sessions from before 0.1.2 keep their cost. The price per kWh shown is per kWh paid for (`Session.each`), so it's the rate typed in: it was per kWh that reached the battery, $0.13 for an owner's $0.11 (2026-12-31).
- Battery level as a whole percent: `core/Level` (Jacob, 2026-12-27: 64 % here, 63 in the car). The car sends half percents and its screens and ccNC drop the half; never `Math.round` a level (the phone page and the server too). Logs, the status JSON and Home Assistant keep the half.
- Car color (0.2.2; Nick, 2026-12-27; Settings > Changing settings > Car color, `carColor`, in backups): `core/CarPaint` puts one of ten colours on the grey picture where its mask
  (`app/assets/paint*.png`, from `tools/car_masks.py`: run it for a new car picture) says there's paint, once per change (`DashView.painted`). Each car has its maker's paints by name
  (Nick, 2026-12-28): Ioniq 5 and EV6 of 2022-2024, Ioniq 6 of 2023-2025. No maker publishes screen values: matched by eye, in daylight; `paint` dims them (`DAY`) and takes the bright spots off a
  matte one. Correct one when an owner says it's off (Digital Teal is Nick's own car: bluer, 2026-12-28). Ids never change. `DashView.stage`: the page a little lighter behind a dark car (darker behind a light one on a light theme), as much as the paint needs: broad and even. A glow close around the car and a line on its outline were tried, and Nick didn't like them. A new picture: grey, its paint clearly brighter than glass and trim. Preview `26-*`. Seen on Nick's car (beta.310, 2026-12-28).
- Energy added while charging (`core/Added`, `Session.shown`; Nick, 2026-12-26): the level's half percents are some 4 min apart at 7 kW, so between them the power (AC less the usual losses) is added up,
  kept within the level's figure and one step above it. Only shown (dash, phone page, server, Home Assistant): the log and cost use `kwh`. Test: `CoreTest.added`.
- Energy page (`DashView.energy`, page 4, second on the rail; owner's call, 2026-12-24: its own page, not on the Charging page): the battery with a
  ribbon to each of the four, as thick as its share (regen runs back in green), this drive's totals with mi/kWh next to the usual (`Sessions.recent`, last 300 mi), a trend line per reading on its own scale, and the last 10 minutes net, with average and peak (quarter-minute averages by the clock, `Power.points`, so a short burst reads lower; counted back from now at first, which redrew the past every few seconds, seen on a car 2026-12-24). Look after a reference the owner sent (2026-12-24): darker glass cards (`glass`), a teal-to-lime line (`GLOW`), a fine grid, a gauge with a marker
  (`core/Power`, in memory). Colours (`USE`) checked for colour blindness with their names beside. Paths are made once per reading, not per frame.
  This drive's totals are the car's own (`Snapshot.driveWh`): they restart with each drive; the distance is only known when Kilowatch saw the drive start. Otherwise the page says so (`Drives.joined`, 0.2.2; an owner's photo, 2026-12-27). The readings:
  drivetrain, climate, electronics and battery care, as the car's own Electricity use screen (`HKMC_TAppEV3`, the method that fills
  `ElectricPowerData`): `MCU_MG1/MG2PWRAVNKWVAL` signed 10-bit kW (minus regen), `DATC_CLMTPWRCNSMPTN_W` and `DATC_BATTERYCOMPPWRCON_W` 20 W steps,
  `PWR_OTHER_ECU` 10 W, `XEV_BATHEATPWRMONCON_W` 100 W. Only for data generation 2 on (`HEV_CANDB_GEN` = `getCanDBGenerationInfo`); older cars use other
  readings. Climate checked against the car's own counter in four logs; until 0.1.3 it was read as 100 W steps (five times too high) and the
  battery heater as watts. The motors' totals (`MCU_MG*MOTPOWER_WH`) are net of regen (an owner's log, 2026-12-27: 7.5 kWh, against 8.0 by the live power with its minus and 9.3 without).
- #71 (an Ioniq 6, 0.1.3; fixed for 0.2.0): each motor's total can stay at 32,767 Wh instead of coming round: `Drives.topped` adds up that motor's live power from there. Checked with his log (0.1.3, 2026-12-28): over two drives of 95 km the live power added up to within 1 % of the motors' own totals; one of them made three times as big, so that it stops at the top, came out 1.5 % high. The stuck drives themselves weren't in the log. The two he logged before (35 kWh for 83 and 76 % of the battery) stay wrong in his drive log.
  V2L: its time and range estimates are filled in with V2L off there; V2L is charging status `VCMS_CHGALARM_STA` 9 (11 V2G), what the car's EV app starts a V2L log entry on; in his log it's 0, 2, 8, 12 or 13, never 9, and no reading is V2L now.
- Losses (0.2.1; an owner's 4.3 mi/kWh that was 3.9, 2026-12-27): the four parts miss about a tenth of what leaves the battery (his log: the four at 90.4 to 90.9 % of the car's
  own total at nine points in a row; the level agreed: 11 % of a 73.5 kWh pack, 8.1 kWh, against 8.0). The total is `XEV_BATPWRSUM_KWH` (`Snapshot.batteryWh`): tenths of a kWh but in
  whole kWh, cut off, and back at 0 as soon as READY goes off, before the others. So `Drives.losses` grows a fifth part (`Power.LOSSES`, `wh[4]`, CSV 18) with the four and holds the sum to
  that whole kWh: exact at each step, right again after a restart. A total that doesn't fit the four (`fits`) isn't used for that drive. Older drives, and cars without it: `guess`, a share of
  the four (`LOST` 10.5 %, or the owner's own from 15 kWh of measured drives, `learn`), written empty and shown with "≈". Everything that adds up a drive must take all five; power now has four.
  One car, one drive so far. A pass over every calculated figure followed (0.2.1): `ELECTRIC_DTE` reads 0 for a moment as the car goes on or off (no reading above 5 %); a temperature is rounded once, in the unit shown (`Format.temp`); every drive goes to the server once more (`cloudLosses`). -40 outside is no reading (the same car gave nothing else); it would have warmed and defrosted every morning. Test: `CoreTest.batteryTotal`.
- Energy page's layout (0.2.2; Nick, 2026-12-28; `notes/energy-page.md`): this drive's mi/kWh is the big number (from 2 mi, `Ride.ENOUGH_KM`, also in ccNC's widget; before, the kWh it used), units are in the table's headings, a part with nothing now and all
  drive is grey. The chart: blue over its line, green under it, no gradient along it. A tap anywhere on it goes from the last 10 minutes to this drive (kW over its time) to its mi/kWh
  (over its distance, dotted: the usual), kept in `energyView`; beside each part's name its own last 10 minutes on its own scale (`trends`; back on 2026-12-28, Nick missed them); the last two from `core/Ride`, in memory. Range is the car's own; ours only as a warning (`Ride.atRate`: under 90 % of the
  car's at the rate of the last 24 km). Older notes on this page's `GLOW` line and right card mean the look before. Preview `16j`-`16m`; test `CoreTest.ride`. The efficiency chart's top moves in steps (`Power.top`) and its dotted line is on whole pixels: it shimmered (an owner, 2026-12-30).
  What it uses now is "Total power" and the drivetrain keeps its name; what comes back is a minus and green (JustinTimeCuber's #88, 2026-12-29; it was "Going back in" and "Regen"): `Format.signed`, never "-0.0".
- An owner's feedback on that page (2027-01-01; not on a car): all of it has no tenths while the motors, which come in whole kW, take part (`Power.decimals`, ccNC's widget too). Thin lines at round numbers on the three charts (`Power.grid`, `DashView.grid`, 30 px apart at least), no numbers
  along the time: the title says it, and ccNC leaves no room. The peak is the highest single reading (`Power.peak`, `Ride.peak`), not the line's, which averages a quarter minute or more; so it has no dot on the line.
- What a charge away from the places is logged under (`Plans.inUse`, `lastPlan`): the last preset or place chosen while the car still has its settings, else the preset that fits, else nothing. It was only noted when something was sent, so limits changed in the car's menu left it at the old one. Test `SmartSim.inUse`.
- Energy page's motion (`core/Glide`, 0.2.2; Nick, 2026-12-28): a new reading's ribbons, battery colour and chart (scale and newest point) glide there in 0.7 s,
  never past it, done before the next reading. The ribbons' thickness glides with its sign (`flows`), not the kW: that would swell the other three on the way through
  nothing. Numbers and words are never animated (he tried it: distracting). Their paths are made per frame only while something moves. At once when the page
  was away for 3 s, and in the preview's still pictures (`animations`). Preview `16i*`. Smooth on Nick's car (2026-12-28).
- Drive log (`core/Drives`, 2026-12-24; History > Drives, a drive's page, `drives.csv`, exported): from the car's own totals, which restart each time it's
  switched on. The open drive is in `drive.csv` every 20 s; after a restart it goes on while the totals and the odometer only went up, else it's logged as it
  was. Logged 60 s after READY goes off (or at the next reading), from 0.5 km. Set off before the head unit was up: the start is where the last drive ended,
  if that fits; joined in the middle otherwise: not logged. Cost: the average of the last charges up to a full battery. "Usual" is the last 300 mi of drives
  (at least 30 km); `why` names the parts that differ most. Climate on the Energy page (`climateKm`): what it used this drive, as the distance that energy usually drives; until 0.2.1 it ran the drive on to an empty battery (419 km after 5 km in town). Test: `CoreTest.drives` (cut off at any point). Only place names, never a position. Each motor's Wh is sixteen bits with a sign: past 32.8 kWh in one go it reads as minus, put right by `Drives.whole` (2026-12-24 review).
- Energy recovered (0.2.0; owner, 2026-12-25): `MCU_MG1/MG2GENPOWER_WH`, each motor's own count of what braking gave back (`Snapshot.regenWh`, `Drive.regen`, CSV 15; 16 what the count
  read at the start, if a car doesn't start it again). A drive's Energy view (`recovered`: the motors' use as a bar, the green end came back, white mark the usual) and the Energy page's
  This drive card. The motors' totals are taken as net of it, as the car's EV app does on generation 2 cars (`a/f.cu`: signed, nothing subtracted; generation 1 subtracts): TO CHECK with a
  signals.csv from a drive, both are logged (net + regen should be the sum of the positive `MCU_MG*PWRAVNKWVAL`). 0 all drive: not filled, not shown.
- Driving style (`core/Style`, 0.2.0; owner, 2026-12-25; a drive's Driving view): the car's speed (`ChargePort.speed`, the system service's `getVehicleSpeed`, a plain getter, taken as whole
  km/h: TO CHECK) once a second on its own thread (`Monitor.speed`) while READY and the drive log is on. Only sums are kept (CSV 17): never a speed, a top speed or a position, never
  in signals.csv; keep it so. Air (v2) and speeding up (rises of 5 km/h or more, a third lost) are worked out in Wh/km for a car of this size and compared with the owner's own usual on the same trip,
  else all driving; with the measured climate, what's left (wind, hills, cold, load) is "Everything else", with electronics and battery care, so the parts add up to the drive's total. Drawn as steps from the usual to this drive (`steps`, kWh; it was five bars round a middle, which left the adding up to the reader). "Your driving" only against
  the same trip, else "Speed and stops", as other roads aren't driving style. Shown only when the distance by speed is 75-115 % of the odometer (`Style.known`; 62 % would mean mph). Test: `CoreTest.style`.
- Backups (0.2.0; owner, 2026-12-25; Settings > Backup): `core/Backup` (one zip: sessions.csv, trips.csv, drives.csv, the charge graphs, settings), `Backups` (USB, server, restore).
  Settings go in by an allow list (`KEEP`): a new setting that should come back must be added there; never a password, PIN, token, or anything a feature is in the middle of (`smartPrev`, ...). USB: folder
  "Kilowatch backup - private", not the logs' one, as it has the places' positions; the server's copy never has them (`withoutSpots`; on restoring, a place keeps the spot the car has under that
  name). Restoring merges by start time (`merge`: the car's own line wins, overlapping charges are left out), on the main thread; settings only if chosen; it isn't an arrival (`here`). None before the odometer
  is right (`odoKm`). To the server by itself only once a charge or drive is logged (0.2.4): a reset car's empty one was the newest there, the one Restore offers first; Older and Newer on its sheet reach the rest, on USB too (`Backups.step`, each fetched when looked at; a damaged one is passed over). Server: about daily when `sum` changed (`cloudBackup`, on by default once linked), 14 newest and one a month; drives in batches (`cloudDrivesUpTo`); "Delete drives" deletes them and
  the backups there (`cloudForget`), and takes them out of the ones from before the car was linked again (`forget_in_old_backups`). At most one try an hour until a backup went (`backupNext`). Home Assistant can't hold one (publish only). Tests: `CoreTest.backup`, `tests/test_backup.sh` (the app's own code against a real server).
- Setup page (`setup/`, Nick, 2026-12-30; online since 2027-01-01 at https://zpoon.github.io/gen5w-kilowatch/setup/, GitHub Pages from `main`, so a merge there publishes it; linked from the README with 0.2.4): places with their location, limits, prices, hours, departures, presets and the app's settings filled in on a computer. It opens and makes a
  backup, which "Restore from USB" already reads (0.2.0 on). `setup.js` is the format, kept the same as `core/ChargePlan`, `TimeOfUse`, `Winter`, `Holidays` and `Backup`: change them together (`tests/test_setup.sh`, both
  ways). What it doesn't show goes back as it was, history included; a setting nobody touched isn't written, so the car's stays. The file's name matters (`Backups.fromUsb`: the newest date wins).
  Location: coordinates or a map link typed in (`point`, nothing sent), or a map (Leaflet, in `setup/leaflet`): only once it's opened, tiles and search from OpenStreetMap, under its rules (attribution, a Referer, one search a
  second, no search while typing, nothing prefetched, no personal data: so it asks for a street, not an address). Its Content-Security-Policy refuses everything else: keep it so.
  Versions: never enforced. An app skips what it doesn't know, so new fields only go at the end and an old one never changes its meaning; `kilowatch-backup 2` only for a format an old app can't read. The page writes `needs <version>`
  (`needs()`: a new feature in the format goes there) and says it; since 0.2.3 the app does too (`Backup.newerThan`, the restore sheet). Values out of range are put right in `ChargePlan.sane`.
- The same readings for the phone page, the server and Home Assistant (owner, 2026-12-25): `StatusJson.Extra`, filled by `Remote.extra` (drives and trips cached, `drives`). A new feature with something to show
  goes there, in `Mqtt.SENSORS`, the server's `STATUS_KEYS` and page, `Pages`, and docs/home-assistant.md.
- Support (owner, 2026-12-25): Settings > Help and privacy, a card with codes for ko-fi.com/zpoon and github.com/sponsors/zpoon. Only there, on the owner's tap: no reminders.
- Regular trips (`core/Trips`, 0.2.0; owner, 2026-12-24; History > Trips, a trip's page `trip`, and one line on the Charging page): a route is 3 or more drives between the same two
  named places, about as long (20 % or 1.5 km of the middle distance; others are detours, not counted); usual = the last 10. A drive on one is compared with that trip's others (`Trips.usual`),
  not with all driving. Before leaving (`Trips.next`, parked at a place, not charging): the usual outing from here, from leaving until back, by battery level (not the motors' Wh, whose regen is TO CHECK),
  so parked time and unnamed stops count; weekdays and weekends apart, 3 in 60 days, today's until 90 min past its usual time, then tomorrow's; the figure four of five stayed under. An outing
  with a charge or a missed drive in it isn't used. A renamed place starts a new route. Preview `21*`, `22*`. Not yet on a car.
- Working with ccNC (`docs/integration.md`; owner and ccNC's author agreed, 2026-12-25). Settings changed elsewhere are never undone:
  `core/Handover` + `SmartCharge.handsOff` (our schedule in `smartSched`, `smartSeen` once the car has shown it, `smartHands` once it read
  differently for 10 s: no more planning until unplugged; only what's still ours goes back, and the weekend window doesn't count, as ccNC and the
  car's EV app send it as 0:00); after a stop, a limit changed since stays (`stoppedToAc`/`Dc`). Both schedules read as nothing but zeros while the
  car sleeps or hasn't sent them (two cars' logs): `Handover.unread`, not a schedule until 15 s of that while READY; putting back waits for real ones.
  Preconditioning needs nothing: either app stopping it turns the car's indicator off, which ends the other's.
  `ShareProvider` (`content://com.nemesis.kilowatch.share/status`, `core/Shared`): what we're looking after, tonight, the charge; never a place's name,
  a position, drives or costs; a change in a field's meaning needs a new `API`. `StarKey` also takes FULL_CHARGE and SKIP_TONIGHT, an "on" extra (one way
  only, and it waits up to 7 s for a first reading) and "quiet" (no toast); `StarKey.answer` does each and says how it went, given back to an ordered broadcast (1 done, 0 not, with a sentence). `CHARGE_ENDED`
  (`StarKey.chargeEnded`, from `Monitor.chargeEnded`, also with the pop-up off): `complete`, `short` or `stopped`; never a place. The charge port is a routine step since 2026-12-26 (Nick): `CHARGE_PORT` with `on`, one way only, its own checks (Park; close only unplugged and reading open). Test: `SmartSim.asked`.
  ccNC's extensions (its 2.1.2.1, made for this; `docs/EXTENSIONS.md` there): `CcncOffer` on its SDK file (`app/src/dev/ccnc/sdk`, unchanged: update it from ccNC, don't edit it) gives its Home and
  Quick Control two widgets and its Automation steps, conditions and triggers, all through `StarKey.answer`; ids are saved in owners' routines: never change or reuse one, new choices at the end. Test: `SmartSim.offered`.
  Next, in ccNC's code (its author's call): "Managed by Kilowatch" in its EV app.
  Theme: `core/Skin` maps every colour drawn (`DashView.p`, `sk()` for gradients: a new gradient must use it): surfaces take the theme's hue at the same
  brightness, the accent replaces `CYAN`, colours with a meaning stay. Light themes turn it round (`inLight`); there `map` is for text (7:1) and `fill` for what isn't
  (the accent as it is, other colours 3:1): set `inked` for a fill with text on it, `plain` for what no theme may touch (QR codes, the car's cells).
  On the Charging page the car, battery bar and glow keep Kilowatch's own state colours in every theme (`unthemed`; Nick, 2026-12-26); the theme's accent is for the tabs and controls.
  An accent picked over the theme's own isn't used for now (`CcncLook.CUSTOM_ACCENT`). Little text on that page: say only what the title and numbers don't.
  The look (`CcncLook`; Jacob's request and Nick's, 2026-12-25; on by default, only with ccNC Home installed: its checkbox is only there then, `present`; Nick, 2026-12-30): full screen between ccNC's bars (`CcncBar`, drawn in screen pixels, under a sheet's shade;
  `CcncMedia` is now playing, memory only), its wallpaper, font and icons read on the unit from the installed ccNC Home, never copied here. The full-screen flag is only ever set, in `onCreate`: Hyundai's window code leaves no room for the car's top bar once an app has touched it, clearing included (beta.262 on Nick's car, 2026-12-26: the top 95 px hidden on every page), so another look reopens the activity (`MainActivity.frame`; confirmed on his car, beta.268, 2026-12-27). `DashView.framed`: no rail, the page scaled to fit between
  the bars, cards see-through (`glassy`), on-screen "Back" buttons left out (`wayBack`, which the bar's back and the car's Back use: a new page or sheet needs a "Back"/"Done"/"Cancel" `button`
  or its own `wayBack`). ccNC's font is wider: `squeeze`. The Charging, Energy and Plan pages have layouts of their own there (`roomy`: `chargingCcnc`, `energyCcnc`, `planCcnc`; Nick, 2026-12-26): in the screen's own
  pixels (`native720`), 28 px text, lists on the wallpaper, tiles only for what's tapped, the wallpaper less dimmed. Both looks share them (see Keep it clean). Sheets are drawn at full size there.
  Settings there is as ccNC's own Setup (Nick, 2026-12-26; `settingsCcnc`, from its `Page.java`): the sections' names on the left with a bar at the open one, one scrolling list on the wallpaper (`beginList`/`endList`; rows `item`, `check`,
  `tick`, `segments`, `spin`, `heading`, `note`), the explanation beside it (`guide`); a row's choices open as a list of their own (`menuSub`, `remotePage`; named in the bar by `crumbs`). Scrolling: `scroll`/`fling`; a drag never taps. Preview `24-list-*` shows every list to its end.
  Panels there have no box (`flat`: a thin line between two side by side), tabs are filled (`chip`), rows end in a line. Sheets keep their panel.
  The other pages (History, places, detail pages) are the plain ones at 85 %, with small text drawn larger there (`least`, `grown`: 24 px on the screen or more), so a change to their layout
  is made once; where that needs more room, `least > 0` moves or shortens things. Preview `24-*`, and `KW_LOOK=nebula,day tools/preview/run.sh` draws every screen in those themes with the same checks: run it after any UI change.
  Tests: `CoreTest.handover`/`skin`/`shared`, `SmartSim.elsewhere`. Not yet on a car.
- Detail pages (a drive, a trip, a charge; owner, 2026-12-25: the Energy page's look): glass cards, one big number (`hero`), a verdict in a pill under it (`badge`), a gauge or strip, slim rows
  (`line`), the picture on the right. Good or bad is always against the owner's own usual, never a fixed figure: `tone` (8 % or more: green better, amber worse; `BAD` from 25 %; about usual
  stays plain), and never by colour alone: an arrow (`mark`; beside an efficiency `markEff`, which goes the way that number went) or words. A drive: its trip's other drives, else all driving
  (`usualFor`); a charge's price: the same kind of charging, from 3 of them (`priced`: DC against DC); "Driven before": the same battery-level reckoning, from 30 km; months: the six together.
  A charge's power and battery are two charts over one time axis, not one chart with two scales. Same rules for anything new.
- Drive log privacy (0.2.0; owner, 2026-12-24): Settings > Help and privacy has "Keep a drive log" (`driveLog`, on; off, a drive is only followed in memory: `Drives.keep`) and "Delete
  drives" (two taps; `Drives.forget`, and `files/forget-drives` asks the package's root service, `svc/star-wheel.sh`, to delete it from `keep` and `keep.last` too). Exports get posted in public
  issues: `core/Redact` replaces names of places and presets ("Place 1", the same in every file) and addresses, and `drives.csv` goes along only when asked for, each time. `signals.csv`
  still shows when the car drove (odometer): say so where exports are described. A new file or log line with an owner's own text must go through `Redact` (`Export.NAMED`).
- History's months (Nick, 2027-01-01): a tap on one in the chart puts its totals above (`monthBack`, `month`) and the charge list at its last charge; six months, as far as the chart goes. Preview `6d`.
- Home is the first place, whatever it's called (Nick, 2027-01-01): a house mark on it (`house`), "Your home" in the editor when its name isn't Home, no Delete (the next place became Home unseen), and "Set as home" on the others (`Plans.makeHome`). A list change keeps where the car is (`fenceAt`), so it's no arrival. Test `SmartSim.homePlace`; preview `5u`, `5v`.
- Battery care (History, "Care" next to kWh and efficiency; `core/Care`): per month the hours
  plugged in above 90 % (`careHigh`: 80/85/90, the chip on the chart; worked out again from the logs) and the average level while plugged in, from `trips.csv` and the
  sessions in between (waiting at the plug-in level, charging as a steady rise, then resting at
  the unplug level). Only from when trips.csv started; time unplugged isn't seen.
- Less of the same (0.2.3; Nick, 2026-12-29, the rule at the top): the limits and the current are changed where they're shown (Plan's two rows, the Charging page's Limits row: `changeNow`, the presets' sheet with `NOW`), not
  through a preset or a place. Home has one price: its Cost sheet, which Settings > Rates and battery opens; other AC places without a price go by it (`Plans.homeRate`). A place's off-peak hours can be filled in from the hours in Cost
  (`TimeOfUse.cheapest`; one window for weekdays, one for weekends, as the car has; super off-peak needs no option of its own). "Open at Home" is on or off. Tests: `CoreTest.cheapest`; preview `2n`, `5s`, `5t`.
- Keep it clean (Nick, 2026-12-26: a pass over every screen without ccNC). Charging, Energy, Plan and Settings have one layout for both looks (`charging`, `energy`, `plan`, `settings`), made for the space
  between ccNC's bars; in Kilowatch's own look `lay` puts it beside the rail, and `at`/`low` spread it over the taller page (`roomy` is false there; a charge has one large bar across the screen in both looks, `chargeBar`, flat and simple (Nick: no cells, gloss or glow): from where it started to now to the limit, the % and the range added taking turns in it,
  whose handle can be dragged (`dragLimit`: steps of 1 %, 80 % always marked on the bar, never to or under the level now; the panel on the right follows, `limitPanel`; letting go only asks, "Set to 90%" sends the limit in use once,
  `setLimit`; unanswered for 15 s, another page or the charge over: as it was). While a stop or a resume is under way (`CarWriter.doing`, until read back, about 15 s) the button is off and says so, there, on Plan and on the phone page: a tap then was lost (Nick's car, 2026-12-26; the fix confirmed there 2026-12-27). In the same place (`livePanel`, `ask`): tapped on the kW, the AC speed (`setVCMSCurrent`, sent on the choice; not on DC);
  tapped on Time left, "Finish by" (it was "Ready by", which Smart charging says about departures; `core/ReadyBy`, `CoreTest.readyBy`: a finish time in clock steps, by the stepper or the handle, turned into a limit once, when it's set, not kept to afterwards); and a list opened from a
  row starts with `back`). No boxes on a page, only on what's tapped (`tile`, `button`) and on sheets; panels are parted by a thin line (`flat`), rows end in one (`hair`). The accent only for what's on or picked,
  never for a sentence. A line of explanation only where the title doesn't say it; no hint that something can be tapped. Not too bare either (Nick, the same day): in Kilowatch's own look the Charging page keeps the
  limit by the bar, the range at it, what's in the battery, when the last session was and a line under the button; ccNC's stays shorter. While charging, both looks show the charge's power so
  far under the kW (`powerSoFar`: the log's 30 s samples, read again every 30 s and thinned to 120 points, and the reading on screen; made once a reading, not per frame). Older notes below that name `secSmart`, `switchRow`, rows of the plain look
  or `*Ccnc` methods mean these.
- Simpler screens (owner's call, 2026-12-21; nothing removed): say each thing once, show a part's
  choices only while it's on, and open the rest from a one-line summary (`openRow`). The places editor
  shows limits, current and spot, with off-peak hours, departures (`placeSheet` 1/2) and cost
  (`costEdit`) each in a sheet; "Not saved yet" beside Save while `edit` differs from the saved place.
  Plan: the car's settings in five rows, full charges (once, monthly) together under them. Charging: no
  state label over the car, no repeat of the limit and time in the status card; not charging, the range
  is the big number and the last session is below. The arrival line is "At Home · settings sent" when the car took
  everything (`Monitor.took`), else what it said.
- The Charging page's Last session card (when not charging) opens that session's page (`page` 2,
  `session`); its Back returns to the Charging page (`sessionFromCharging`). Preview `14b`.
- Tester feedback on the Energy page (2026-12-25): its battery is the Charging page's (`cells`, five pairs of 20 % with the last one part filled, one method for both, so also the wave, the next cell coming up and the warming); the lights keep their own place and
  easing speed (`dotAt`, `dotSpeed`), as taking them from the clock made them jump at each reading; two on a ribbon and at half the speed since 0.2.2, and no dot at the end of the small trend lines (Nick, 2026-12-28: five were too busy); drawn every 30 ms. The rail's bolt goes to the Charging page (`go(0)`), and still counts its seven taps. Preview: `smooth` checks the lights,
  the glow and the rail frame by frame.
- Background: the accent glow (`glow`, a layer over the same vignette, eased in and out with the screens, `background`) only on the Charging page (behind the car); other pages the same
  vignette without it, so it doesn't show through their cards. A new screen fades in under the
  page's own background drawn at fading alpha (`bg` with `setAlpha`), so the glow isn't dimmed
  and lit again at every transition (an owner's report, 2026-12-21). It's clipped to right of the rail.
- Layout (`DashView.onDraw`): drawn at 1920x720 and scaled to the view's height. With the car's
  top bar showing the view is shorter, so wider than 1920 at that scale (`lw`); the extra width
  is `E`. The rail keeps its size and the pages use E: Charging moves its right column to the
  right edge and centres the car (`shift`/`unshift`, which also move the tap targets, `hx`);
  History, Settings, Plan (presets and place cards widen), the places editor and a session (the
  graph) stretch: right-aligned items and right-hand columns `+ E`; sheets and the popup centre. A page's shifts are undone after it (`restoreToCount`). The top-bar previews are
  `0-with-top-bar`, `0d-…` and `tb-*`. Seen on a car 2026-12-18: before this, bare strips at both sides.
- Readable text (owner, 2026-12-24: much of it was too small on the head unit): nothing under 24 px at 1920x720, normal text 26, titles 28 and up (ISO 15008's
  character heights at about 75 cm on this 12.3" screen), and at least 7:1 contrast: `TEXT`, `DIM`, `GREY` are all meant to be read, `GREY` only for the least important.
  Text over a glow goes on a dark `plate`. No text in capitals for labels. When something doesn't fit, say it shorter, don't make it smaller. The preview checks every screen
  (`tools/preview/stubs/.../Audit.java`: too small, low contrast, over other text, across a box's edge, off the screen) and prints `AUDIT` lines: there should be none.
- Easy to press (owner, 2026-12-24): the main button on the Charging page is 368 x 100, other targets at least 56 px each way as drawn, and a press counts out to `TOUCH`
  (84 px, about 13 mm) around a small one when nothing else is there; beside a card, the small button wins within 14 px (`find`: a miss just under Edit used to send the preset
  below it). A switch's whole row works; held, a stepper goes on (`repeat`). Lists show 8 rows with Newer/Older, the places list 6 with "More places". The preview checks
  target sizes and overlaps (`Preview.taps`) and tries real taps (`TAP` lines).
- Feel (`DashView`): taps play the system click (`playSoundEffect(CLICK)`, as stock buttons and
  HMG-API's do; the car's touch-sound setting decides), a shade on the target from finger-down,
  a 220 ms slide and fade into a new screen (`screenKey`; a settings section fades the right
  side only), the popup slides in. `animations` is off in the preview. Hardware drawing by
  default (`hwDraw`, Settings > Help switches back to software as a fallback): 4.4's GPU
  renderer drops shadow layers on shapes (text keeps them), so the ring and cell glows are drawn
  as halos there (`glowRect`/`glowArc`; the preview's `-hw` shots show them). Not yet on a car.
- Pixel mode (an easter egg, owner's pick, 2026-12-24; not in What's new, the README or release notes): seven quick taps on the rail's bolt, parked only, turn it on
  or off (`boltTapped`, kept in `pixelMode`). `drawPixels` draws the same screens without text on a bitmap a fifth the size (`BLOCK`), blows it up with hard edges
  (`canvas.scale`, then the bitmap at 0,0 with filtering off: a scaled destination is smoothed on 4.4), then puts the recorded texts on top in VT323 (`word`; OFL),
  never wider than the plain font. Icons too small to survive are drawn by hand (`SPRITE`). So are thin lines (`thin`, `hair`: one block, on the grid) and the "usual" marks (`usualAt`): use those, not a one-pixel `drawRect`. Out of Park the plain look is drawn. Touch targets are the same. The preview's
  `18*` shots; the audit's text size check doesn't apply there. Not yet on a car.
- Pixel racer (an easter egg, owner's pick, 2026-12-24; not in What's new, the README or release notes): in pixel mode, a tap on the car on the Charging page. Four lanes, a finger on
  one steers there (`steer`, on finger-down and while sliding); cones cost battery, electrons give some back, the run ends when it's empty. The battery is 50-100, 2 per kWh of the
  current charge (`Racer.size`). Rules in `core/Racer` (`CoreTest.racer`: 400 seeded runs by a careful driver, never forced into a cone); drawing in `DashView.race`. Only in Park
  or with the car off, on a reading of the last 10 s (`parkedNow`, checked every frame): otherwise it's gone at once. Reads nothing new, sends nothing; only the best distance is
  kept (`racerBest`). Preview `19*`. Not yet on a car.
- Light on the head unit (performance pass, 2026-12-29): `Sessions.history()` is kept in memory (the Energy page asked for it with every frame, and each read parsed the whole log); whoever writes `sessions.csv`
  from outside calls `reload()`, and its sessions are only to be read. `signals.csv` holds whole lines only now and then, in between just what changed (`core/RawLog`, a `+` line; about 5 % of the size on Nick's export, so it
  goes back some twenty times further): make it whole again with `tools/expand_signals.py` before reading it. The star-wheel service looks every 5 s with the shell's own read. Nothing on a page may read a file with every frame. Test: `CoreTest.lighter`.
- `BatteryInfo`: read-only conditioning status from two other stock services: the BCM
  indicator (`getBattCondIndSta`) and the cluster's battery info (lowest cell temperature),
  through a listener registered for one reply at a time (`notes/vehicle-commands.md`). Also the
  temperature unit: the climate service's own °C/°F setting (`getTemperatureUnit`, 1 C, 2 F),
  else the head unit's region (`.USA.` °F), else miles = °F (`Decoder`, `Snapshot.fahrenheit`).
- Time left while preconditioning (an owner, 2026-12-31: 75 min shown at first, it took 46): the first degree takes about twice as long as the rest, so the rate counts from its end, next to what a degree usually takes (`perC`, 2.5 min to begin with, then learned from this car's warm-ups of 5 C or more, `warmPerC`). Test `CoreTest.warmUp`. Not on a car.
- `core/Precondition` + `PrecondControl`: the "Precondition" button on the Charging page
  (not offered while fast charging, nor while AC charging unless the car is READY). Starts the
  car's route conditioning as paytondev's Launchpad does (GPL-3.0 since 2026-12-08, `NOTICE.md`):
  route distance 9, time 18, station (2, 3); distance and time again every 5 s; cancel 2047,
  1023, station (0, 0). Only with the car READY, Battery conditioning on, the indicator off, the
  battery under 21 °C and at 20 % or more, not in utility mode (`VCU_UTILMODUSMSTA` 2; both limits from Ioniq5_CAN's manual, 2026-12-23), and "allow changes" on. Asked again when there's no confirmation in
  2 min (5 on an EV6, `CVEV`): three tries, two on an EV6 (0.2.4; not on a car; `notes/vehicle-commands.md`, "Asking again"). Cancelled on the owner's tap, after the last try, the car stopping, not READY or the setting off. One worker thread,
  in order; `precondOwned` is written before a start, so a restart cancels a left-over request.
- `StarKey` (2026-12-18; charge port 2026-12-21): the ★ key. Pressed again with what it opens in front, Open Kilowatch and Open Energy go back to the screen before (`leave`; Nick, 2027-01-01; not a page back; an "on" extra only opens; not on a car). Three actions (the third, `...action.OPEN`, opens the screen; also `openOnPlug`, off by default: opens on a plug-in seen while the screen is on, without keeping it on until it's touched, `MainActivity.keepOn`; a plug signal missing from the last reading doesn't count):
  `com.nemesis.kilowatch.action.PRECONDITION` (`PrecondControl.toggle` with the latest reading,
  as the button does) and `...action.CHARGE_PORT` (`ChargePort.toggle`: closes while the door reads open and nothing is
  plugged in, opens otherwise, each with its own checks); what happened shows as the car's own toast. With HMG-API, `kilowatch/mod.json`
  `star_key` offers both in ButtonSettings (HMG-API's launcher receiver sends the broadcast).
  Without HMG-API (NEMESIS package), Settings > Keys and pop-ups gives each key Off / Precondition /
  Charge port / Open Kilowatch (the page it was on) / Open Energy (0.2.2; fixed choices rather than a page picker, Nick, 2026-12-27; `...action.OPEN_ENERGY`, a new action goes in the
  manifest, mod.json and the three package scripts too): the head unit's ★ from the app (`StarKey.setHeadUnit`: the mode service's
  `setCustomKey`, no caller check, takes effect at once; the car's own previous action kept in
  `starPrev`); both keys through the mode service since 0.2.2: the wheel's is `setKey(5, action)`, as the car's own page and ccNC do. It saves a copy per driver
  profile (`/oem_data/mode/<n>_persist.sys.key.*`) and goes back to that at every start (`onSystemReady`), so the wheel's key, until then only a property set as root, was None after a restart; a press
  then opened the car's button settings, and that page sets both keys to None when it doesn't know their action (an Ioniq 6 owner in Canada, 2026-12-27). A held key sends None whatever it's set to, which opened
  the page too: `StarKey.Held` takes it (ordered, priority 900) and opens our keys page, or does what was chosen for a long press (`headHold`/`wheelHold`, ours alone, so it works whatever a press does and with HMG-API; `EXTRA_RUNNING_STATE` 2 is a hold, 1 a press; Nick, 2026-12-27). `StarKey.keep` saves keys set the old way, at each start of the service; preun.sh/post.sh also change the saved
  copies (`star.files`). Confirmed on Nick's car (beta.310, 2026-12-28): press and hold each do their own, and both stay after a restart. Fallback without `setKey`: `StarKey.setWheelAsRoot` writes `files/star-wheel` ("on|port|open|off <time>"), and the
  package's root service `package/svc/star-wheel.sh` applies each new request once (the car's
  own previous action in `star-wheel.prev`, last request in `star-wheel.seen`, state folder), so a
  key changed later in the car's settings stays. preun.sh puts a key that points at either
  action back to None and notes the action (`star.head`/`star.wheel` in the state folder; an
  empty note from before the charge port means Precondition), so an update's post.sh points it
  back. Test: `tests/test_star.sh`. The Star keys page changes each key on its own thread (`StarKey.change`, no shared lock: #36, where 15-second waits of the wheel's setter for a root service that never answered held a class lock both setters shared, so taps did nothing); the choice shows at once, then how it ended (`headSaid`/`wheelSaid`) or that it isn't going through (6 s head unit, 20 s wheel). As the HMG-API mod (`StarKey.asMod`: `hmgapid whoami` answers `kilowatch`; not just HMG-API being there, as the NEMESIS package can run beside it) both keys' short press is set in the car's button settings only (0.2.3): HMG-API keeps and cleans up just its own names, `hmgapi.star.kilowatch.<mod.json id>`. A key still on our own action (0.2.2 offered that for the head unit's) is handed over under that name at the next start (`StarKey.save`; `Mod.IDS` = mod.json's `star_key` ids, tested); nothing is saved until whoami has answered. Not yet on a car. The head unit's key set from the app and the charge port action are confirmed on a car (#36).
- `ChargePort` (2026-12-21): the charge port button under the car on the Charging page,
  shown only in Park (`MICOM_GEAR_P`, the system service's `getGearPStatus`) and not plugged in:
  Open, or Close while the door reads open (`Snapshot.portDoor`; out of Park an amber "Charge port open" instead).
  `requestChargeLockDoor(false)` opens, `(true)` closes (the car's telematics app's remote "lock", reviewed in
  `notes/vehicle-commands.md`; close also needs unplugged and the door reading open), as
  eclipseempire's hkmc-chargeport-button (MIT, `NOTICE.md`; confirmed on a US Ioniq 5 260507);
  the door's status from a body-control listener (`onCDMChanged`) into the raw signals
  (`BCM_CDM_TYPE`/`STATE`/`WARN`). First seen on an owner's car (#36, 2026-12-21: the button and the head unit's ★ both opened the door): `BCM_CDM_STATE` 2 -> 1 about 2 s after the open request, warning 1; a request while it reads 1 changes nothing. So 2 closed, 1 open, as the car's telematics app reads it (`EV_RemoteControlChargeDoorMgr`: 2 LOCK, 1 UNLOCK; a command took when the state reached its target with warning 1).
- `CarReply` (0.1.3): every listener given to a car service must answer all calls through it, the ignored ones too. Some have an
  `out` array (`IBCMListener.onDigitalKeyDataChanged`, `onModemInfoChanged`); a reply without one threw inside system_server and
  restarted the head unit. In 0.1.0-0.1.2. Test: `tests/test_listener.sh`.
- `core/FullCharge` + `FullChargeControl`: "100% once" (Plan page button: both limits to 100 %
  until the battery reads 100 %, then the saved limits go back) and "Full charge once a month"
  (Plan page switch, off by default; the owner's manual recommends 100 % once a month, on AC:
  AC limit only, due 30 days after the last full charge, seeded from session history). Only
  `setTargetSOC`, only with "allow changes" on; state in settings (`fullCharge`). A limit changed
  by hand after the car took 100 % ends it (left as set); a place sent on arrival keeps the 100 %
  (`keep`) and becomes the limit to go back to; a remote stop isn't a cancel.
- Timed climate is on hold (owner's call, 2026-12-23), not in 0.1.2: branch `timed-climate` (PR #50), where it stands in its
  `notes/climate-wake-carryover.md`. A car asleep reads 0 on every signal (`Snapshot.asleep`): nothing is logged, compared or sent then.
- `Awake`: `power.log` only (always, exported): service starts with uptime, screen off/on, gaps with time asleep. The
  "Stay awake while charging" test (a wake lock and a 5-minute alarm, 2026-12-09) was taken out in 0.1.2 (owner, 2026-12-23): short
  wakes by the MICOM's timer (Nightshift, on hold) should do for reports over Wi-Fi and be easier on the 12 V battery. Not known
  yet: whether Wi-Fi comes up on such a wake, and whether it can wake again and again. Without it, the unit woke itself every
  30 min for ~2 h after switch-off, then stayed down (Dec 8 logs).
- DC limits are 100 % in every preset and place Kilowatch comes with, except Battery care (80 %): idle fees (owner, 2026-12-23).
- `core/Geofence` (spots, arrival with an exit margin, left also by the odometer when there's no GPS (`odometer`, `fenceKm`; 0.1.3; the last position is then not used again until a new one comes), and an open session takes its place and price once known, `Sessions.moveTo`; "Anywhere else" on plug-in), `Cloud`
  (link with a code, status every 60 s / 20 s charging, sessions, queued stop/resume; TLS 1.2
  switched on and ISRG roots bundled for Android 4.4).
- `server/kilowatch_cloud.py`: Python standard library only (sqlite, scrypt); `KW_MODE=self`
  (one owner, no billing) or `hosted` (sign-up, Lemon Squeezy webhook); `Dockerfile`,
  `fly.toml`, `docker-compose.yml`; tests `python3 -I server/test_cloud.py`. Guides for owners:
  `server/README.md` and `docs/home-assistant.md`; keep them, the server's page and the app's menu
  names in step. The head unit's TLS offers only older ciphers (CBC), so a proxy with modern
  defaults (Caddy) refuses it: the guide's Caddyfile adds two (checked off-car with openssl).
  `HomeAssistant` sends nothing before the first reading (it replaced the kept values with
  "unknown", and miles read as km) and connects again when its settings change.
- The server's safety (0.2.3; Nick, 2026-12-30, as people began to use it; test class `Safe`): tries are counted by address, never by a header a visitor can make up: `X-Forwarded-For`'s last entry, only from a peer at a home address (`Handler.ip`), and
  `TRIES_PEER` for all through one proxy; `Fly-Client-IP` only when hosted (until 0.2.3 anyone could send it and guess on). The owner account is only made from home (`at_home`). What a car sends goes through `plain`; anything new in the page through `e`, `fmt` or `number`.
  The page runs one script (`SCRIPT`, by its hash in `CSP`): no `on...=` attributes, no second script. The link code isn't in the address. Passwords: scrypt with p=5, older ones stored again at the next sign-in. Not done: a second factor, an encrypted database.
- Keep the checks quick (Nick, 2026-12-26: a build had grown to 8 min): the Smart charging test shortens the car's read-back wait (`CarWriter.readBack`, 4 s on the car) and `settle()` waits for our threads, not a fixed time;
  frames nobody looks at are worked out, not painted (`Preview.draw`, `Canvas.dry`); pictures are saved beside the drawing, so never draw on an image after `save`.
- A build keeps some 40 screens for 14 days (Nick, 2026-12-28: it was 1,000 pictures, 308 MB): the main ones (`Preview.SAVE`) and any that failed a check; all are still drawn and checked. A new page's main picture goes on that list; `KW_SAVE=all`, or a run outside GitHub, saves every one. An AUDIT line fails the build since then; GitHub's machine needs Roboto for that (it had none, and 101 checks failed there unseen).
- `tools/preview/run.sh`: draws every screen off-car to PNGs (Java2D stand-ins for
  android.graphics in `tools/preview/stubs`); look at them after any UI change.
  README images: `KW_HW=1 KW_ANIM=1 tools/preview/run.sh`, then copy into `docs/mockups/`
  (charging <- 1-charging, fast-charging <- 11, conditioning(.png/.gif) <- 12 and the animation,
  plan <- 2b, places <- 5b, history <- 6b, while-off <- 10, smart-charging <- 8b3, smart-waiting <- 1d,
  charge-port <- 14b-charge-port-open, tonight <- 1e,
  care <- 6c, ccnc <- look-nebula-1 with `KW_LOOK=nebula`, energy <- 16, drives <- 17, drive <- 22d, driving <- 22h, backup <- 23b, trips <- 22f, session <- 7, settings-home-assistant <- 8e2, settings-server <- 8e3; remote-page.png is the phone page; `docs/smart-charging-icon.png` from its SVG, 128 px).
- Smart charging mark: `docs/assets/smart-charging-icon.svg` (a crescent moon holding the bolt, a green sparkle), drawn in the app from the same geometry by `DashView.smartMark` (beside the title while a plan waits, the Tonight sheet, Settings > Smart charging).
- Icons: `tools/make_icons.sh` from `docs/assets/kilowatch-icon.svg` (app, NEMESIS
  `favicon.png`) and `kilowatch-glyph.svg` (HMG-API tiles, through HMG-API's `mkicon.sh`).
- Package updates: NEMESIS (1.17.3, `pkg.c`) updates a package by running the old one's
  preuninstall, then `pm uninstall` of its app (deleting the app's data), then installing the
  new one. So `package/scripts/preun.sh` copies the app's `files/` and `shared_prefs/` to
  `/data/nemesis/state/kilowatch/keep` and `post.sh` puts them back (owner from the data
  folder; never over a history the app has; its settings alone don't count, as an update installed while Android starts
  lets the new app write them first, which lost the owner's data on 2026-12-22; checked, 3 tries, one copy left in `keep.last`).
  `tools/rescue-stick` puts a copy left behind back from USB. Tests: `tests/test_keep.sh`, `tests/test_rescue.sh`. Works from the first version
  with preun.sh onward (test13): updating from an older one still loses the data. HMG-API mod
  updates use `pm install -r` and keep it anyway.
- Build: `tools/build_apk.sh` (d8 crashes on JDK 21 with inner classes: it uses JDK 17),
  `tools/make_package.sh`, `tools/make_hmgapi_mod.sh`. Keys: `~/hmg-private/keys`
  (`kilowatch.jks` for the APK, `kilowatch-mod.key` for the mod), CI secrets
  `KWT_KEYSTORE_B64`, `HMGAPI_MOD_KEY`.

- Kia Niro EV (branch `niro-ev`; Nick, 2027-01-01; an owner's log, the changes not yet on a car; `core/CarKind`). Same EV, body and telematics services as an Ioniq 5 on 260903 (code compared), limits set and read back there. But its data is of an
  older generation (`HEV_CANDB_GEN` 0): no battery size (the maker's, 64.8 or 64 kWh), no range (worked out from the one at the limit), no AC power (255; `core/AcRate`, from the steps of the level), and motors, climate and totals where the car's EV app
  reads them for generations under 2 (`Decoder.olderEnergy`: `MOTER_PWR_AVN`, `PWR_E_COMPRESSOR`, number 10 of `getLastEconomicChargeTime`, `getDrivingHistory`, `getCO2Rdc`; TO CHECK with its next log). Never for an E-GMP car. AC current: unread there; the car's app sends it
  another way (`setOBCCurrent`), which needs its own review. Charge port: asked twice, no door status; whether it opened isn't known. A car without a picture of its own gets a plain one (`car_top_plain.png`, `tools/plain_car.py`), no paints. The Niro has Nick's licensed one since 2027-01-01 (`car_top_niro.png`, roof made dark as the EV6's; it's the 2019 to 2022 shape, shown for all), its cable to the flap in the grille. Tests: `CoreTest.olderCar`; preview `25-niro-*`, `25-plain-*`.

## Open

- Calibrate the decoder from real logs. Done for driving and Level 2 AC (Ioniq 5 US 260903,
  2026-12-07: plug `STD_CHA`, charging `CHG_STS`, AC power `OBC_ACPWRDIS` 0.1 kW; `VCMS_V2LMODE`,
  `CHARGE_STATE` and the inlet types don't change). DC and V2L run on guesses (the owner has
  no DC charger nearby and doesn't use V2L); parked with climate still needed.
- Setters on the car: `setTargetSOC` works, also while AC charging (2026-12-08: read back
  80/80, then the owner's 80 -> 100 % mid-charge took). `setVCMSCurrent` works mid-charge (2026-12-26, beta.267: 60 % took 6.6 to 3.9 kW, as the car's EV app does); `setOBCCurrent` did nothing. Uneven limits (87 %) stick (2026-12-27). Still open: the
  10-minute minute fields, and what the off-peak mode (`CR_EV_ChgCtrMode`) values mean (kept as
  read until then). The climate temperature is decoded (2-36, see Smart charging), not yet seen on a car.
- On the car: does the head unit's Android 4.4 reach a self-hosted server (HTTP on the LAN,
  or HTTPS through the bundled roots). The nav GPS does reach `LocationManager.GPS_PROVIDER`
  (2026-12-08: the geofence had a fix on plug-in). That plug-in sent the untouched default
  "Anywhere else" (80/80) at home over the owner's 100 %: it now needs another place with a
  spot and a fix clearly outside every spot.
- Cost of a charge (2026-12-29, Nick; after 0.2.3; not yet on a car): `core/CostAsk` asks once per charge, in Park, only when a position says the car is clearly away from every spot and Home has one;
  `core/Chargers` remembers a price per kWh (AC and DC apart, 150 m) and fills it in next time, a total is for that charge only (`Session.total`, CSV 21). A price an hour (`Session.hourly`, CSV 22; Nick, 2026-12-29) counts from the start to the last time it charged, not the time plugged in after that, and is remembered like one per kWh. `Sessions.price` prices a running or a logged charge
  (a charge's page, Change cost) and has the server take it again. "Don't ask again" is `costAsk`. Tests: `CoreTest.chargeCost`, `SmartSim.cost`; preview `27-*`. The sheet (`paidSheet`): the charge on the left, the price on the right with - and + (1 cent, held goes on), a tap on it types; nothing is set before Save. While such a charge runs, a button under the car says "Price saved · $0.56/kWh" (or the bill, or "Add the price here" after "Not now") and opens the sheet again (`ChargeCost.here`, `says`); a price changed there is the one filled in next time.
- Odometer (`ODOMETER`): tenths of a km whatever the car shows (2026-12-18: the car's EV app
  converts its distances to miles only for display, `utils.j.b(F, 2)` × 0.6214; an owner's
  report had it nearly double, as it had been read in the shown unit). Sessions logged before
  on a car showing miles are corrected once (`Monitor.fixOdometer`, `Sessions.scaleOdometer`,
  flag `odoKm`; waits until `TRIP_UNIT` is read). Kept per session (`Session.odoKm`, CSV column 15); History
  shows mi/kWh (kWh/100 km) between charges over about the last 300 mi, the session page the
  drive before that charge (`Sessions.between`/`recent`: odometer distance, level drop × pack size,
  so climate and parked use count too; implausible stretches, e.g. after a missed charge, are left out).
  History's six-month chart switches between kWh and efficiency (`Sessions.monthly`), with the
  outside temperature at plug-in (`Session.outC`, CSV column 16) under each month. The outside
  temperature comes from the climate service's status (`BatteryInfo`: one registered
  `IDATCListener`, `onDatcStatus`, `DatcStatus.getAmbientTempC`/`F`; read-only), not yet seen on a car.
- DC power (2026-12-21, first owner report from a fast charger: no kW shown): the EV service
  has no live DC power reading (`VCRM_QCKCHRGPWR_CUSTOM`, once taken for one, didn't follow a real
  charge; the car's own EV app shows none either; `VCMS_PWRDIS` is its cumulative discharge).
  `core/DcRate` estimates it from the level's rise (least squares over 3 min, at least 1 min and
  1 %, × pack size; `Snapshot.powerEstimated`, card label "Charging · estimated"). Found in the
  firmware since (`notes/dc-charging.md`): the telematics CAN service (`tm_hscan_service`) has the
  charger power the car's telematics app reports live (`ChargeInfo`, read only; `Decoder.dcPower`
  uses it first), and the body control service a derating flag ("power held back by the car").
  An owner's photo (a US 2023 Ioniq 5 SEL, 2026-12-30): 234 kW at 34 %, 77 °F, without "Estimated", so read from the car, in kW, by the app. Which of the two readings, and against the charger's own screen: not known yet. The battery's own current and voltage may be in its diagnosis answers (the DC log stick). Range added (range now
  minus at plug-in, `Session.range0/range1`, in memory only) is shown with the energy added.
- Lifetime AC/DC charge counts (a user's question, 2026-12-26): in the battery controller, `22 01 11`; no stock service has them and the car doesn't ask for them. Review in `notes/charge-counts.md`, the wider picture and next steps in `notes/diagnostic-reads-carryover.md`; asking ourselves isn't approved.
- Long-term goal (Nick, 2026-12-27): suggestions from the owner's own history, `notes/suggestions.md`. Two rules come first: never leave the owner short of charge, never cost them more; unsure means
  saying nothing. Milestones there; nothing is shown before the replay and the silent run.
- Seasonal prices (`core/Winter`, `ChargePlan.winter`; Nick, 2026-12-27; built 2026-12-29 after #93; not yet on a car): a place's own `rate` and `tou` are summer's, `winter` holds winter's and the first day of each (steps:
  the 1st and the 16th), saved as a 13th field only while on. `ChargePlan.pricedAt(time)` is the place with that day's prices, to show or go by, never to save. `Sessions.takePrices` picks them when a charge starts and again when a running
  one crosses midnight into the other season (`Session.season`; 0: one set, or the owner gave the price, which stays); one found afterwards goes by the season most of it was in. Logged charges are never priced again.
  The cost sheet's tabs: Summer, Winter, Dates (`costTab`, `costDates`). "Same all year" keeps the prices in use now. Not in it: tiers (by the house's use, which the car can't know). Tests: `CoreTest.seasons`; preview `5k-cost-dates` to `5n-place-seasons`.
  Holidays (`core/Holidays`, `TimeOfUse.holidays`, bits kept with the first window; #93): the ticked ones, of a US or a Canadian list, go by Sunday's hours, the same set in both seasons (`setHolidays`). US: one on a Sunday counts on the Monday. Canada, as the Ontario Energy Board: one on a weekend counts on the next weekday that isn't a holiday
  (tested against its lists). A Canadian head unit starts with that list and Ontario's dates, May 1 and November 1. Test `CoreTest.holidays`; preview `5o`-`5q`.
- Planned (owner, 2026-12-23; first meant for 0.1.3, which became a crash fix): stop and resume a charge from Home Assistant, `notes/home-assistant-stop.md`.
- HMG-API side: named readings for charging (power, time left, limits, inlet, V2L) in
  HMG-API core, then reviewed commands; the mod reads the EV service directly until then.
