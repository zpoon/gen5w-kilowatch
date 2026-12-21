# DC charging readings (2026-12-21)

Found in the Ioniq 5 US 260903 firmware, without a DC charge or a log. Nothing here is sent to the car.

## What the EV service has, and what it doesn't

`HEVManager` has no live DC power. `VCRM_QCKCHRGPWR_CUSTOM`, once taken for one, is a **setting**:
it pairs with `setQckChrgCustom` / `EV_HU_QCKCHRGCUSTOMSET_C` (a DC charging power limit set from
the car's menus), which is why it stayed at 5 while driving and didn't follow a real fast charge.
`VCMS_PWRDIS` is V2L's cumulative discharge.

## The telematics CAN service: the car's own live charging power

`tm_hscan_service` (`com.hkmc.telematics.hscan.tm_interface.ITM_HSCANService`, library
`com.hkmc.ext.hcan`; Battery Watchdog reads the battery's health from it). 232 getters, among them:

| Getter | Returns | 260903 txn |
|---|---|---|
| `getVCMS_EvsePwrDis` | double | 0xdf |
| `getCCM_EvseMainsPwr` | double | 0xde |
| `getOBC_AcPwrDis` | double | 0xe0 |
| `getXEV_BatPwrSum_Kwh` | float | 0xd3 |
| `getVCMS_ChgAlarm_Stat` / `_Subcode` | byte | 0xc6 / 0xbb |

The car's telematics app (`HKMC_TAppService`, `MQTT/VSS/a/b.uX()`) builds the live charging
power it sends to the phone app (VSS `Vehicle.Green.Electric.SmartGrid.RealTimePower`) from them:
`getOBC_AcPwrDis()` while AC charging; otherwise `getCCM_EvseMainsPwr()`, or `getVCMS_EvsePwrDis()`
when that is 0 (log line "replace batteryFstChrgPower value. getCCM_EvseMainsPwr is 0."). It does
this on US, Canadian and Korean EVs with the 2024 spec (`m.eM()`: `isSupportEV` and
`isSupportNewInduceSpec24Y1ST`).

The service scales the values itself (doubles), so the unit is what the cloud gets: kW assumed.
**Check at home on AC:** with Kilowatch charging on AC, Settings > Diagnostics shows "AC" (this
service's `getOBC_AcPwrDis` x100) next to the EV service's `OBC_ACPWRDIS` (0.1 kW). 7.2 kW should
read about 720 and 72. That shows both that an app may call the service (Battery Watchdog calls it
as root; unknown whether a normal app may) and the unit, and the DC readings use the same scaling.

## The body control service: power held back

`IBCMService.getVCMS_ChgPwrDerating()` (int, from its cache) and `getCHRG_ChgPwrDiffFlag()`.
The telematics app (`a/a.p(II)`, `checkAbnormalChgDelay`) reports an "abnormal charge delay" when
derating goes from 0 to 1 or 2. Kilowatch shows "power held back by the car" while it isn't 0.

## Kilowatch

`ChargeInfo` reads them every 2 s at most (transaction numbers and the interface name from the
library's own Stub class by name, never guessed: the service has setters too). `Decoder.dcPower`
takes mains, else EVSE (x100 of the service's number; a number too big for kW is taken as W).
When neither is there, `DcRate` estimates from the level's rise, as before.

## Still not known without a DC charge

The battery's own current, voltage and its charge power limit are in the battery controller's
`22 01 01` answer. The head unit's diagnosis service polls `22 01 02`-`05` about every 5 min, and
not yet seen asking for `22 01 01`. Asking for it ourselves would mean sending our own diagnosis
requests: a separate review, not done.
