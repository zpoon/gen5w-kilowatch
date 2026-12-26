# Kilowatch in Home Assistant

Kilowatch sends your car's charging status to Home Assistant over MQTT. The sensors appear by themselves: battery, charging power, range, energy, costs and more, ready for dashboards and automations.

It only sends. Home Assistant can't change anything in the car this way.

![Settings > Remote access > Home Assistant, connected](mockups/settings-home-assistant.png)

## Before you start

- **Home Assistant** on your home network.
- **The head unit on the same Wi-Fi.** Kilowatch connects to Home Assistant directly, without a cloud, so it sends only while it's on your home network.

> [!NOTE]
> While the head unit is connected to Wi-Fi, wireless CarPlay and Android Auto can drop every minute or two. You may want to connect it only at home. Don't use NEMESIS's *Use Telematics Internet* for this: the car's SIM is only for the manufacturer's own services.

## 1. Set up MQTT in Home Assistant

Already have an MQTT broker? Skip to step 2.

1. Install and start the **Mosquitto broker** app (called an add-on in older versions).
2. Go to **Settings > Devices & services**. Home Assistant usually offers **MQTT** there: add it. If not, choose **Add integration** and search for MQTT.
3. In the Mosquitto broker's **Configuration**, add a login for the car, then restart the broker:

```yaml
- username: kilowatch
  password: a-password-you-choose
```

Don't use `homeassistant` or `addons` as the user name: Mosquitto keeps those for itself.

## 2. Connect the car

In Kilowatch, open **Settings > Remote access > Home Assistant** and fill in:

| Field | What to enter |
|---|---|
| **Broker** | Home Assistant's address as numbers: in Home Assistant, **Settings > System > Network**. Names such as `homeassistant.local` don't work on the head unit |
| **Port** | `1883` |
| **User name**, **Password** | The login from step 1 |
| **Topic** | Leave it at `kilowatch` |
| **Send every (s)** | `60`: how often it sends when nothing has changed. Changes go out sooner |

Then switch on **Send to Home Assistant (MQTT)**. The status should say **connected**. Tap **Send test** to send right away.

Reserve Home Assistant's address in your router so it doesn't change.

## 3. Find your sensors

Go to **Settings > Devices & services > MQTT** and open the **Kilowatch** device.

| Sensor | Values |
|---|---|
| Battery | % |
| Charging state | `ac`, `dc` (fast charging), `waiting` (plugged in), `done`, `stopped`, `v2l`, `idle` (parked, using power), `unplugged` |
| Charging power | kW, while charging. Can be an estimate on a fast charger |
| Time to limit | Minutes, while charging |
| AC charge limit, DC charge limit | % |
| Range, Odometer | Miles or km, as the car shows |
| Energy this session | kWh, while charging |
| Energy this month, Charging cost this month | kWh into the battery, and in your own currency (AC counts charging losses) |
| Energy in free hours this month | kWh, if one of your places has free hours |
| Battery temperature (lowest cell), Outside temperature | Home Assistant shows them in your unit |
| Driving efficiency | mi/kWh or kWh/100 km |
| Last drive | When it ended |
| Last drive to, distance, time, energy, cost | The name of the place, miles or km, minutes, kWh, your own currency |
| Last drive efficiency | mi/kWh or kWh/100 km |
| Last drive against usual | %: more energy than your usual is plus, less is minus |
| Last drive, from how it was driven | %: the part of that from speed, starts and stops. Only on a regular trip |
| Last drive energy recovered | kWh, from slowing down |
| Driven this month, Driving energy this month | Miles or km, and kWh |
| Usual next trip, Battery for the usual next trip | Where you usually go next from here, and the % it takes there and back |
| Smart charging | `off`, `on`, or `planned` for tonight |
| Smart charging starts, ready by | Times, while something is planned |
| Battery health | %, on cars that report it |
| Charge port door | `open` or `closed` |
| Place | The name of the saved place the car is at. Your position is never sent |
| Preconditioning | `off`, `starting`, `on`, `stopping` |
| Full charge | `none`, `once`, `monthly` |

A sensor says *unknown* when the car has no value for it right now, such as power while it isn't charging.

## When the car is asleep

