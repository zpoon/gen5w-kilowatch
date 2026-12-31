# The ambient light while charging: review (2026-12-30, for 0.2.4)

Nick's idea, after ccNC's: worth having without ccNC, and it has to stay out of the way of the other light mods. **Built on a branch, not on a car yet.**

## What it does

One switch, off by default. With the car on, in Park and charging:

- **Yellow** while it charges, **green** for the last 10 points to the limit. Never back to yellow.
- **Three slow blinks** when the limit is reached: at a fast charger you see it from your phone, before idle fees.
- Then the owner's own light again. Also when the charge stops short, at the plug, out of Park, with the car or the switch off.

No other colours, nothing to pick, nothing while driving. It can't work with the car off: the light is off then.

## What is sent

Not read in the car's own code: no firmware here. It rests on ccNC 2.1.2.1 (`GlowService`, `QuickAmbient`; MIT; its author's Ioniq 6) and on
HMG-API's tests on a US EV6 (`docs/vehicle-commands.md`, 5). To read in a stock Ioniq 5 before it leaves the branch: what else the settings app's
handler does on a colour, and whether `setSMLConfiguration`'s first value 5 is only the brightness.

| Call | Value | Why |
|---|---|---|
| `SCONTROL_SET_REQ` to the car's settings app, type and Color group (10753) as its own table has them | the key of one of its named colours | the way its own menu picks a colour; the car ignores any other RGB (EV6) |
| `VehicleInfoManager.setSMLConfiguration(5, n)` | 1 (off) and the owner's own level, 2-11 | the blinks |
| `VehicleInfoManager.setSMLRGB(r, g, b)` | only what the car had reported before | a custom colour back: the settings app may not know one picked elsewhere |

Reads: `SCONTROL_GET_REQ`, `requestSMLStatus()` (the answer is the broadcast `SML_STATUS_CHANGED`), the settings app's table, `getIGNStatus()`.

Not through `CarWriter`: these aren't charge settings. But "Let Kilowatch change charge settings" off stops it too, and gives the light back.
Risk: comfort only, nothing that moves or drives. The worst is a light left in our colour or dark, which the owner can change in the car's menu.
A charge is some 10 commands in all, never more than one a second.

## Staying out of the way

By what the light does, not by a list of mods, which would always be out of date:

1. **Watch first:** 10 s of the same colour, red/green/blue and brightness, or it's left alone for this charge.
2. **Let go at once:** a colour, a level or a red/green/blue we didn't send is someone else's. Not again until the next charge.
3. **Never put back over someone:** the owner's colour goes back only while the car still has ours.
   - Another colour was picked: that's the choice now, ours is forgotten.
   - Another level: that stays, only the colour goes back.
   - An app draws over our colour without picking one (Ambient Sound does): nothing is sent while it does. Ours is still the one chosen underneath,
     so the owner's goes back once ours has shown again for 10 s. Otherwise that app would give *ours* back when it ends.
4. **Ask right before every colour.** A choice made in the second between the answer and our command can still be lost.
5. **ccNC's own charge light on:** off, by name, as both would start in the same moment.
6. **As the HMG-API mod:** off for now. There the light is lent to one mod at a time (`vehicle-do ambient_light`), by RGB and with the owner asked first. Its own step.

Not solved: an app that sets one colour and then holds still looks like the owner. It's covered for the charge, then put back.

## The owner's light always comes back

What it was (colour, red/green/blue, level) is on storage before the first command, and forgotten only once the car reports it again. After a crash,
restart or update it goes back first. If the car doesn't take it: every 2 s four times, then once a minute. Off before: left off. Two custom
colours (779): left alone, as the car reports only one of them. Uninstalling in the middle of a charge would leave ours: the README's uninstall
steps (changes off first) cover it.

`tests/java/GlowTest.java`: every way out at every quarter second, the owner and other apps meanwhile, a car that doesn't answer or doesn't obey, 3,000 random charges.

## To see on a car

- [ ] **Whether the brightness report reaches an ordinary app.** HMG-API had to pass that broadcast on for its service. Without it nothing is ever sent, and Settings says "The car doesn't say what the light is".
- [ ] The names of the yellow and green on an Ioniq 5 (in the code: Freesia Yellow, Orchid Green), and how different they look by day.
- [ ] The blinks: seen, not annoying. Whether the light dims or is off in Park by day.
- [ ] A custom colour and a theme (Peaceful Forest) both come back exactly.
- [ ] Your own change in the car's menu while charging stays.
- [ ] With a light mod running: Kilowatch leaves it alone, and with it started mid-charge.
- [ ] The car off and on again while charging.

`commands.log` has a line for each step ("charge light: ...").
