# Stop and resume from Home Assistant (planned for 0.1.3)

Owner's call, 2026-12-23. Not built. Today MQTT only publishes; this would be its first way in.

**Scope:** stop and resume a charge, nothing else. No limits, schedules, climate or charge port.

## How

- The same path as the remote page: `CarWriter.stop` / `resume` (since 0.2.0 on AC the car's own stop and start, `core/ChargeSwitch`; else `core/Stop`). No new setter.
- Two Home Assistant buttons by discovery (`homeassistant/button/kilowatch_stop|resume/config`), command topic `<topic>/command`,
  payload `stop` or `resume` exactly; anything else is ignored.
- The answer ("Charging stopped at 70 %...", or why not) as a sensor, and `stopped` in the status so a card can show Resume.
- `core/Mqtt` needs SUBSCRIBE, reading incoming PUBLISH, PINGREQ, and a last will for availability (`<topic>/available`: online/offline).
  One thread reads and writes today, with a 5 s read timeout; keep-alive is met only by publishing.

## Rules

- Its own switch, off by default, separate from the remote page's `remoteStop`; also needs "Let Kilowatch change charge settings".
- Only with an MQTT user name and password set. The connection isn't encrypted: home network only, and the guide says so.
- Retained commands are dropped (retain flag), QoS 0 and a clean session, so nothing waits for the car. Commands in the first seconds
  after subscribing are dropped too.
- At most one command every 60 s and 6 an hour; the rest are refused, logged and answered.
- Every command and refusal in `commands.log`, "by Home Assistant".
- Switching it off removes the buttons (empty discovery messages) and unsubscribes.

## Limits to tell owners

- The head unit is often off during a charge: then the buttons are unavailable. For cheap hours, the car's own off-peak schedule or
  Smart charging is the right tool.
- On DC, or if the car doesn't take the stop: not below 50 %, the car's lowest limit, and the stop is a lowered limit. It goes back on Resume, or by itself after unplugging (as with the remote page), if the head unit is awake then.

## To test

- Off-car: a stand-in broker; retained, stale, malformed, repeated and wrong-topic messages; a broker that drops out; the last will.
- With Smart charging holding a lower limit, a full charge under way, and a place sent on arrival (`tests/test_smart.sh`).
- On a car: stop, resume, unplug while stopped, and the head unit going off while stopped.
