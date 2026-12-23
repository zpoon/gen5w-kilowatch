# Carryover: starting climate from a Gen5W head unit, and waking the car

State as of 2026-12-23. Written for an LLM (or person) picking this up cold.
Labels: **[seen]** = observed in logs on the test car. **[code]** = read from the stock firmware, not observed. **[guess]** = inference, not proven.

## Goal

Start cabin climate at a set time on a parked, switched-off, unplugged car, from the head unit alone: no phone, no Bluelink subscription.

**Status:** climate start and stop work while the car's CAN bus is awake. Scheduled starts don't, because our wake timer wakes only the head unit and the car's bus stays asleep.

**The open question: what makes the bus wake up?**

## Setup

- Test car: 2023 Hyundai Ioniq 5 SEL, US, firmware 260903, no Bluelink subscription. All "seen" results are from this one car.
- Head unit: Hyundai/Kia/Genesis Gen5W, Android 4.4 (Dalvik), Telechips SoC. Root and packages through NEMESIS.
- App: Kilowatch, github.com/zpoon/gen5w-kilowatch, branch `timed-climate` (PR #50). Main files: `ClimateTimer.java`, `core/ClimateRun.java`, `core/ClimateTest.java`. Full history: `notes/vehicle-commands.md`, "Timed climate".
- MICOM: the microcontroller that owns head-unit power and the link to the car's buses. Android reaches it through stock services.
- IG3: the car's power/network state that brings up the EV-side computers with the car off.

## How the head unit wakes and sleeps

- The MICOM cuts head-unit power about 3-5 min after the car goes off. Every wake is a cold boot. The clock reads 2015 for roughly the first 15-24 s. **[seen]**
- After a timer wake it went down again about 3 min 15 s after boot, twice. **[seen]**
- Start reason: `ISystemService.getMicomBootMode()`. Known values: 1 normal, 2 door unlock, 3 burglar alarm, 5 SMS, 8 charging, 13 trunk, 15 battery status alarm (the car's own 12 V check), 18 download reservation (our timer).
- After parking, the car wakes the head unit itself with reason 15 about every 30 min, four times (about 2 h), then stops. On each, stock software turns IG3 on about 15 s after boot and off about 20 s later. **[seen]**
- Power state: `IMicomPowerService.getPowerStatus()`. Seen: 0 on, 2 then 6 after switching off, 7 then 255 just before the power cut.
- An emulated EV6 MICOM (go-micomd, below) puts the CAN bus to sleep 180 s after the car goes off. Our logs fit: stock sends its IG3 "off" about 190 s after IG3 drops. **[guess for this car]**

### Wake timer

- `ISystemService.setDownloadReservationWithMinute(boolean on, int hour, int min)`; MICOM function `0x018d`. Boots with reason 18. **[seen]**
- The stock update app caps it at 15 h. There is one timer, shared with that app: only clear it if you set it.
- It runs late: set for 4 min, boot came 4 min 51 s and 6 min 53 s after it was last set. Setting it again every minute while the unit is up keeps it close.
- One timer set 5 s before the power cut (power state already 7) never fired. Fixed since by not setting it at 7 or 255; not retested.
- Two timer wakes in a row have never been seen to work. Unknown whether that's the bug above or a real limit.

## What works: the call sequence

All by reflection on stock services, no permission checks met.

1. Bus wake request, then status request, on `IBCMService`: `requestPreCranking(true)`, `requestVehicleStatusReq((byte) 1)`. Neither is known to be needed.
2. IG3 on:
   - `tm_hscan_service` (`com.hkmc.telematics.hscan.tm_interface.ITM_HSCANService`): `sendIG3RlyMode((byte) 0)`, then `requestTMUIG3DrvState(1)`
   - HEV service (`com.hkmc.hev.IHEVService`): `reqEVIG3Change(true)`
3. Wait for `IHEVService.getLastIGN3Status()` to be true. When the bus is awake it takes under 1 s.
4. Check: not READY, in Park, no fault, enough battery.
5. Start: `ITM_HSCANService.requestImmediatelyAirCon(1, 0, temp, defrost)`. `temp` 6-26 = 62-82 °F.
6. Running when `getAirConOnOffStatus()` is 1-10 (blower level).
7. Stop: `requestImmediatelyAirCon(1, 1, 0, false)`, then `requestImmediatelyAirCon(0, 1, 0, false)`.
8. IG3 off: `reqEVIG3Change(false)`, about 1 s later `sendIG3RlyMode(0)` and `requestTMUIG3DrvState(0)`.

Notes:
- `[onEVIG3Responded] IG3TMUControlPin: 0` appears on success and failure alike. Ignore it.
- `sendIG3RlyMode` and `requestTMUIG3DrvState` are CAN messages (TMU1) sent by the MICOM, so something on the bus must be awake to act on them.
- Never call `requestStartEngine`.

## Results

| Situation | Reason | IG3 request | Climate |
|---|---|---|---|
| 43 s after switching off | 2 | On within 1 s | **Ran 2 min, stopped cleanly**, heard outside, power reading rose steadily |
| Car's own 12 V check, about 54 s after boot, 19 s after stock released IG3 | 15 | On within 1 s | Not tried |
| Same kind of wake, 5 min 47 s after boot | 15 | Failed (relay modes 0, 3, 1) | - |
| Our timer, 3 min after boot | 18 | Failed (mode 3) | - |
| Our timer, about 28 s after boot | 18 | Failed (0, 3, 1) | - |
| Our timer, with the direct wake request below | 18 | Failed (0, 3, 1) | - |

After a timer wake every EV signal reads 0 and the body bus reports `BCAN_VALID 0`, repeatedly. After a normal start it reports 1 at once. So the MICOM is answering, and says the bus is down. **[seen]**

## Ruled out

- **The request's form.** The same request works with the bus awake.
- **Asking too late after our timer.** It fails within 30 s of boot too.
- **A subscription.** Not needed for IG3 or climate.
- **Something extra in the Bluelink app.** Its climate start sends the same three IG3 calls and the same climate call. **[code]**
- **`requestPreCranking`.** While the bus is asleep `BCMService` drops it ("Not Support MMCAN", `isSupportMMCAN()` false). The identical message sent directly, `IHscanMicomService.sendPacket(0xC1, 0x44, 0, 0x44, 7, {1})`, as stock `FindMyVehicle` does, went out 6 times over 27 s with no effect. **[seen]**
- **`requestVehicleStatusReq(1)`.** Not dropped, no effect on a sleeping bus. **[seen]**

## Working theory

The MICOM decides whether to bring up the bus from the start reason: yes for 15, presumably for 5 (Bluelink's SMS), no for 18. **[guess]** No log of a reason 5 start exists yet.

## Next steps

1. **Ask the go-micomd author** (github.com/W-Floyd/go-micomd, MIT, LLM-generated by its own account; includes facts from an emulated EV6 MICOM firmware): does the MICOM start CAN depending on the boot reason, and can any SoC message wake the bus?
2. **Get a reason 5 log.** Either a Bluelink subscriber running the build starts climate from the phone after an hour parked, or an ordinary text is sent to the car 10-20 min after switching off (needs the car's number and an active SIM).
3. **Test the car's departure schedule as the waker** (`setDepartTimeNClimateSet`): does the car wake its own bus at the set time while unplugged? Long shot.
4. **Retest two timer wakes in a row** with the fix.
5. **Try climate during a reason 15 wake.** IG3 works there; climate is untested.

Useful logs, all in Kilowatch's export: `power.log` (starts, reasons, power state, bus flag), `wake.log` (IG3 and body bus log lines), `commands.log` (every call), `signals.csv`.

## What a scheduled wake can do today

With IG3 off, Android, apps and storage run normally **[seen]**. Wi-Fi, cellular and GPS should not depend on IG3 but are untested in this state. Live battery, range and charging data read 0. Jobs over about 3 min are unproven; `IMicomPowerService.requestPwrKeepStart(3)` is meant to hold power, how long is unknown.

A shared scheduler for this, Nightshift (github.com/zpoon/gen5w-nightshift), exists but hasn't run on a car.

## Rules for this project

- Vehicle commands only through the stock services, each reviewed first and approved by the owner. The one raw MICOM message above is the only exception; don't add others or build a general raw sender.
- Don't use the update reservation (`0x0157`) or sleep/next-boot control (`0x0167`) as wake tricks: they arm firmware-update boots.
- Always put things back: climate off, IG3 off, timer cleared, on every exit path.
- Never log raw MICOM frames, VIN, serials, phone numbers or location. Some frames contain the VIN.
- No manufacturer files in the repo.

## What `requestPreCranking` really is (firmware, 2026-12-23)

- One byte to the MICOM: `c1 44 00 44 07 [01]`, "set the body-CAN signal `C_PreCrankReq` to 1". It starts nothing itself. **[code]**
- Stock software uses it as a "get ready" before remote body commands: lock/unlock, remote engine start/stop, hazard/horn, windows, steering heat, digital key.
  Each sends it once, waits 1 s, then sends the real command. The Bluelink app also sends it before a status refresh and a charge-door command. **[code]**
- `FindMyVehicle` calls the same message `requestBcanWakeUp`, and sends it again if nothing answers. So waking the body bus is what it's meant for. **[code]**
- **Bluelink's own climate start doesn't use it** (`a/b/w`, `IG3Checker`, `util/az`): it goes straight to IG3. So on a Bluelink start something else has woken the car. **[code]**
- `isSupportMMCAN()` is true only once the MICOM's validity reply has byte 2 = 1. Without it stock sends the real command with no pre-crank first.
- `TMUService.requestPreCranking` is another message (`c5 4b 00 4b 21`), only for head units whose product name says "cs". Not these cars. **[code]**
- Not known: what the MICOM does with it while its own CAN is down. It answered "BCAN_VALID 0" and nothing woke after 6 of them **[seen]**. Only its firmware can say.
- An Ioniq 6 owner starts climate the same way right after locking, head unit still on, and needs the same IG3 request 3 times.

## Wire recordings of Bluelink commands (2026-12-23)

Source: github.com/tylerharvey/Ioniq5_CAN (MIT), `CAN_logs/WiCAN_MITM`: a recorder between an Ioniq 5's head unit and the car, so each side's messages can be told apart. Read by us; the message meanings are our reading, matched to the stock code's order and timing.

- **Climate start:** the head unit sets one bit in 0x4F1 (byte 2, 0x10). The EV computers appear on the bus 0.07-0.08 s later (5 of 5 climate recordings that show it). About 1 s after the bit, 0x4A2 carries the climate command. No burst before it, so no `requestPreCranking`, as the code said. **[seen]**
- So 0x4F1's bit is most likely `requestTMUIG3DrvState(1)`. It stays on about 8 s, then goes off; the EV computers stay on after that. **[guess for the name]**
- **Remote lock/unlock:** a first burst in 0x4A2 (byte 4, 0xC3 -> 0x43 for 0.12 s), then the real command 1.0 s later: the order and gap of `requestPreCranking`. Nothing new appears on either car bus in that second; the EV computers come up about 0.08 s after the real command (3 of 3). So with the network awake the pre-crank does nothing visible. **[seen; that the burst is the pre-crank: guess]**
- **Going to sleep:** two recordings end the same way: the car side's 0x516 and 0x561 change state, then both sides fall silent together. It looks like the car's gateway decides and the head unit follows. **[guess]**
- **Not in any recording:** a wake from silence. In every one the network is already awake at the first message. A recording started before a Bluelink climate start on a car asleep for hours would show which side speaks first, which is the open question.

## What wakes the car, seen from the wire (2026-12-23)

Sources: github.com/tylerharvey/egmpdbc (branch `testing`, `ioniq5-2022.dbc`, notes on 0x4F1) and github.com/L1Z3/wicant-i-precondition (branch `feat/remote-commands`, `main/climate.c`). Their tests, on an Ioniq 5; not repeated by us.

- **Ordinary head-unit traffic wakes the car.** Their hardware put the head unit's own 0x4F1 status message (`00 C0 00...`, 8 bytes) on the car's side of M-CAN once a second; after the fifth the car woke, 3 of 3. One message, a quick burst of three, or a 2-byte version didn't. It slept again about 2 min later.
- **A Bluelink climate start on a sleeping car:** the head unit's 0x4F1 goes from F0 (idle) to C0 for 3.0 s, then the 0x4A2 burst we take for `requestPreCranking`, then D0 (the network request). So the head unit does speak on a sleeping bus after a Bluelink start.
- **Correction:** the section above says Bluelink's climate start doesn't use `requestPreCranking`. That holds for an awake car; on a sleeping one the burst is there. It comes after 3 s of ordinary traffic, so it still isn't what wakes the car.
- **What this says about our timer:** after reason 18 we asked for the network for 21 s, then released it (which should read C0) with the head unit up for about 2 min more, twice; the car stayed asleep both times. If the MICOM had been sending its normal 0x4F1, that should have woken it. So after our timer the MICOM most likely isn't sending on M-CAN at all, and no request from Android can get out. **[inference]**
- **The question is now:** what makes the MICOM switch its CAN on? The start reason (5, 15 yes; 18 no) is still the best guess.
- **To settle it:** record the wire during one of our timer starts: silent, F0 or C0.
- **12 V:** they saw a start accepted but climate not come on at 12.0-12.1 V; at 12.7 V and up it did. Check the 12 V level when a start fails.
- **Hardware way round (untested):** their adapter could wake the car, then Kilowatch asks for climate as it does today.
