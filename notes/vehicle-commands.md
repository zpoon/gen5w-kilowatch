# Vehicle commands: one review per setter

Kilowatch calls four of the car's own EV-service setters, nothing else (`Signals.SETTERS`;
`HevSource.set` refuses any other name). They are what the car's charge-settings screens
use. All of them are off until the owner switches on **Let Kilowatch change charge
settings** (Remote page); every call is shown first ("Send to car?"), logged to
`commands.log` (in the USB export) and read back from the car four seconds later.

Read from the stock framework of the reference car (Ioniq 5 US 260903):
`automotive.odex` (`com.hkmc.hev.HEVManager`, `IHEVService`) and `automotive-service.odex`
(`com.hkmc.micom.HEVService`), deodexed with `baksmali x -a 18` against the car's own
framework. Not from the car's EV settings app (`HKMC_TAppEV3`), whose files aren't here:
argument conventions below come from the service's own code and log strings. None of the
service methods check the caller's permission.

How the service sends: `sendPacket(-0x78, 0xc, <id>, bytes)` to `micomd`, which passes it
to the MICOM, which puts it on CAN. Kilowatch sends no CAN frames of its own.

## setTargetSOC(int ac, int dc)

- Service: logs, then `setTargetSOCext(ac, dc, 0xff, 0xff)` (0xff = leave the GPS-schedule
  limit and the winter-mode bits as they are). Packet `0xc18`, 7 bytes: winter (2 bits),
  ac, dc, gps, each value written as one byte, unchanged.
- Units: the same as what the car reports in `TARGET_SOC_SLOW`/`TARGET_SOC_QUICK`, which
  the service also copies byte for byte: 0.5 % steps (200 = 100 %, seen on the car).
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
  (10-minute steps), days, on/off, climate (precondition) and defrost. The temperature and
  its unit are always sent back as read (not decoded yet). Every bit field checked 0/1,
  temperatures 0–63.

## Stopping a charge from the remote page

Asked for by the owner (2026-12-07). Uses `setTargetSOC` (above), nothing new: the limit of
the charger in use is lowered to the 10 % step at or below the battery level (63.5 % → 60 %),
so the car ends the session as it does at any limit; the old limits are kept and Resume
puts them back. Below 50 % (the car's lowest limit) it can't stop, and says so. Only with
"allow changes" and its own switch on, from a logged-in page, with our own header and same
origin (a page on another site can't send it), logged with the sender's address.

`setChgStopSta(int)` (packet `0xc6c`, one byte, then 0 after 120 ms like the other request
pulses) looks made for this, but what its byte means isn't in the service (the car's EV
app passes it), so it isn't called. Its read side `VCMS_CHGSTOP_STA` read 255 the whole
time on our car.

Only works while the head unit is awake: with the car off it is suspended and the page
doesn't answer.

## Not called

Everything else, among them `setV2LMode`, `setV2XDischrgLimSocVal`, `setV2XInstantRun`,
`setBatteryConditioning*`, `setPnCModeSta`, `setQckChrgCustom`, `setMaxPowerModVal`,
`setSchedUpdate`, `setChgStopSta`, `setEVReset`, `setDepartTime` (PHEV), `reqChargingTimeInfo`.

## Off-car test

A fake EV service (same interface, setters change what the getters report) checked:
nothing is sent while the switch is off; with it on, the four calls carry the expected
values (`soc 166 200`, `obc 1 1`, the 9 and 28 values with untouched fields as read);
`setEVReset` is refused. Not yet tested on a car.
