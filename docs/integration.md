# Working with Kilowatch from another app

For apps on the same head unit, such as [ccNC](https://github.com/JacobPantuso/ccnc-gen5w). Nothing here needs root, a permission or any Kilowatch code, and all of it is safe to call when Kilowatch isn't installed.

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
| `stopped` | A charge was stopped from Kilowatch by lowering the limit |
| `changes_allowed` | The owner lets Kilowatch change charge settings |
| `live` | The car was read in the last minute. The fields below are only there when it's true |
| `battery`, `limit_ac`, `limit_dc`, `plugged`, `charging`, `fast`, `power_kw`, `power_estimated`, `minutes_left` | The charge |
| `last_charge_end`, `last_charge_kwh` | The last charge, -1 and `null` for none |

More fields may be added. None will change meaning without a new `api` number. Names of places, positions, drives and costs are never shared.

**Suggested use:** where `manages.off_peak` is true, show "Managed by Kilowatch tonight" with `line` beside the schedule. If the owner edits it anyway, just send it. Kilowatch will notice and let go.

## Asking Kilowatch to do something

Send a broadcast to `com.nemesis.kilowatch`. Kilowatch makes the same checks as its own buttons and shows what happened as the car's pop-up.

| Action | |
|---|---|
| `com.nemesis.kilowatch.action.PRECONDITION` | Starts or cancels warming the battery |
| `com.nemesis.kilowatch.action.FULL_CHARGE` | Charges to 100% once, then puts the limits back, or cancels that |
| `com.nemesis.kilowatch.action.SKIP_TONIGHT` | Smart charging leaves tonight alone |
| `com.nemesis.kilowatch.action.CHARGE_PORT` | Opens the charge port, or closes it (in Park) |
| `com.nemesis.kilowatch.action.OPEN` | Opens Kilowatch |

The first two take an optional boolean extra `on`: `true` only starts, `false` only cancels. Routines should always send it.

```java
c.sendBroadcast(new Intent("com.nemesis.kilowatch.action.FULL_CHARGE")
        .setPackage("com.nemesis.kilowatch").putExtra("on", true));
```

## Looking the same

With ccNC Home installed, Kilowatch takes its look, unless the owner switches it off in Settings > Changing settings:

- **Full screen**, with ccNC's status strip, back and home, and now-playing card. Kilowatch's tabs sit between them, as in ccNC's EV app.
- **Theme**: accent, background and wallpaper, light themes and Auto (day and night) included. Theme packs work too.
- **Font**: the one chosen in ccNC, narrowed slightly where it's wider than Kilowatch's.

It reads `theme`, `packs`, `file` and `userfont` from `content://dev.ccnc.home.theme`, and these from the installed `dev.ccnc.home` package, falling back to Kilowatch's own when one is missing:

| Asset | For |
|---|---|
| `ccnc/chrome/back.png`, `home.png` | The bar's icons (drawn by Kilowatch on light themes) |
| `ccnc/wallpaper/<name>.jpg` | The built-in themes' wallpapers |
| `fonts/<hyundai or kia>/` `sans_regular.ttf`, `sans_semibold.ttf`, `numeric_regular.ttf` | The built-in fonts |

Moving or renaming these changes how Kilowatch looks. The now-playing card shows only while `dev.ccnc.media` is installed.

Colours that mean something keep their hue: green for better, amber for worse. Kilowatch draws its own bars, so a change to ccNC's Chrome doesn't reach it by itself.
