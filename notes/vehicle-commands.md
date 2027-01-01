# Vehicle commands: one review per setter

Kilowatch calls five of the car's own EV-service setters, nothing else (`Signals.SETTERS`;
`HevSource.set` refuses any other name). They are what the car's charge-settings screens
use. All of them need **Let Kilowatch change charge settings** on (Settings > Changing
settings; on by default since 2026-12-18, the owner can switch it off); each is sent when the owner taps it, logged to
`commands.log` (in the USB export) and read back from the car four seconds later.

Read from the stock framework of the reference car (Ioniq 5 US 260903):
`automotive.odex` (`com.hkmc.hev.HEVManager`, `IHEVService`) and `automotive-service.odex`
(`com.hkmc.micom.HEVService`), deodexed with `baksmali x -a 18` against the car's own
framework. Since 2026-12-08 also from the car's EV settings app (`HKMC_TAppEV3.odex`,
same firmware, deodexed the same way): its `a/a/c.i(int, int)` is the one place it calls the
setters, one case per setting id (`data/a/g`: `INT.BATTERY_CONDITIONING[43]`, ...), so the
values the car's own screens send can be read there. None of the service methods check the
caller's permission.

How the service sends: `sendPacket(-0x78, 0xc, <id>, bytes)` to `micomd`, which passes it
to the MICOM, which puts it on CAN. Kilowatch sends no CAN frames of its own.

## setTargetSOC(int ac, int dc)

- Service: logs, then `setTargetSOCext(ac, dc, 0xff, 0xff)` (0xff = leave the GPS-schedule
  limit and the winter-mode bits as they are). Packet `0xc18`, 7 bytes: winter (2 bits),
  ac, dc, gps, each value written as one byte, unchanged.
- Units: the same as what the car reports in `TARGET_SOC_SLOW`/`TARGET_SOC_QUICK`, which
  the service also copies byte for byte: 0.5 % steps (200 = 100 %, seen on the car).
- The car's EV app sets one limit at a time with `setTargetSOCext(ac, 0xff, 0xff, 0xff)` /
  `(0xff, dc, 0xff, 0xff)` (value `round(pct / 0.5)`), and winter mode on its own with
  `(0xff, 0xff, 0xff, mode)`. Same packet; sending both as read is equivalent.
- Kilowatch (since 0.2.0): only the limit that changes, `pct * 2`, and 0xff for the other, as the car's EV app does (before: both, the other as read). Its
  screens offer 50–100 %, as the car's; `CarWriter` takes 20–100, only so that a lower one set by another app can be put back.
