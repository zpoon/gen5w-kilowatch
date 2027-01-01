# Smart charging

![Tonight's plan: on its own, the battery sits at 80% for almost 10 hours; with Smart charging it charges just in time to 65%](mockups/tonight.png)

Kilowatch learns your routine from when you plug in and unplug at each of your places: when you usually leave (per day of the week), how fast each place charges, and how much a usual day out takes. Then, each part with its own switch in Settings > Smart charging (all off until you turn them on):
- **Ready just in time:** the car waits, and charging ends 30 minutes before you usually leave, instead of the battery sitting full all night. It uses the car’s own off-peak schedule, so it works while the head unit sleeps, and stays inside off-peak hours you’ve set yourself (finishing before they end, when the charge fits). Below a level you choose (30 to 80%) it never holds the charge back: the car charges as it would without Kilowatch (right away, or in your own off-peak hours). It holds back only at Home (your first place), since a shared or public charger may end an idle session or charge idle fees.
- **Your charger’s speed:** Kilowatch learns it from your charges, or type what the charger or car shows (*Set charger speed*) and it plans with that, charging losses taken off.
- **Just enough for tomorrow:** the AC limit goes down to what that day usually takes plus a margin (+20, 30 or 40%), or the car doesn’t charge at all when the battery already covers it.
- **Warm the car before I leave:** on cold nights (below 50°F, 32°F, or always), a departure with climate at your usual time and the temperature you choose, with defrost below freezing, so the car warms up from the wall.
- **Tonight’s plan** shows the night as a picture: what the car would do on its own next to what Smart charging set, and how much less time the battery waits charged.

## Choosing the departure source

**Learn** uses your history of plug-ins and departures at your saved places to estimate your departure times.

**Departure Schedule** uses the car’s two departure slots at Home. When Kilowatch sees you shift into Park, it calculates the plan and can save delayed charging hours or a temporary hold before you plug in. If it misses the shift, it still plans at plug-in. Charge Now and Specific Profile wait for plug-in.

Tonight’s Plan shows **Schedule set** when the saved hours and mode match the plan. **Schedule not set** means the plan is a preview or the saved settings differ. **Unconfirmed** means the car has not reported enough information to check. Saved hours alone cannot guarantee charging will start or stop.

## Restoring your settings

- **Your own settings come back** when you unplug or leave, or when you switch a part off. Anything you change by hand overnight stays as you set it.
- **Built not to leave you short:**
  - **Skip tonight**, on the Charging page while the car waits or has stopped at tonight's lower limit, puts your own schedule and limit back at once (leaving early, an unplanned trip).
  - Raise the limit after it planned (by hand, a preset, *100% once*) and it plans again for the new limit.
  - If a night ends well short of its plan (a charger that didn't start, slower charging than learned), *Ready just in time* pauses at that place until you resume it in Settings.
  - The warm-up is only set while plugged in, or at 50% or more, since unplugged it runs on the battery.

While the car waits, the Charging page shows the planned start or hold status.

![Smart charging waiting: starts 4:40 AM, ready by 7:10 AM, with Skip tonight](mockups/smart-waiting.png)

![Settings > Smart charging: tonight's plan, ready just in time and just enough for tomorrow](mockups/smart-charging.png)
