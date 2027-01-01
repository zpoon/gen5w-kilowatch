# Working with Kilowatch from another app

For apps on the same head unit, such as [ccNC](https://github.com/JacobPantuso/ccnc-gen5w). Nothing here needs root, a permission or any Kilowatch code, and all of it is safe to call when Kilowatch isn't installed.

## In ccNC

From ccNC 2.1.2.1, Kilowatch shows up in ccNC by itself, through [ccNC's extensions](https://github.com/JacobPantuso/ccnc-gen5w/blob/release/2.1.2.1/docs/EXTENSIONS.md). Nothing appears until the owner adds it.

| | |
|---|---|
| **Widgets** (Home, Quick Control) | **EV Charging:** the level, what the charge is doing or when it starts, with up to three buttons: Open Port or Close Port (in Park, unplugged), Warm Up (the battery), 100% Once and Skip Plan (tonight's, plugged in). **Energy Use:** what the car uses now ("Recovering" while slowing down gives energy back), and this drive's efficiency |
| **Steps** | Precondition Battery (On/Off), Full Charge Once (On/Off), Skip Smart Charging Tonight, Charge Port (Open/Close) |
| **Conditions** | Smart Charging Is Waiting, Charge Limit Is Reached, Battery Is Cold (below 50°F / 10°C), Battery Is Being Warmed, Full Charge Is Set, Charge Port Is Open |
| **Triggers** | Charge Finished, Charge Stopped Early |

Every step makes the same checks as Kilowatch's own buttons, and needs "Let Kilowatch change charge settings" on. The charge port only moves in Park, and closes only while the car reports it open and nothing is plugged in.

The rest of this page is for other apps, or for more than the extension gives.

## Why

Kilowatch and other apps change the same settings in the car: off-peak hours, charge limits, departures and preconditioning. The car keeps one of each and doesn't say who set it. So:

- **Kilowatch never undoes a change made elsewhere.** If off-peak hours change while Smart charging's plan is in the car, it stops planning until the car is next unplugged, and puts back only what is still its own. The same goes for limits and departures.
- **Kilowatch says what it's looking after**, so another app can show that before the owner changes it.

## Reading what Kilowatch is doing

`content://com.nemesis.kilowatch.share/status` returns one row with two columns: `api` (1) and `json`. Register a `ContentObserver` on it to hear about changes.

```java
static JSONObject kilowatch(Context c) {
    Cursor q = null;
    try {
        q = c.getContentResolver().query(Uri.parse("content://com.nemesis.kilowatch.share/status"), null, null, null, null);
        return q != null && q.moveToFirst() && q.getInt(0) == 1 ? new JSONObject(q.getString(1)) : null;
    } catch (Throwable t) {
        return null;   // not installed
    } finally {
        if (q != null) q.close();
    }
}
```

Call it off the UI thread: the first query may have to start Kilowatch.

| Field | |
|---|---|
| `manages.off_peak` | Smart charging's plan is in the off-peak schedule right now |
| `manages.limit_ac` | The AC limit is lowered or raised for now, and goes back later |
| `manages.departure` | One of the two departures is Smart charging's warm-up |
| `manages.precondition` | Kilowatch asked the car to warm the battery |
| `tonight` | `null`, or `start`, `end`, `leave` (ms, -1 for none), `limit` (%), `warm` |
| `title`, `line` | Two short lines for a card, like "Charges at 2:10 AM" and "To 80% by 6:30 AM" |
| `full_charge` | `none`, `once` or `monthly` |
| `precondition` | `off`, `starting`, `on` or `stopping` |
| `stopped` | A charge was stopped from Kilowatch, until it's resumed or the car is unplugged (`manages.limit_ac` is true if that lowered a limit) |
| `changes_allowed` | The owner lets Kilowatch change charge settings |
| `live` | The car was read in the last minute. The fields below are only there when it's true |
| `battery`, `limit_ac`, `limit_dc`, `plugged`, `charging`, `fast`, `power_kw`, `power_estimated`, `minutes_left` | The charge |
| `last_charge_end`, `last_charge_kwh` | The last charge, -1 and `null` for none |

More fields may be added. None will change meaning without a new `api` number. Names of places, positions, drives and costs are never shared.

**Suggested use:** where `manages.off_peak` is true, show "Managed by Kilowatch tonight" with `line` beside the schedule. If the owner edits it anyway, just send it. Kilowatch will notice and let go.

## Asking Kilowatch to do something

Send a broadcast to `com.nemesis.kilowatch`. Kilowatch makes the same checks as its own buttons.

| Action | |
|---|---|
| `com.nemesis.kilowatch.action.PRECONDITION` | Starts or cancels warming the battery |
| `com.nemesis.kilowatch.action.FULL_CHARGE` | Charges to 100% once, then puts the limits back, or cancels that |
| `com.nemesis.kilowatch.action.SKIP_TONIGHT` | Smart charging leaves tonight alone |
| `com.nemesis.kilowatch.action.OPEN` | Opens Kilowatch. Already on screen, it goes back to what was there before |
| `com.nemesis.kilowatch.action.OPEN_ENERGY` | The same, on the Energy page |
| `com.nemesis.kilowatch.action.CHARGE_PORT` | Opens the charge port, or closes it (in Park; closes only unplugged) |

| Extra (boolean) | |
|---|---|
| `on` | `PRECONDITION` and `FULL_CHARGE`: `true` only starts, `false` only cancels. `CHARGE_PORT`: `true` only opens, `false` only closes. `OPEN` and `OPEN_ENERGY`: with it they only open. Without it they toggle, so routines should always send it |
| `quiet` | `true`: no pop-up from Kilowatch, for an app that shows the answer itself |

**The answer.** Send it as an ordered broadcast to hear how it went. The result code is 1 for done or 0 for not done, as between ccNC's own apps, and the result data is a sentence to show, like "Switch the car on (READY) first." Asking for something that's already so counts as done. If the code comes back as you set it (-1 here), Kilowatch isn't installed or didn't answer.

```java
Intent i = new Intent("com.nemesis.kilowatch.action.PRECONDITION").setPackage("com.nemesis.kilowatch")
        .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
        .putExtra("on", true).putExtra("quiet", true);
c.sendOrderedBroadcast(i, null, new BroadcastReceiver() {
    @Override public void onReceive(Context x, Intent r) {
        int code = getResultCode();        // 1 done, 0 not done, -1 no answer
        String said = getResultData();
    }
}, handler, -1, null, null);
```

An answer can take a few seconds: with `on`, `PRECONDITION` waits up to 7 s for a first reading, so a routine that runs as the car is switched on works. "Done" means Kilowatch took it on: the car can take two minutes to start warming (Kilowatch asks again if it doesn't), and `precondition` in the status then goes from `starting` to `on`.

## Hearing that a charge ended

Kilowatch sends `com.nemesis.kilowatch.event.CHARGE_ENDED` about a minute after charging stops with the cable still in:

| Extra | |
|---|---|
| `reason` (String) | `complete`: it reached its limit. `short`: it stopped before that, by the charger, the car or the end of the off-peak hours. `stopped`: someone stopped it in Kilowatch |
| `battery` (int) | The level, % |
| `limit` (int) | The limit, %, -1 if not known |
| `fast` (boolean) | A DC charge |

Register for it in code or in the manifest. It isn't sent when the cable is pulled first, or for a charge that ended while the head unit was off: `last_charge_end` in the status tells about those.

**As conditions in a routine**, read the status: `manages.off_peak` (Smart charging is holding tonight's charge), `tonight`, `full_charge` and `precondition`.

## Looking the same

With ccNC Home installed, Kilowatch takes its look, unless the owner switches it off in Settings > Changing settings:

- **Full screen**, with ccNC's status strip, back and home, and now-playing card. Kilowatch's tabs sit between them, as in ccNC's EV app.
- **Theme**: its accent, background and wallpaper, light themes and Auto (day and night) included. Theme packs work too. An accent picked separately from the theme isn't used yet. The car on the main screen keeps Kilowatch's own colours in every theme, as they say what it's doing: grey unplugged, pale blue waiting, cyan charging, amber fast charging, V2L or warming the battery.
- **Font**: the one chosen in ccNC, narrowed slightly where it's wider than Kilowatch's.

It reads `theme`, `packs`, `file` and `userfont` from `content://dev.ccnc.home.theme`, and these from the installed `dev.ccnc.home` package, falling back to Kilowatch's own when one is missing:

| Asset | For |
|---|---|
| `ccnc/chrome/back.png`, `home.png` | The bar's icons (drawn by Kilowatch on light themes) |
| `ccnc/wallpaper/<name>.jpg` | The built-in themes' wallpapers |
| `fonts/<hyundai or kia>/` `sans_regular.ttf`, `sans_semibold.ttf`, `numeric_regular.ttf` | The built-in fonts |

Moving or renaming these changes how Kilowatch looks. The now-playing card shows only while `dev.ccnc.media` is installed.

Colours that mean something keep their hue: green for better, amber for worse. Kilowatch draws its own bars, so a change to ccNC's Chrome doesn't reach it by itself.