- Under 50 % (the owner's lead, 2026-12-26): it can be set. The service checks nothing, and the car's EV app (`a/f.smali`) leaves its own figure as it was
  for anything outside 50–100, so its screen goes on showing the old limit; it doesn't correct it. Until 0.2.0 Kilowatch read such a limit double
  (60 = 30 % as 60 %). Offering them, or stopping DC with one, isn't done: a limit left behind (the head unit off, Kilowatch uninstalled) couldn't be
  seen or explained on the car's screen. TO CHECK on a car: that the car keeps to it, on AC and DC.
- Open: the car's own screen steps by 10 %. Whether the car keeps a 1 % step (e.g. 83 %)
  is shown by the read-back ("the car now shows ..."). If it rounds, we'll step by 10 %.

## setVCMSCurrent(int mode)

- In use since 2026-12-26 (owner's OK), in place of `setOBCCurrent`: on his Ioniq 5 (US 260903) that
  one, sent as 60 % while AC charging, left the current at 100 %.
- Service: packet `0xc5e`, one byte `getInCurrModeValue(mode)` (0 -> 1, 1 -> 2, 2 -> 3), then after
  120 ms `0xc5e` with 0 (`HEVService$4`, "setVCMSCurrent() to Default"): a request pulse.
- The car's EV app (`HKMC_TAppEV3`, `a/a/c.i`, items 0x1b/0x1c): this one when `VCMS_RDY` is 1, else
  `setOBCCurrent`. With a VCMS it reads the setting back from `VCMS_CHGINCURRMODSTA` (0x3d): 2 is its
  choice 1, 3 its choice 2, anything else 0 (`a/f`): the same +1.
- The car's EV settings call the three 100 %, 90 % and 60 %, and so does Kilowatch (0-2). Set to 60 % there
  mid-charge, the same car went from 6.6 to 3.9 kW (2026-12-26).
- Kilowatch: only when `VCMS_CHGINCURRMODSTA` reads 1-3, which
  only a VCMS reports. Confirmed on
  a US Ioniq 5 260903 mid-charge (2026-12-26): 60 % took it from 6.6 to 3.9 kW.

## setOBCCurrent(int iccb, int evse)

- Not used since 2026-12-26 (see `setVCMSCurrent`): for cars without a VCMS.

- Service: if `UNIFICATION_CHARGING_CURRENT` is 1 (one setting for every charger: our car
  reads 1), sends packet `0xc5b` with `getInCurrModeValue(iccb)` (0 → 1, 1 → 2, 2 → 3),
  then after 120 ms sends `0xc5b` with 0 (its own "back to default" request byte, as for
  every request of this kind). Otherwise packet `0xc13`, 3 bytes: 1, then evse (2 bits)
  << 2 | iccb (2 bits).
- Kilowatch: `mode` 0 Maximum, 1 Reduced, 2 Minimum, sent as (mode, mode). Read back from
  `VCMS_CHGINCURRMODSTA` (1 Maximum, 2 Reduced, 3 Minimum: the same +1 as the service).
  TO CHECK that the read-back signal follows the setting on the car.

## setEconomicChargeTime(int[9])

- Service: needs exactly 9 values (otherwise it logs "length" and sends nothing). Packs
  them into 5 bytes, packet `0xc05`: weekday start hour (5 bits) + start minute (3 bits),
  weekday end, weekend start, weekend end, then `CR_EV_ChgCtrMode` (2 bits). The bit order
  depends on the car's CAN generation (`mCanDBGenerationInfo`); the service handles that.
- Names, from the service's own log of the car's reply (`GW_EV_P_06`):
  `CR_EV_EconStHr_WeekDay`, `CR_EV_EconStMin_WeekDay`, `CR_EV_EconEndHr_WeekDay`,
  `CR_EV_EconEndMin_WeekDay`, the same four for the weekend, `CR_EV_ChgCtrMode`. The read
  side (`getLastEconomicChargeTime`, 12 values) adds `CR_Vcu_LowSocLp`,
  `CR_Datc_PTCPwrCon_W`, `CR_Vcu_LowSocAlert`; only the first 9 are sent back.
- A minute field is 3 bits, so minutes are 10-minute steps (0–5). TO CHECK on the car.
- Kilowatch: starts from the 9 values the car reports, changes only the four times, keeps
  the mode as read (not decoded yet), checks hours 0–23, steps 0–5, mode 0–3. Refuses if
  the car hasn't reported the values.

## setDepartTimeNClimateSet(int[28])

- Service: needs exactly 28 values. Packs them into 7 bytes, packet `0xc06`.
- Names (`GW_EV_P_07` log): per departure (1 at 0–9, 2 at 10–19) hour, minute, Mon–Sun,
  enable; then 20–23 departure 1 precondition, temperature (6 bits), temperature unit,
  defrost; 24–27 the same for departure 2.
- Kilowatch: starts from the 28 values the car reports and changes only the times
  (10-minute steps), days, on/off, climate (precondition), defrost and, since 2026-12-21, the
  climate temperature. Every bit field checked 0/1, temperatures 0–63.
- Temperature (decoded 2026-12-21 from the car's EV app, `HKMC_TAppEV3` `data/e` tables, Ioniq 5
  US 260903): 2–36 is 58–92 °F in 1 °F steps, which the app maps to 15–32 °C in 0.5 °C steps
  (raw r: °F = r + 56, °C = 15 + (r − 2) / 2); its default is 20 (76 °F, 24 °C). The unit field
  next to it (22, 26) only says how the car shows it, and is always sent back as read. Kilowatch
  sends a temperature only in 2–36, only for a departure the owner edited (places editor
  stepper) or Smart charging's "Warm the car" (`smartWarmTemp`; none chosen = the car's own);
  otherwise the value read goes back unchanged. TO CHECK on a car: that the car's screen shows
  the temperature sent, in both units.
- Not possible here: heated seats and the steering wheel are not in this setter (28 values),
  so a departure can't include them on this firmware. They are in the telematics app's
  immediate climate (below), not reviewed or used.
- Immediate climate ("start now", Bluelink's remote start; read only, 2026-12-21, not used):
  `HKMC_TAppService` sends `TM_HSCANAdapter.requestImmediatelyAirCon(1, 0, temp, defrost)` on
  the telematics CAN service (`tm_hscan_service`, the one ChargeInfo reads), with heating
  (steering wheel / rear window, JSON `heating1`) and seat heat states (`seatHeaterVentInfo`)
  set beside it. A new command: needs its own review, and the owner's call, before any use.

## setBatteryConditioning(int mode)

Added 2026-12-08 (owner's request: "settings the stock screen doesn't make easy").

- Service: packet `0xc62`, one byte (`mode`), then after 120 ms `0xc62` with 0 (`HEVService$5`,
  "setBatteryConditioning() to Default"): the same request pulse as `setOBCCurrent`.
- The car's EV app: Battery Conditioning switch (`ui/ev_settings/x`) is checked when
  `INT.BATTERY_CONDITIONING` is 2; a change sends `setBatteryConditioning(2)` for on, `(1)` for
  off (`data/a/h.K`: 1 → 1, 2 → 2). The app only offers the switch when the value read is 1 or
  2. The read side is `EV_BATTERYCONDITIONING` (`HEVFlag` 0x5e; Kilowatch already logs it: 2
  on our car while driving with it on). Its failure pop-up is `BMS_BATTCONDFAILPOPUP` (0x73).
- Kilowatch: Plan page row "Battery conditioning"; a tap opens "Send to car?" (On ↔ Off) and
  sends 2 or 1, nothing else. Refused while the car reports anything but 1 or 2 (the car's app
  hides its switch then too). Read back from `EV_BATTERYCONDITIONING`. Same switch as every
  setter ("allow changes"), logged to `commands.log`.
- Not on the remote page or the cloud yet: the head unit sleeps when the car is off, so a
  remote "warm the battery" would only reach a car that is on or charging. Ask first.
- Coordination: the owner's HMG-API battery-conditioning mod turns the setting back on after
  Bluelink turns it off. With both, a Kilowatch "Off" can be undone by that mod.
- "Keep battery conditioning on" (2026-12-30, 0.2.3; `core/KeepConditioning`; off by default, only with "allow
  changes"): the same setter, only ever with 2 (on). Sent once READY for 10 s, if it went off with nobody there; three times
  a drive at most, 20 s apart; read back, logged, and the car's pop-up says so. Off as it's seen happening (two readings within
  15 s) with the car or the screen on is the owner's choice: left alone until it's on again. A change from the phone while the
  screen is on is therefore left alone too. Without the switch (Nick, the same evening) the owner is asked instead: once a start, 10 s
  after it reads off, in Park only (Kilowatch opens, as for the cost of a charge); set off sooner, one notice from the car and the
  question at the next stop. "Yes, leave it off" ends it until it's on again. Not on a car yet; to see there: when Bluelink's change reaches the car.

## Conditioning status: reads only (BatteryInfo)

Not setters: what the Charging page, the remote page, the server and Home Assistant show about
conditioning. The idea of reading the indicator and the cluster's battery temperature comes
from paytondev's Launchpad (gen5w-preconditioning, GPL-3.0 since 2026-12-08; `NOTICE.md`);
every call below was read from the car's own framework (260903) and is looked up by name.

- **Indicator:** `IBCMService.getBattCondIndSta()` on the body control service
  (`com.hkmc.Service.BCM_SERVICE`, transaction `0x6d`): 0 not conditioning, 1 conditioning.
  A plain getter, read with every sample.
- **Battery temperature:** the cluster service (`CLUSTER_SERVICE`, `IClusterService`):
  `addNavigationClusterListener` (`0x25`) with our own listener, `requestBatteryInfoReq()`
  (`0x6d`), one `onHandleBatteryInfoResp(int[])` callback (`0x10`), then
  `removeNavigationClusterListener` (`0x26`). The service's side (`ClusterService$NaviCluster`)
  turns the request into message `0x61` to the MICOM, the same request the car's navigation app
  makes ("Navigation app has request Battery Info"). The reply's 8 values are named in
  `Navigation$BATTERY_INFO_RX`: 0 `XEV_SOCDIS`, 1 `XEV_MIN_BATT_TEMP` (a signed byte, whole °C:
  `getSignedByteToInt`), 2 `EV_AVLBL_ENRG`, 3 `VCRM_SW_VER`, 4 `DATC_OUT_TEMP_SNSR`,
  5 `VCU_BATT_COND_IND_STA`, 6 `VCU_DTE_BASE`, 7 `VCU_DTE_ADD`. Kilowatch keeps 1 (−40..60 °C,
  otherwise no reading) and 5 (raw). Asked every 10 s with the screen open, every 60 s while
  charging, never otherwise; a reading older than 90 s is dropped. The callback also reaches
  any other listener (the navigation app), as its own requests do.
- **From the EV service:** `BMS_BATTCONDFAILPOPUP` (failure, kept raw: meanings not known),
  `XEV_BATHEATPWRMONCON_W` (heater power, already read) and `DATC_BATTERYCOMPPWRCON_W`
  (cooling power, TO CHECK that it's watts).
- Shown: battery temperature and "CONDITIONING · HEATING 4.2 kW" / "READY" (setting on, not
  running) / "OFF" under the battery ring; `battery_temp_c` and `conditioning` in the status
  JSON, the remote page, the server and Home Assistant.

## Conditioning for a route (navigation): the Precondition button

Added 2026-12-15 (owner's request: "implement preconditioning, use Launchpad as a template").

- Framework (260903, `IHEVService`): `setBattCondEvStation(flag, type)` (`0x3e`; service packet
  `0xc68`, two 4-bit values, then 7/7 "Invalid" after 120 ms), `setBattCondEvStationFlag`
  (`0x3f`, not used), `setBattCondEvStationType` (`0x40`, not used), `setBattCondRouteDis`
  (`0x41`; `0xc66`, distance, 16 bits big-endian) and `setBattCondRemainTime` (`0x42`; `0xc65`,
  minutes, 16 bits big-endian); the last two are not reset. `HEVManager`'s wrappers only call
  the service. Only the navigation app calls them (`HKMC_Navi_ExSL`, `NativeCall`, from its
  native route code): with a route to a fast charger the car warms the battery on its own.
- What Kilowatch sends, as paytondev's Launchpad sends it (its `PreconditioningProfile`, used on
  EV6 and Ioniq 5/6 US and KR cars; on the Ioniq 5 NEEV23 US the car's indicator came on
  60–70 s after a start; on the Ioniq 5 US 260903 a live reading was shown):
  - start: `setBattCondRouteDis(9)`, `setBattCondRemainTime(18)`, 10 ms, then
    `setBattCondEvStation(2, 3)`, then 130 ms so a fast stop can't land inside the service's
    120 ms reset;
  - keep alive every 5 s: `setBattCondRouteDis(9)`, `setBattCondRemainTime(18)` (never the
    station event again);
  - cancel: `setBattCondRouteDis(2047)`, `setBattCondRemainTime(1023)` (all bits: no route),
    `setBattCondEvStation(0, 0)`, each tried even if one before failed, then 130 ms.
  What flag 2 / type 3 mean isn't in the Java code (the navigation app's native code picks
  them); they're the values the car has confirmed with in Launchpad's use.
- When: only with the car READY (`EV_RDY`), Battery conditioning on (`EV_BATTERYCONDITIONING`
  2), the indicator (`getBattCondIndSta`) off and the battery under 21 °C (the owner-reported
  Ioniq 5 cutoff; the car won't heat above it). Not offered while fast charging (the car
  manages the battery then) or AC charging with the car not READY.
- Ends: on the owner's tap; when the indicator hasn't come on within 2 minutes (5 on an EV6,
  Launchpad's deadlines); when the indicator goes off after it was on; when the car is no
  longer READY; when the setting is turned off. Each of those sends the cancel.
- Safety: the car's battery management decides whether and how long it heats; if the
  keep-alive stops (head unit off) the route data goes stale and the navigation app's next
  route overwrites it. A request of ours is written to the settings (`precondOwned`) before
  the start goes out and cleared after the cancel, so a service that restarts with one left
  sends the cancel first and never a start. With the car's own navigation routing at the
  same time, its values and ours both reach the service; the cancel can end conditioning the
  navigation asked for (Launchpad has the same limit). Needs "allow changes" on; start and
  cancel go to `commands.log` (the keep-alive doesn't, every 5 s).
- Not on the remote page or the cloud: starting needs READY, i.e. someone in the car.

## setChgStopSta(int): known now, not used yet

- Service: packet `0xc6c`, one byte, then 3 after 120 ms (`HEVService$15`: "to Invalid"; the
  earlier note here said 0, wrong).
- The car's EV app has a "Stop charging" button on its charging screens (`ui/f`, view
  `0x7f0b0416`): it opens a confirm pop-up and sends setting `0x20` → `INT.VCMS_CHGSTOP[81]`
  with value 1, i.e. `setChgStopSta(1)`. The button shows only while charging and while
  `VCMS_CHGSTOP_STA` reads 1 (the car offers a stop).
- On our car `VCMS_CHGSTOP_STA` read 255 the whole time (not yet seen while charging). So
  Kilowatch keeps stopping by lowering the limit; once a charging log shows the value at 1,
  `setChgStopSta(1)` can replace it (its own switch, the same checks), and Resume would then
  need a new start (unplug/replug or the car's own way), which isn't known yet.

## DC charging power: not called

`setQckChrgCustom(int)` (`0xc6a`, one byte, then 0 after 120 ms) and `setMaxPowerModVal(int)`
(`0xc69`, one byte, then 0xff after 120 ms) are in the service, but nothing in the firmware
files we have calls them: not the EV app, not the navigation app, on any Gen5W firmware here
(Ioniq 5 and EV6, 260206/260507/260903). Their read side `VCRM_QCKCHRGPWR_CUSTOM` reads 5 on
our car while driving. With no screen that sends them, the values' meaning (a level? kW?
a step?) can only be guessed, and a wrong one is sent straight to the charge controller.
Not built. If an owner of a car whose screen has a DC power setting sends a log of it
changing, it can be reviewed then.

## What the battery would accept while DC charging: review draft, not built

Goal: tell a slow charger from a battery that is limiting itself. The EV service has no such
reading (its flags give the power going in, `VCRM_QCKCHRGPWR_CUSTOM` still unconfirmed, the DC
time left, the DC limit and the charge alarm codes `VCMS_CHGALARM_STA`/`_SUBCODE`; nothing the
car asks for or the charger offers). The battery controller (BMS) knows: on Hyundai/Kia EVs its
main status block (UDS `22 01 01`) is documented by OBD tools to carry the maximum charge power
it will take now, the pack current and the pack voltage (current × voltage = power going in).
The exact bytes differ between models and are **not checked on our car**.

What the car's request to the charger is (the DC charging conversation with the station) is
not visible from the head unit; the BMS limit is the nearest thing, and the useful one: battery
allows 200 kW and 60 kW goes in = the charger or station is limiting.

Two ways, in order of preference:

1. **Listen only (as Battery Watchdog).** The car's own diagnosis service (`hscand`) asks the
   BMS for `22 01 05` and `22 01 02`-`04` about every 5 min through the MICOM, and `MicomD` logs
   the answers. If it also asks for `22 01 01`, and often enough while DC charging, Kilowatch
   only needs to read that log: nothing sent to the car. Not known yet; first step: a log of a DC
   charge with `logcat -v time -s MicomD:D` kept on the unit, searched for `62 01 01` (only the
   count and times of those lines kept out of it, see below). An app needs `READ_LOGS` for
   logcat, which a plain app on 4.4 doesn't get, so the reader would be a root service in the
   NEMESIS package (`package/`) writing decoded numbers to a file the app reads, as Battery
   Watchdog's `bms_watch` does. Every 5 min is too slow for a curve; useful only for a
   "battery would accept" check now and then.
2. **Ask ourselves.** Send `22 01 01` through the MICOM diagnosis relay (go-micomd's EV6 notes)
   about every 30 s, only while DC charging. A read-only diagnostic service, but it is a new
   message on the car's bus from us, and it could clash with `hscand`'s own session. Needs its
   own review (`CLAUDE.md`: no own frames without one) and a test that `hscand`'s polls carry on.
   Not before option 1 has shown whether it's needed.

Either way: **no MicomD line is ever kept.** The same polls read the VIN (`62 f1 90`); only
the decoded numbers go anywhere (as Battery Watchdog). A value is used only if the block's
battery level matches the car's own within 2 points, which also turns it off on a car whose
block has another layout. Only while DC charging; nothing on AC.

On screen (mockup, 2026-12-15): a second line on the DC session's curve, "battery would accept",
and a note such as "charger was limiting from 45% to 80%" where the two stay apart.

## requestImmediatelyCharging(int whereFrom, int reqType, int reqData): stop an AC charge, start it again (2026-12-26)

Reviewed and built on the owner's OK, for 0.2.0 (`core/ChargeSwitch`, `ChargeNow`, `CarWriter.stop`/`resume`). Not yet on a car by us; the lead
came from the owner. Read from the Ioniq 5 US 260903 firmware: the telematics CAN service (`tm_hscan_service`, `TM_HSCANServiceEV` in `com.infobank`)
and the car's telematics app (`HKMC_TAppService`: `RemoteControlImmediatelyChargeMgr` and its cancel counterpart).

- What the service does with it (no check of the caller; it picks the EV or the hybrid version itself):

  | Call | Signals it sets |
  |---|---|
  | `(1, 1, 0)` stop | charge control 0, charge cancel 1 |
  | `(0, 1, 0)` release | charge control 0, charge cancel 0 |
  | `(x, 0, ratio)` start | charge cancel 0, charge control 1, immediate mode 1, immediate data = ratio |

- `ratio`: 40-100 % as 0-60; anything else goes out as 0, so **40 %**. The app sends the phone's figure in Korea only, 100 everywhere else.
- The app's stop: `(1, 1, 0)`, up to 60 s for its charging status to change, 2 s more, then `(0, 1, 0)`; the release goes out after a failure too. That
  status is made from `StdCha`, which for us is the plug, not the charging, so we go by `CHG_STS` and the AC power instead.
- The service releases by itself when a charge has finished, 90 s after some charger faults, and when the car is switched off.
- The app's start, only with the power on, not at a fast charger, an AC cable in, the charger ready, in Park and no battery fault. Its stop only
  checks the power.
- Kilowatch: only those three requests (`ChargeSwitch.ok`, checked again right before sending); a start only with a ratio of 40-100, the owner's own AC
  limit as read, plugged in on AC, in Park and below that limit. "Allow changes" on; from the phone page or the server only with "Let the page stop a charge" too.
- Stop on AC: cancel; two readings in a row that say it isn't charging (up to 32 s); 2 s; release; 8 s to see that it stays off. If the car doesn't
  stop, or goes on after the release: the old way, by the limit (above 50 %). DC always by the limit.
- The release is always sent: `cancelSent` is saved before the cancel goes out and `Monitor` takes a left-over one back (`releaseLeft`), also with changes off.
- Charging that goes on by itself later (a minute of it) ends our stop, with a toast and a line in `commands.log`; until unplugged the next stop is by the limit.
- Unplugged while stopped: forgotten, nothing sent, so the next plug-in charges as usual.
- What it can do wrong: a cancel left standing could keep the car from charging (hence the release); a start could go past the owner's limit if the car
  takes the ratio over it (hence the limit as the ratio, and the limits read back).
- TO CHECK on a car: that it stops; that it stays stopped after the release, also inside an off-peak window; that Resume starts it, outside an off-peak
  window too, and ends at the limit; that the limits read the same after; stop below 50 %; whether DC takes it.

### setTargetSOCext (2026-12-26)

The owner's lead, tested by someone on a car: `(ac * 2, dc * 2, gps, winter)`, 255 = leave alone. It's what `setTargetSOC` calls with 255, 255
(above), so Kilowatch's limits already go through it. Not used directly: the gps limit and winter mode aren't settings we offer.

## Stopping a charge from the remote page

Asked for by the owner (2026-12-07). Uses `setTargetSOC` (above), nothing new: the limit of
the charger in use is lowered to the 10 % step at or below the battery level (63.5 % → 60 %),
so the car ends the session as it does at any limit; the old limits are kept and Resume
puts them back. Below 50 % (the car's lowest limit) it can't stop, and says so. Only with
"allow changes" and its own switch on, from a logged-in page, with our own header and same
origin (a page on another site can't send it), logged with the sender's address.

Since 0.2.0 an AC charge is stopped with `requestImmediatelyCharging` first (above); this is what DC gets, and AC when that doesn't take.

`setChgStopSta(1)` is the EV app's own stop (above); not used until a log shows the car
offering it.

The same stop is on the car's own screen (2026-12-18): a "Stop charging" button on the Charging
page while charging, AC or DC. Since 2026-12-18 (owner's call) nothing on the car's screen
asks for a confirmation: a tap sends at once, and a popup shows for a few seconds what the car
took (the read-back). The phone page still asks before a remote stop. It needs only
"allow changes" (it's the owner's own tap), not the remote-stop switch. Below 50 % it can't stop
(the car's lowest limit) and says so. Once the car is unplugged, the saved limits go back on
their own (`Monitor.resumeAfterStop`, through `CarWriter.resume`), so the next charge isn't held
at the lowered limit; "Put limits back" does it at once. Not yet tried on a car, on DC in
particular (whether the car ends a DC session when its DC limit drops below the level).

Only works while the head unit is awake: with the car off it is suspended and the page
doesn't answer.

## Charge port door: requestChargeLockDoor(false), the Open charge port button

Owner's request 2026-12-21; reviewed from the car's own framework and automotive-service
(US 260903 and 260507, Canada 260903; every firmware here has the same code).

- **What it sends.** `com.hkmc.bcm.IBCMService.requestChargeLockDoor(boolean)`, transaction
  0x54 (84). In the stock `BCMService` (automotive-service): `false` sends the charging door
  module's open command (`HU_CDMOpenCmd`, value 1) to the MICOM, through its delayed-send path
  on cars with the multimedia CAN, else `sendCommand` plus a reset 500 ms later; `true` sends
  value 2. **Kilowatch only ever sends `false` (open).** It's a body control command like the
  car's own, not a CAN frame of ours: the MICOM and the door module decide.
- **No caller check** in the service: an app can call it, as the other reads here do. The
  other version of the service (`BCMServiceV2`, where it does nothing) belongs to another
  system server (`HkmcSystemServerV2`); these cars load `com.hkmc.server.HkmcSystemServer`
  (framework2's loader), so the working one runs.
- **Confirmed on a car** by eclipseempire's hkmc-chargeport-button (MIT): the same call (as
  root, `service call com.hkmc.micom.bcm 84 i32 0`) opens the door on a US Ioniq 5, 260507.
  Not yet seen on 260903, an EV6 or an Ioniq 6.
- **Only in Park:** `com.hkmc.micom.ISystemService.getGearPStatus()` (0x24; 1 = P), a plain
  getter, checked right before sending; the button is shown only in P and not plugged in.
  Only with "Let Kilowatch change charge settings" on; each press logged in `commands.log`.
- **Read back:** a listener for the body control service's charging-door status
  (`IBCMListener.onCDMChanged(type, open/close state, warning)`, transaction 0x21; the service
  sends its cached values on registering, then each change). The three numbers go to the raw
  signals as `BCM_CDM_TYPE`, `BCM_CDM_STATE`, `BCM_CDM_WARN` and the log notes the state before
  and after a press; what the values mean is TO CHECK. The listener is sent every body control
  callback (among them the charging station's ids, `onEVSEChanged`): it reads only
  `onCDMChanged` and answers the rest without reading them.
- **Not used:** `requestChargeLockDoor(true)` (2: close or lock?), `lockDoor`.


Star keys (2026-12-21): a ★ key can send the same request (`StarKey`, action
`com.nemesis.kilowatch.action.CHARGE_PORT`). It goes through `ChargePort.open`, so the checks are
the button's: "allow changes" on, and Park read at the moment of the press. No new command.

## The ★ key (not a vehicle command)

Kilowatch can point the head unit's ★ key at itself (`IModeManager.setCustomKey`, the call the
car's own button settings make; `persist.sys.key.custom`) and, through the NEMESIS package's
root service (`package/svc/star-wheel.sh`, on the app's request), the wheel's
(`persist.sys.key.swrccustom`; since 0.2.2 through the mode service's `setKey(5, action)`, no caller check). That changes only what action a key press broadcasts; nothing is
sent on the car's network. A press then runs the Precondition toggle, with its usual checks.

## Not called

Everything else, among them `setV2LMode`, `setV2XInstantRun`,
`setBattCondEvStationFlag`, `setBattCondEvStationType`, `setPnCModeSta`, `setQckChrgCustom`,
`setMaxPowerModVal`, `setSchedUpdate`, `setChgStopSta`, `setEVReset`,
`setDepartTime` (PHEV), `reqChargingTimeInfo`, and the USM settings the EV app sets
(`SetChargingConnectorLockingMode`, `SetSmartRegeneration`, ...).

## Off-car test

A fake EV service (same interface, setters change what the getters report) checked:
nothing is sent while the switch is off; with it on, the four calls carry the expected
values (`soc 166 200`, `obc 1 1`, the 9 and 28 values with untouched fields as read);
`setEVReset` is refused. Conditioning: `tests/run.sh` checks On → Off is the only change and
that nothing is sent while the car reports 0; the preview shows the sheet. Not yet tested on
a car.

First car (#36, 2026-12-21): `requestChargeLockDoor(false)` from the button and from the head unit's ★ key opened the door. The body control service's charging-door status then went from state 2 to 1 within about 2 s (warning 1); a request while it read 1 changed nothing. Read as 2 closed, 1 open; to check against the door closing.

### Closing the charge port door: requestChargeLockDoor(true) (2026-12-21)

- **What it sends.** The same body control service call as open, with `true`: `BCMService` sends the charging
  door module's command `HU_CDMOpenCmd` with value 2 (open is 1), through the MICOM as every BCM command.
- **Who else sends it.** The car's own telematics app (`HKMC_TAppService`, `RemoteControlChargeDoorMgr`) uses it for
  the phone app's remote charge door command: `false` is its "Request ChareDoor Unlock", `true` its "Request
  ChareDoor Lock". So this is a factory command, the remote close, not something new to the car.
- **Its state.** The same code reads the door's state (`onCDMChanged`'s open/close state) as 2 LOCK (closed),
  1 UNLOCK (open), anything else unknown, and takes the command as done when the state reaches the target and
  the warning (`CDM_HS_WarnMsg`) is 1. An owner's car showed exactly that on open (#36): 2 -> 1, warning 1.
- **Two sources for the state (2026-12-28).** An owner's Ioniq 6 opened but never closed: the first source read 255 (never filled) in all 1,677 readings
  of an owner's log that fits an Ioniq 6, so the door never read open and close wasn't offered. The service has a second one, `onSBCMChanged(type, state, warning)` (0x26,
  `RES_CDM_OpnClsState_SBCM`), and the telematics app puts either into the same "charge port" value. Kilowatch now does too (`Decoder.door`). The Ioniq 6 closes its door by motor
  (its manual: the Close button). TO CHECK on one: that the second is filled there (`BCM_SBCM_STATE`), and that close works.
- **An EV6 (2026-12-28).** HMG-API's test on a US EV6 (260507, 2026-10-31) had the same call open and close the door. An EV6 owner's report: open did nothing, at a charger.
  Not known why: which firmware, how it was pressed, whether the doors were locked. Hyundai's and Kia's manuals for other cars say the door doesn't open while the doors are locked; the
  EV6's doesn't say. So with no change reported the message now asks to unlock and try again, and a change later than the 4 s it waits is logged ("... s after").
- **The car's own checks.** The remote command only checks the car's power state. The door module has its
  own safety (the warning message).
- **Kilowatch's checks.** On the owner's tap only, with "Let Kilowatch change charge settings" on, in Park
  (read at the moment), not plugged in, and only while the car reports the door open (state 1). Logged in
  commands.log with the state before and after. The star key's Charge port action (`ChargePort.toggle`) closes with
  the same checks while the door reads open and nothing is plugged in, and opens otherwise.

**In ccNC's routines (2026-12-26, Nick's call):** the same two commands as a step, Charge Port Open or Close (`CcncOffer`, `StarKey.port`), with the same checks. Nobody may be looking then: opening leaves the port open to the weather at worst; closing needs Park, nothing plugged in and the door reading open. What the door does when something is in its way isn't known: TO CHECK, with something soft.

### setEconomicChargeTime for Smart charging: the off-peak mode (2026-12-21)

- Smart charging sends the same 9 values as a place does (the car's own, with the four times
  changed), plus the mode `CR_EV_ChgCtrMode`: 3 ("charge only during off-peak", as the car's EV
  app sets it) for the night, then exactly the mode the car had before (0 or 1 when the owner's
  off-peak charging was off, 2 or 3 when on). Places only switch between 2 and 3.
- The service takes 0-3 (2 bits); CarWriter checks hours 0-23, steps 0-5 and mode 0-3, and reads
  the result back, as for every schedule change.
- A window the car reports out of range (31:7, never set) can't be sent back (hour > 23): it
  stays as Smart charging set it, and with the mode back to off the car doesn't use it.
- Floor (2026-12-21): plugged in below `smartFloor` (default 30 %), "Ready just in time" sends no
  schedule at all: the car's own schedule decides (at once, or the owner's own off-peak hours), so a
  low battery isn't left waiting for a learned departure if the car is needed in the evening.
- Skip tonight, a raised limit (planned again), switching changes off (put back first) and a night
  that ended short (paused at that place) all go through the same put-back (2026-12-21).
- Risk: if the schedule isn't put back (head unit never sees the unplug, a write keeps failing),
  the car keeps "charge only" in that window and waits there at the next plug-in, wherever it is.
  Kilowatch puts it back at the first chance (the next sample unplugged or away from the place,
  retried every minute), and the Smart charging section says when it can't.

### Departure Schedule readback (2026-12-27)

- At plug-in the first write left the original Off settings unchanged as AC started. If readback still shows Off, pause Ready just in time without resending the hours.
- After a manual start, `getLastEconomicChargeTime` reported `4:2:9:0:0:0:0:0:3` for the requested 04:20–09:00 window. Both timer triples in `getRealSchedInfo` were unset (`7:31:63`). Kilowatch previously undid the saved hours four seconds after sending them.
- For a scheduled departure, matching mode and shared hours count as saved with these unset timers. This does not confirm the car has paused or will restart. The exported session was still charging.

### EV6 timer field order (2026-12-28)

The EV6 index maps code-14.bin to automotive.odex, code-12.bin to automotive-service.odex and code-149.bin to HKMC_TAppEV3.odex. Three independent checks agree. HEVManager.RealSchedChgIndex names the indices, HEVService assigns the VCU scheduled charge signals to them, and RealSchedData reads them in the same order.

| getRealSchedInfo | Day | Hour | Minute |
| --- | --- | --- | --- |
| Start | 0 | 1 | 5 |
| End | 3 | 4 | 2 |

Minutes here are ordinary minutes. The EV app initializes day, hour and minute to 7, 31 and 63 when unset. The logs are consistent with Sunday 0, Monday 1 and Tuesday 2. The full weekday numbering remains unverified and isn't needed to verify saved settings.

- Dec 27, `1,4,40,1,6,50` means 04:50–06:40. The saved hours were 04:50–09:00.
- Dec 28, `2,3,10,2,7,10` means 03:10–07:10. The saved hours were 03:10–08:40. At 08:46 Kilowatch rejected the day value and restored 03:00–09:00 while that window was open. AC charging started one second later.

A projected charging session can end before the allowed window closes. For scheduled departures and temporary holds, verify the mode and saved hours through `getLastEconomicChargeTime`. A matching first window with a blank second window is accepted when both requested windows are identical. A different projection alone never triggers restoration.

- Hours left unanswered (Rsslone's EV6, #81, his export of 2026-12-29): four schedules sent in the second it was plugged in, with
  off-peak off, changed nothing; the car went on showing what it had. All sent 10 s or more after a plug change were taken, charging
  or not. Three sent at a plug-in were taken too (two after 5 s unplugged, one with off-peak on already), so it isn't every time. Since then: nothing goes
  out in the first 10 s after a plug-in (`SmartCharge.plugWait`), and hours the car doesn't show are sent again 15 s later, three
  times in all (`notTaken`), only while it still shows exactly what it had. Then the plan is dropped and said so.
  The settings of a place sent at a plug-in ("Anywhere else") don't wait yet.
- That EV6's head unit came on by itself as its hours began (1:01, hours from 1:00) and stayed on for the 7 h of the charge.

### setTargetSOC and setDepartTimeNClimateSet for Smart charging (2026-12-21)

- "Just enough for tomorrow" lowers only the AC limit (DC as the car has it), through the same
  `setTargetSOC` as presets and places, to 50-100 % in 5 % steps, and only below the limit the
  owner (or the place sent on arrival) set. It is put back on unplugging or leaving, and only
  while the car still has the lowered value. Risk: a day out bigger than usual starts with less
  charge than the owner's limit; the margin (+10/20/30 %) and the busier-quarter rule are there
  for that, and any limit the owner sets by hand (a preset) ends it for the night.
- "Warm the car" sets one departure through the same `setDepartTimeNClimateSet` as places:
  on, the usual time, that weekday only, climate on, defrost below 0 °C; the climate temperature
  stays as the car has it. The other slot is sent as the car reported it. TO CHECK on a car:
  whether a departure set this way changes when the car charges (the car's own departure-time
  charging) alongside the off-peak window Smart charging sets; both aim at the same time.

## setV2XDischrgLimSocVal(int limSoc): the level V2L stops at (2026-12-26)

Reviewed and built on the owner's OK (`CarPower`, `CarWriter.v2lLimit`; Plan > V2L and Utility Mode). Not yet on a car.

- Service (`HEVService`, 260903): logs, packet `0xc5a`, one byte, the value unchanged; after 120 ms `0xc5a` again with 0xff
  ("to Invalid"), the end of the request, as for the others of this kind. No check of the caller or the value.
- The car's EV app: one setting id (0x34), `a/a/c.i`: `setV2XDischrgLimSocVal(round(pct / 0.5))`, so half steps; its slider
  gives tens only (`position * 10`), and it takes 20 to 80 as valid. It also sends 40 (20 %) by itself, with the ignition on,
  when the car reports a value outside that. The owner's manuals say the same: 20 to 80 %, V2L is cut off at the limit.
- Read back: `CHRG_V2XDISCHRGLIMSOCVAL_SYNC` (0x4c). 40 in all 5,234 readings of owners' logs with the car awake, 0 asleep.
- What it can do: end V2L that's running (a limit at or above the level), or let it drain the battery to 20 %, the car's own
  lowest. It doesn't start V2L, touch charging or change anything about driving.
- Rules: 20-80 in tens only, checked again right before sending (`CarWriter.command`); only with "allow changes" on; only on a
  car that reports a limit now; only on "Send", never from a place, a routine or the remote page; the sheet says beforehand when
  the limit is above the level.
- Not handled: with V2G on (some regions), the car's app wants the charge limit at least 20 % above this one. No car seen has it.
- TO CHECK on a car: that it's taken, also with READY off.

## setUtilModeSet(int mode): Utility Mode (2026-12-26)

Reviewed and built on the owner's OK (`CarPower`, `CarWriter.utility`, same sheet). Not yet on a car by us; ccNC's settings app
(MIT) sends the same call.

- Service: logs, packet `0xc5d`, one byte; after 120 ms `0xc5d` with 0 ("to Default"). No check of the caller or the value.
- The car's EV app: its button (`ui/ev_settings/l`) sends 2, only while the car reports 1 (off). While it's on the button
  is disabled: there's no "off" to send. Only the power button ends it (owner's manual too).
- Read back: `VCU_UTILMODUSMSTA` (0x50): 1 off, 2 on, 0 not reported. `VCU_UTILMODWRNMSGSTA` (0x51): 2 = refused, conditions not
  met; it can stay at 2 after a refused try, so one that was there before doesn't count (as ccNC found).
- The car's own conditions (manual): READY, Park, a working parking brake. It then sets the parking brake, locks the gear in Park
  and READY goes out. So it can't take effect while driving, and the car decides, not us.
- What it can do: use the battery until someone ends it. The manual doesn't say at what level it stops by itself: TO CHECK.
- Rules: only the value 2, checked again right before sending; READY, Park and a reported "off", read fresh; "allow changes" on;
  two taps within 5 s; never from a routine, the star key, a place, the phone page, the server or Home Assistant.
- Preconditioning isn't offered in it (`Precondition.blocked`), and READY going out ends one that's running, as before.
- TO CHECK on a car: how `EV_RDY` reads in it, as the drive log and the Charging page's words go by it.

## getRealSchedInfo: when the car expects to charge (read only, 2026-12-28)

Found by Rsslone (#81) on an EV6, checked here against the Ioniq 5 US 260903's code (`HEVManager$RealSchedChgIndex`, the values
`HEVService` stores, and the EV app's `RealSchedData`): start day 0, hour 1, minute **5**; end day 3, hour 4, minute **2**. Real
minutes, not steps of ten; day 7, hour 31 and minute 63 mean none. `HEVService` compares slots 2 and 5 the other way round before
storing them: a slip there, it stores them right. Kilowatch only logs it. It's the charge the car expects, which can end before the
hours set, so it doesn't show whether hours sent were taken: `getLastEconomicChargeTime` does. That EV6 gives the weekend's hours
back as zeros (`Changes.offPeakSaid`), and once left hours sent just as AC charging began.
