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
- Kilowatch: sends both limits every time (the untouched one as read), only 50–100 %
  (`CarWriter` refuses anything else), as `pct * 2`.
- Open: the car's own screen steps by 10 %. Whether the car keeps a 1 % step (e.g. 83 %)
  is shown by the read-back ("the car now shows ..."). If it rounds, we'll step by 10 %.

## setOBCCurrent(int iccb, int evse)

- Service: if `UNIFICATION_CHARGING_CURRENT` is 1 (one setting for every charger: our car
  reads 1), sends packet `0xc5b` with `getInCurrModeValue(iccb)` (0 → 1, 1 → 2, 2 → 3),
  then after 120 ms sends `0xc5b` with 0 (its own "back to default" request byte, as for
  every request of this kind). Otherwise packet `0xc13`, 3 bytes: 1, then evse (2 bits)
  << 2 | iccb (2 bits).
- Kilowatch: `mode` 0 Maximum, 1 Reduced, 2 Minimum, sent as (mode, mode). Read back from
  `VCMS_CHGINCURRMODSTA` (1 Maximum, 2 Reduced, 3 Minimum: the same +1 as the service).
  TO CHECK that the read-back signal follows the setting on the car.
- Not used: `setVCMSCurrent` (packet `0xc5e`, same mapping), until we know which of the two
  the car's screen uses on E-GMP.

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

## Stopping a charge from the remote page