The head unit sleeps when the car is off, and most charging happens then. Home Assistant keeps the last values until it wakes and is back on your Wi-Fi. So a charge that ran overnight usually shows up when you next get in the car.

To see how old the values are, add this to Home Assistant's `configuration.yaml` and restart it:

```yaml
mqtt:
  sensor:
    - name: "Last update"
      unique_id: kilowatch_last_update
      state_topic: "kilowatch/status"
      device_class: timestamp
      value_template: "{{ as_datetime(value_json.time / 1000) }}"
      device:
        identifiers: ["kilowatch"]
        name: "Kilowatch"
```

## Ideas

Replace `notify.mobile_app_your_phone` with your own, and check the sensor names on the device page.

**Remind me to plug in.** At 9 PM, if the car was last seen at home, unplugged and below 40%:

```yaml
alias: Plug in the car
triggers:
  - trigger: time
    at: "21:00:00"
conditions:
  - condition: state
    entity_id: sensor.kilowatch_place
    state: "Home"
  - condition: state
    entity_id: sensor.kilowatch_charging_state
    state: "unplugged"
  - condition: numeric_state
    entity_id: sensor.kilowatch_battery
    below: 40
actions:
  - action: notify.mobile_app_your_phone
    data:
      message: "The car is at {{ states('sensor.kilowatch_battery') }}% and not plugged in."
```

If you plug in after the head unit has gone to sleep, Home Assistant doesn't know yet and reminds you anyway.

**Tell me when a charge ends** while the head unit is awake, for example when you wait in the car:

```yaml
alias: Car finished charging
triggers:
  - trigger: state
    entity_id: sensor.kilowatch_charging_state
    from: ["ac", "dc"]
    to: ["done", "stopped"]
actions:
  - action: notify.mobile_app_your_phone
    data:
      message: "Charging ended at {{ states('sensor.kilowatch_battery') }}%."
```

**Not enough for tomorrow.** At 8 PM, if the car can't make its usual next trip with 15% to spare:

```yaml
alias: Charge for tomorrow
triggers:
  - trigger: time
    at: "20:00:00"
conditions:
  - condition: state
    entity_id: sensor.kilowatch_charging_state
    state: "unplugged"
  - condition: template
    value_template: >
      {{ has_value('sensor.kilowatch_battery_for_the_usual_next_trip') and
         states('sensor.kilowatch_battery') | float(100) <
         states('sensor.kilowatch_battery_for_the_usual_next_trip') | float(0) + 15 }}
actions:
  - action: notify.mobile_app_your_phone
    data:
      message: "The car may need a charge before {{ states('sensor.kilowatch_usual_next_trip') }}."
```

**Energy dashboard.** Go to **Settings > Dashboards > Energy**, and under individual devices add **Energy this month**. A charge is counted when Kilowatch logs it, so an overnight charge can show in the hour the car woke up. If your charger already reports its energy, use that instead, or it's counted twice.

## Backups

Home Assistant isn't a place for backups: Kilowatch only sends to it, so it can't get anything back. Home Assistant does keep its own history of the sensors. For a copy you can restore, use a USB drive or [your own server](../server/README.md): Settings > Backup in the car.

## If something doesn't work

| Status in the car, or what you see | What to do |
|---|---|
| **user name or password** | The login doesn't match the broker's. Type both again, and restart Mosquitto after changing its logins |
| **error: ... refused**, or **timed out** | Check the address and port, that Mosquitto is running, and that the head unit is on the same Wi-Fi, not a guest network |
| **connected**, but no Kilowatch device | In Home Assistant's MQTT options, discovery must be on, with the prefix `homeassistant` |
| **connected**, but nothing is sent | Kilowatch waits for its first reading from the car. Switch the car on |
| The values are old | The head unit is asleep or off Wi-Fi. That's normal |
| A sensor stays *unknown* | The car doesn't have that value right now, or your car doesn't report it |

After an error, Kilowatch tries again every 30 seconds.

To see exactly what arrives, open the MQTT integration's **Configure** page and listen to `kilowatch/#`.

**Two cars:** not supported yet. Both would use the same sensor names, even with different topics.

**To remove it:** switch it off in the car, then delete the Kilowatch device under the MQTT integration.

Still stuck? [Open an issue](https://github.com/zpoon/gen5w-kilowatch/issues) with the status shown in the car.
