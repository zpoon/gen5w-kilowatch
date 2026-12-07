# Kilowatch: notes for Claude

EV charging dashboard for Gen5W head units (Android 4.4, Dalvik), as a NEMESIS package
(`package/`, id `kilowatch`) and an HMG-API mod (`kilowatch/`, mod id `kilowatch`, UUID
334060c0-79ea-8420-8fec-9cd56190e9f0). One app for both: `com.nemesis.kilowatch`.
Maintainer: zpoon (Nick). Reference car: 2023 Ioniq 5 SEL, US, 260903.

## Rules

- Read only until each setter is reviewed on its own (`setTargetSOCext`, `setOBCCurrent`/
  `setVCMSCurrent`, `setEconomicChargeTime`, `setDepartTimeNClimateSet`, V2L limit). With
  HMG-API, commands go through `hmgapid vehicle-do` once HMG-API offers them.
- Never read the Plug & Charge contract ids (`CCM_*PCID*`, `Signals.forbidden`), VIN,
  serials or location. No manufacturer files or images in the repo.
- Commits authored as Nick; Claude only as co-author; no links to Claude sessions.

## Layout

- `app/src/.../core/`: plain Java (no Android): `Signals` (every name read), `Decoder`
  (scaling and state rules; everything provisional is marked TO CHECK), `Sessions`
  (session log, "while the car was off" estimate). Tested by `tests/run.sh`.
- `HevSource`: the car's EV service by name (reflection): `com.hkmc.Service.HEV_SERVICE`,
  `HEVManager$HEVFlag`, `getHEVStatus(int)` and allowlisted `get*` groups only.
- `Monitor`: service, polls every 5 s (1 s while the screen is open), logs sessions and
  raw signal changes (`signals.csv`). `DashView`: the whole UI drawn at 1920x720.
- Build: `tools/build_apk.sh` (d8 crashes on JDK 21 with inner classes: it uses JDK 17),
  `tools/make_package.sh`, `tools/make_hmgapi_mod.sh`. Keys: `~/hmg-private/keys`
  (`kilowatch.jks` for the APK, `kilowatch-mod.key` for the mod), CI secrets
  `KWT_KEYSTORE_B64`, `HMGAPI_MOD_KEY`.

## Open

- Calibrate the decoder from real logs. Done for driving and Level 2 AC (Ioniq 5 US 260903,
  2026-12-07: plug `STD_CHA`, charging `CHG_STS`, AC power `OBC_ACPWRDIS` 0.1 kW; `VCMS_V2LMODE`,
  `CHARGE_STATE` and the inlet types don't change). Still needed: DC, V2L, parked with climate.
- HMG-API side: named readings for charging (power, time left, limits, inlet, V2L) in
  HMG-API core, then reviewed commands; the mod reads the EV service directly until then.