Asked for by the owner (2026-12-07). Uses `setTargetSOC` (above), nothing new: the limit of
the charger in use is lowered to the 10 % step at or below the battery level (63.5 % → 60 %),
so the car ends the session as it does at any limit; the old limits are kept and Resume
puts them back. Below 50 % (the car's lowest limit) it can't stop, and says so. Only with
"allow changes" and its own switch on, from a logged-in page, with our own header and same
origin (a page on another site can't send it), logged with the sender's address.

`setChgStopSta(1)` is the car's own stop (above); not used until a log shows the car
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
(`persist.sys.key.swrccustom`, which only root can set). That changes only what action a key press broadcasts; nothing is
sent on the car's network. A press then runs the Precondition toggle, with its usual checks.

## Not called

Everything else, among them `setV2LMode`, `setV2XDischrgLimSocVal`, `setV2XInstantRun`,
`setBattCondEvStationFlag`, `setBattCondEvStationType`, `setPnCModeSta`, `setQckChrgCustom`,
`setMaxPowerModVal`, `setSchedUpdate`, `setChgStopSta`, `setVCMSCurrent`, `setEVReset`,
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
- **The car's own checks.** The remote command only checks the car's power state. The door module has its
  own safety (the warning message).
- **Kilowatch's checks.** On the owner's tap only, with "Let Kilowatch change charge settings" on, in Park
  (read at the moment), not plugged in, and only while the car reports the door open (state 1). Logged in
  commands.log with the state before and after. The star key's Charge port action (`ChargePort.toggle`) closes with
  the same checks while the door reads open and nothing is plugged in, and opens otherwise.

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

## Timed climate (2026-12-22)

Climate at a set time with the car parked and unplugged, from the car alone (owner's request and
call). Read from the US Ioniq 5's own firmware (260903). **Run once on a car, not working yet: see "First run on a car".**

**Why not a departure.** `setDepartTimeNClimateSet` hands the schedule to the VCU, whose software
isn't in the head unit. The telematics app (`RemoteControlCompleteClimateMgr`, "EV COMPLETE
CLIMATE") gives "Unpluged Cable" as the reason a climate run failed when nothing is plugged in,
except for a remote start (its `RICL` flag). So a departure most likely needs the cable, and a
remote start doesn't. The remote start's own cable check is only for `hdcev`.

**The command:** `requestImmediatelyAirCon(int whereFrom, int reqType, int tempSet, boolean defrost)`
on `tm_hscan_service` (`TM_HSCANServiceEV` in `com.infobank`; no permission check). As
`RemoteControlImmediatelyClimateMgr` / `...CancelClimateMgr` use it:

| Call | What for |
|---|---|
| `(1, 0, temp, defrost)` | start |
| `(1, 1, 0, false)` | stop ("cancel - rising") |
| `(0, 1, 0, false)` | end of the stop request ("cancel - falldown"), sent once the blower is off |

Temperature: 6-26 = 62-82 °F, 17-27 °C, the same coding as a departure's (`ChargePlan.temp`). The
service has two tables; 6-26 is what both take, so nothing else is sent. TO CHECK on a car.

**The car's network (IG3) with the car off**, as that app's `IG3Checker` does before anything else:
on is `sendIG3RlyMode(3)`, `requestTMUIG3DrvState(1)`, `reqEVIG3Change(true)`, at 0, 3 and 6 s, then
up to 20 s for `getLastIGN3Status()`; off is `reqEVIG3Change(false)`, 1 s, `sendIG3RlyMode(0)`,
`requestTMUIG3DrvState(0)`. Always taken back, whatever happened.

**Checks before starting:** the app's own (gear 0 = P, `getEvRdy`, `getCfBmsFlt`), plus READY from
the EV service and the battery at 20 % or more. Unknown is a no. Started = `getAirConOnOffStatus`
1-10 within 60 s, as the app waits for.

**While it runs** (every 5 s): READY ends our request without switching climate off; blower off
three times, battery under 20 %, Stop, or "allow changes" off end it. At most 30 min.

**Waking the head unit:** `setDownloadReservationWithMinute(boolean on, int hour, int min)`
(`ISystemService`, packet `0x18d`, no permission check): the power controller wakes the head unit
that long from now. The update app (`HKMC_DMClient_OTA`, `OTAUpdateApp.onIgnitionChanged`) sets it on
switch-off for a scheduled download, capped at 15 h. Set the same way here, 3 min before the start,
as the car goes off, after each sleep and every 10 min; further off than 15 h, each wake sets the
next. The start reason is then 18 (`RESERVATION_DOWNLOAD`): the update app does nothing on it
unless it has a download scheduled (`ea()`), in which case that download may start early, or its own
wake replaces ours. Only taken back when one of ours was set. An `AlarmManager` wake is set beside
it for a head unit that is only suspended.

**The package's root service** (`package/svc/climate-wake.sh`, NEMESIS package only) pokes the app at
the wake time. It can only help while the head unit is still up after switching off: see the next
section. `files/wake.log` shows it for each car.

**Two weeks off:** the head unit's power is cut completely after about 2 weeks with the car off
(owner, 2026-12-22), so nothing can wake after that. Timed climate has paused by then (3 starts by default), unless the owner switched the pause off.

**Staying awake:** `requestPwrKeepStart(3)` / `Stop(3)` (`IMicomPowerService`), the update app's
mode for that wake, and a wake lock (40 min at most).

**If something goes wrong**
- Head unit goes down in a run: `climateOwned` was written first, so the next start stops climate
  and lets the network go. Until then the car decides how long it runs: TO CHECK.
- The telematics app switches IG3 off 2 s after one of its own remote requests ends: a phone request
  during a run may end it ("The car ended climate early").
- Car left for weeks: paused after 3 starts (tried, whether or not the car took them) without the car on in
  between. The owner can set 1-14 or switch the pause off (2026-12-22); the 20 % floor always applies.
- 12 V: one wake per run (or per 15 h). The main battery feeds the 12 V while IG3 is on: TO CHECK.

**To check on a car, in this order:** Start now, unplugged (does it start, is the temperature right,
does Stop stop it, is the car asleep again 10 min later); a time 2-3 h after leaving the car
(`power.log`: start reason 18); a full night; then switching the car on in the middle of a run.


## What wakes the head unit (2026-12-22)

Read from the 260903 firmware and two owners' logs (Ioniq 5 US).

**Off means unpowered, not asleep.** The power controller (MICOM) tells Android to go off; Android
shuts down (`MicomPowerService$ShutdownThread`) and answers `SYS_SYSTEM_OFF_COMPLETE_C` (`0x109`), and
the MICOM cuts the power. Every wake is a cold boot: one car's watchdog log has 47 starts in four
days, each with Linux up about 3 s and the clock at 2015 (right again within about 11 s). QuickBoot isn't installed
(`/system/bin/quickboot` missing). So nothing in Linux or Android can wake it: only the MICOM.

**Why it started** is the boot mode (`SYS_BOOT_MODE_VEHICLE_STATUS`, `ISystemService.getMicomBootMode()`,
broadcast `com.hkmc.mode.BOOT_MODE`):

| | | | |
|---|---|---|---|
| 1 normal | 2 door unlock | 3 burglar alarm | 4 panic |
| 5 SMS | 6 CD eject | 7 door open | 8 charging |
| 9 update reservation | 10 rear seat alert | 11 welcome light | 12 12 V level alert |
| 13 trunk open | 14 remote engine run | 15 battery status alarm | 16 dashcam or shock |
| 17 modem's 96/168 h over | 18 download reservation | 20 its timer failed | 255 `RTC_WAKEUP` |

**The modem** (LG Innotek, on USB) isn't seen waking the head unit itself: an SMS arrives as boot mode 5
from the MICOM, so the modem must be powered on its own and signal the MICOM (by wire, inferred: the
MICOM's software isn't in the firmware here). The SMS only says "wake up": the telematics app then
fetches the request itself over HTTPS. After 96 or 168 h the modem stops listening, and the MICOM starts the head unit once
to say so (17).

**Timers in the MICOM:** `setUpdateReservation(on, 0-12)` (`0x157`) and
`setDownloadReservationWithMinute(on, h, m)` (`0x18d`, boot mode 18, 20 if it failed), which Timed
climate uses. No caller of `RTC_WAKEUP` (255) was found.

**Staying up:** a start with the car off lasts about 2-3 minutes in an owner's log unless something keeps it:
`requestPwrKeepStart(mode)` (`0x124`), 1 crash or SOS call, 2 stolen-car tracking, 3 scheduled download.

## First run on a car (2026-12-22)

2023 Ioniq 5 US 260903, unplugged. Car off 5:33:18 PM, start set for 5:40: the wake-up alarm and the root
service both told the app at 5:36 (the head unit hadn't gone down yet), the run began at 5:40:00, the
network was asked for three times, and `getLastIGN3Status` stayed false for 20 s: "the car's network
didn't wake up". Everything was taken back at 5:40:21; climate itself was never asked for.

- The request is the car's own: mode 3 is what its EV remote start passes (`a/b/w`; most others use 1 or 2),
  and it waits for the same status (`onEVIG3Changed`, which is `mIsIGN3`).
- Not known: whether the MICOM took the request (`[onEVIG3Responded] IG3TMUControlPin`), and what differs from a
  phone app's start: there the MICOM has just cold booted the head unit for an SMS, here it was still up
  after switch-off; the owner may also have been in the car, or the car not locked.
- Since then `wake.log` has the head unit's lines about it ("network: ..."), for a phone app's start too, and
  `commands.log` the status and relay mode as they change.
- The next start's reason was 3 (`BALARM_STATUS`), and the alarm had gone off (owner): the reasons are right. He was in the locked car.
- The MICOM timer wasn't proven by this run (the unit never went down before it): the second one did.

## Second run (2026-12-22, 6:10 PM)

- **The timer works:** car off 5:59:08, the head unit went down, and the MICOM cold booted it at 6:10:19 with start
  reason 18. It was set for 7 minutes, so about 4 minutes late: as if it counted from the power cut (last seen up
  6:02:14), not from when it was set. Since then it's set again every minute while the unit is still up.
- **The network still didn't come on.** The request reached the MICOM (`TMU requested IG3 Control : true`), which
  answered `IG3TMUControlPin: 0` each time, the same as to every "off": it doesn't act on that request here. Relay mode
  (from the VCU) read 0. So a cold boot by itself doesn't make the difference.
- Not known: whether this car has that pin at all (then the network comes from the CAN message, `sendIG3RlyMode`,
  and the bus may be asleep), or whether the MICOM only allows it on a start by SMS or with an active subscription
  (the owner has none). A phone app's start on a subscribed car would show it: `wake.log`.

### `requestPreCranking(true)` (reviewed 2026-12-22, owner's OK; not yet on a car)

`IBCMService`, body bus request `C_PreCrankReq` = 1; the framework itself calls it "BCAN_WAKEUP" (`FindMyVehicle`).

- The telematics app's status refresh (`RemoteControlVehicleStatusMgr`, `c/a/au`) sends it on US, Canadian and Korean
  cars right before its IG3 request, and its remote charge door (`RemoteControlChargeDoorMgr`, `a/b/as`) before anything else.
  `BCMService` sends the same request before a remote lock, lights, heating, windows and engine start, some with
  1 s before the command itself.
- It isn't in the climate start itself (`a/b/w`), so that it's what is missing here is likely, not certain.
- It starts nothing: starting is a request of its own (`requestStartEngine`), never called here.
- The app only ever sends true, so nothing is taken back. `BCMService` drops it on a car without `isSupportMMCAN()`: logged.
- Sent once per run, before the first network request, then 1 s. If the call fails, the network is asked for anyway.

## Third run (2026-12-22, 9:00 PM), and the car doing it itself

- The timer is now on time: set for 9:00 (3 min early), cold boot about 8:56:55, start reason 18.
- `requestPreCranking` does nothing on this car: `isSupportMMCAN()` is false, `BCMService` drops it ("Not Support MMCAN").
- The network didn't come on, asked for with relay mode 3 at 9:00:05, :08 and :11. The car was fully asleep: every EV reading was 0.
- **The same evening the car's own software put it on three times** (7:26:22, 7:56:41, 8:51:12), parked and off, with start
  reason 15 (`BATT_STATUS_ALARM`), each about 30 min after switch-off or the last one. One `TMU requested IG3 Control : true`,
  `IG3TMUControlPin: 0` as for ours, then `IGN3Wire : true` within 0.1 s; off again 20 s later. So that pin's 0 isn't a no, and no
  subscription is needed.
- That is most likely `SASBatteryStatusWarningMGR` (`safetyAndSecurity/Mgr/ax`, `ai`; its own log lines aren't in ours): `IG3Checker.e(4)`,
  which sends `sendIG3RlyMode(0)`, `requestTMUIG3DrvState(1)`, `reqEVIG3Change(true)`.
- What was different from ours: relay mode 0, not 3; asked about 16 s after the start, not 3 min; and the start reason (the car may be awake already).
- So now: relay modes 0, 3 and 1 in turn, 7 s each (all three values the telematics app sends itself; 0 is also "off"), as soon as the timer
  has woken the head unit. And a check on a reason 15 start, once a day with Timed climate on: once the car's own network is off again,
  ours is asked for and let go. It tells the start reason apart from how it's asked. To be removed once climate works.

### More from the firmware and logs (2026-12-22, while the fourth run was on)

- **How the network request travels.** `reqEVIG3Change` is a wire from the MICOM; its reply `IG3TMUControlPin` is 0 in every log here, also when the
  network does come on, so on this car that wire probably does nothing. The other two (`TMU1.CF_TMU_IG3RLY`, `TMU1.CF_TMU_SEPZONEDISP`)
  are messages the MICOM puts on the car's CAN bus. They can only work if it sends them and something on the bus is awake to hear them.
- **After our timer the bus looked asleep:** every EV reading was 0 (`CHARGE_STATE` 31), the state before any message has come in. On the car's own 12 V
  wakes, and even on a tailgate start (reason 13), readings had come in. Those on the 12 V wakes were read after the network was on, so that isn't proof.
- **"MMCAN not supported" may mean "asleep".** `BCMService` sets that flag from a MICOM reply about which buses are valid (its log: "Support MMCAN and MMCAN is Valid"), so
  it may be true on a normal start. `power.log` has the flag on every start, and whether the car's signals are all 0 ("car asleep").
- **Since the next build** (owner's OK, 2026-12-22; not yet on a car), once per run right after `requestPreCranking`: `requestVehicleStatusReq(1)` (`HU_TeleVehicleStatusReq`, body bus). The telematics app sends it between `requestPreCranking` and the
  network request in its status refresh (`c/a/au`, on some cars: `m.ct()`, not worked out for this one). `BCMService` sends it without the MMCAN check. It asks for a status, it moves nothing. The app only ever sends 1.
- CAN messages are dropped with a log line if the MICOM isn't ready: `HscanMicomService` "Micom is not ready", `TM_HSCANPacketRunner` "Send packet error"
  (flags only; never log that tag's other lines, they hold raw frames).
- **The car's own wakes stop after 2 hours:** 9 of 10 chains in the owner's log are exactly 4 cold starts 30:20 apart. No help for a morning start.
- `setTmuRdy` (EV app, `0xc14`) tells the car whether its telematics are ready, depending on a setting we haven't traced. The network came on without
  a subscription, but the car might still refuse climate over it: look here if the network works and climate doesn't.

## Fourth run (2026-12-22, 10:00 PM): not how, but when

Build #135. The car's own 12 V check cold booted the head unit at 9:54:16 (reason 15), which then stayed up for the 10:00 start.

- **In one and the same start** the car's request at 9:54:31 brought the network on within 0.1 s, and ours at 10:00:03 (relay mode 0, then 3 and 1,
  7 s each) didn't. So it isn't the start reason, nor how it's asked: both stock battery routines (`safetyAndSecurity/Mgr/ai`, `c/a/z`
  `BattDischargeNotiIG3Mgr`) use `IG3Checker.e(4)`, relay mode 0, the same three calls.
- What's left is when: 15 s after the start, against 5 1/2 min. Most likely the bus is still awake then, and nobody hears us later.
- `isSupportMMCAN()` was true this time (false after the timer's start), and `requestPreCranking` did go out: it didn't help by itself.
- Since the next build: a start within 10 min of the car's own wake goes at once and takes over the network while it's on, which also tries climate
  itself for the first time; and the network is asked for again when it drops during a run (that check lets it go after 20 s).
- The plan for the next run, one parking: starts 35 and 50 min after switching off. The first is caught by the car's own wake at 30 min,
  the second by our timer at 47 min, asked about 25 s after the start with the status request before it.

### The 180 seconds (2026-12-22)

[W-Floyd/go-micomd](https://github.com/W-Floyd/go-micomd) (MIT; generated with an LLM, says so itself) describes the MICOM's side from its firmware run in emulation
(EV6, V002.208, `docs/messages.md`, "Power"). After the car goes off, reported as `0x8108` states: 0 s screen-off hold (4), **180 s the CAN bus
sleeps (3)**, 360 s it asks the head unit to switch off (1), 450 s power cut (0). A car's settings may differ. Facts only, no code taken.

- **It fits this car.** After switching off, the stock software sends its network "off" about 190 s after the network went off (189, 190, 190, 191, 190, 191 s, once 207), as if
  answering that step.
- So a request has to go out while the bus is awake: ours at 10:00 came 5 min 47 s after the start. How long the bus stays awake after a cold boot, and whether it
  wakes at all for our timer, isn't known: that project hasn't looked at it.
- `power.log` now has the state as it changes (`IMicomPowerService.getPowerStatus()`, read only; its numbers may not be the same as above).
- That project lists our network and climate messages as `tmu-ig3-relay`, `tmu-aircon-ctrl` and so on, from the same stock code, none seen working on a car.

### Quick test (2026-12-22, temporary)

`core/ClimateTest`: one parking of about 20 min instead of an hour per try (Settings > Timed climate > Quick test). 40 s after switching off, while the bus should
still be awake (no run so far asked within the first 180 s); then two starts by our timer, 4 min after the head unit was last seen up: one try about 25 s
after the start, then, if that failed, four tries over about 2 min. 2 min of climate each. The same calls and checks as any run; the plan waits meanwhile.

### Quick test on the car (2026-12-22, 10:37 PM, build #141): climate works

- **Try 1 ran.** 2023 Ioniq 5 US 260903, unplugged, no Bluelink subscription, 42 s after switching off: network on within 1 s (relay mode 0), climate asked for,
  blower 1 within 2 s, 2 min, stopped and everything let go. The owner heard it start and stop outside. `DATC_CLMTPWRCNSMPTN_W` rose from 0 to 178 (same unit
  as while driving, TO CHECK), and `CF_LDC_12VCHARGE` was 1: the high-voltage side was on. The relay mode read back 8 while it ran.
- **The network check at 10:31:49**, on the car's own 12 V wake (reason 15), also got it, 18 s after the car had let its own go. So on that wake our own
  request works too, about a minute after the start; at 10:00 it was too late, 6 min after.
- **Try 2, 26 s after our timer's start (reason 18), didn't:** every signal 0, `isSupportMMCAN()` false, `requestPreCranking` dropped by `BCMService` ("Not Support
  MMCAN"); `requestVehicleStatusReq(1)`, which isn't dropped, didn't wake the bus either. So it isn't lateness there: our timer wakes the head unit only,
  the car's own wake wakes the bus as well.
- Try 3 never ran: the car was switched on first. Its wake was due about then: the timer comes about 4 min + 2.5 min after it's last set (set 10:42:36,
  started 10:49:29), so a try takes about 9 min, and all three about 25, not 20.
- Power states (`getPowerStatus`): 0 on, 2 then 6 on switching off, 7 and 255 as it goes down.

### How Bluelink does it (firmware, 2026-12-22)

- **The telematics app sends nothing we don't.** Its climate start (`a/b/w`) only asks for the network (`IG3Checker.e`, thread `util/az`: `sendIG3RlyMode`,
  `requestTMUIG3DrvState(1)`, `reqEVIG3Change(true)` at 0, 3 and 6 s, 20 s of waiting), then climate. It only records the start reason (`BootReasonPicker`); no other
  call depends on it, and no power-keep mode is used for it (1 is SOS/crash, 2 stolen-vehicle tracking).
- So what differs is below Android: Bluelink's text message starts the head unit with reason 5, ours is 18. Most likely the MICOM wakes the car's bus itself for some
  reasons (15 seen, 5 presumably) and not for 18. Not proven: no log of a reason 5 start yet. A subscriber's `wake.log` and `power.log` would show it.
- **The body wake-up request has only been tried once on a sleeping bus** (10:00 PM, one request, not answered). After our timer it never went out: `BCMService` drops it until
  the MICOM has reported MM-CAN. `FindMyVehicle` (surround view from the phone) sends the very same message (`c1 44 00 44 07 [01]`) without that check and repeats it
  after 3 s ("BCAN_WAKEUP", "_RETRY", "_ADD"). `IHscanMicomService.sendPacket` (`Service.HSCAN_MICOM_SERVICE`, no permission check; the network messages already go through it)
  could carry that one message. NOT reviewed or used: a raw message route, so it needs the owner's OK, for these exact bytes only.

### The wake-up request, sent directly (owner's OK, 2026-12-22; not yet on a car)

`ClimateTimer.Real.wakeDirect`: `IHscanMicomService.sendPacket(0xC1, 0x44, 0, 0x44, 7, [1])`, exactly what `BCMService.requestPreCranking(true)` sends (`C_PreCrankReq`, ordinal
7), only when `isSupportMMCAN()` is false and that service would drop it. No arguments. Asleep, it's asked up to 4 times, 3 s apart, until the car answers (that flag, or any
EV reading), and once more before each other relay mode. Only in a climate start. The quick test is now two tries, both after our timer.

### The direct wake-up request on the car (2026-12-22, 11:32 PM, build #144): no answer

- Our timer started the head unit at 11:32:28 (reason 18). The MICOM answered the body service's own check with "BCAN_VALID 0" every second: it's up and says the body bus
  is down. `wakeDirect` went out 6 times over 27 s, and every signal stayed 0. The network didn't come on (relay modes 0, 3, 1). So that message doesn't wake this car's bus after
  our timer. The driver's start at 11:49 gave "BCAN_VALID 1" at once.
- **The second timer start never came** (due about 11:42, the driver got in at 11:49). It had last been set at 11:35:36, after the power state went to 7 and 5 s before the power
  cut; all those that came had been set before 7. Since then it isn't set at 7 or 255. Or a second timer start in a row doesn't work at all: none has been seen yet.
- Left to try: what the MICOM does with the bus per start reason (go-micomd's author runs its firmware in emulation; ask); an ordinary text message to the car
  (reason 5, needs a working SIM and the car's number); the car's departure schedule as the waker.
