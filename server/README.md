# Kilowatch Cloud

Keeps your car's charging status, its sessions and any stop/resume you ask for, so your
phone can see the car while its head unit is asleep. One Python file, standard library
only, sqlite. Two ways to use it:

- **Kilowatch Cloud (hosted):** sign up, subscribe ($15 a year), link the car. Nothing to run.
- **Self-hosted:** the same server on your own machine (Docker, a Raspberry Pi, a NAS),
  one owner account, no payments.

## What it can and can't do

- The car sends its status while the head unit is awake and online (the head unit's Wi-Fi
  client on a network with internet). The page then shows those values with "last heard
  from ...", also once the car is asleep.
- **Stop / Resume charging** from the page waits for the car's next check-in: it can't reach
  a sleeping head unit. It runs only if the owner allowed it on the car (Kilowatch › Remote).
  Stopping lowers the charge limit (the car then ends the charge); Resume puts it back.
- The server never gets the car's location (places and geofences stay on the car), its VIN,
  or its raw signals: only the decoded charging values the page shows.

## Self-hosted

```
cd server && docker compose up -d        # or: KW_MODE=self python3 kilowatch_cloud.py
```

Open `http://<machine>:8080`, create the owner account, press **Link a car** and type the
code on the car (Kilowatch › Remote › Cloud › Link, server address `http://<machine>:8080`).
Data is in `./data/kilowatch.db`. Reaching it from outside your home: put it behind HTTPS
(Caddy, Tailscale Funnel, a reverse proxy); the car accepts `https://` and `http://`.

## Hosted (maintainer)

1. Lemon Squeezy: a product "Kilowatch Cloud" with a yearly subscription variant ($15).
   Copy its checkout link (Share › Checkout URL) to `LS_CHECKOUT_URL`.
2. Lemon Squeezy › Settings › Webhooks: URL `https://<app>.fly.dev/webhooks/lemonsqueezy`,
   a signing secret (also `LS_WEBHOOK_SECRET`), events `subscription_created`,
   `subscription_updated`, `subscription_cancelled`, `subscription_resumed`,
   `subscription_expired`, `subscription_payment_success`.
3. Fly.io: `fly launch --no-deploy --copy-config`, `fly volumes create kw_data --size 1`,
   `fly secrets set LS_WEBHOOK_SECRET=... LS_CHECKOUT_URL=...`, `fly deploy`.
4. If the app name isn't `kilowatch-cloud`, change `Cloud.HOSTED` in the app.

The account is matched to the payment by `checkout[custom][account_id]` (the Subscribe
button adds it), or by email. A cancelled subscription keeps working to the end of the
paid year.

## Test

`python3 -I server/test_cloud.py` runs a real server on a free port, self-hosted and hosted
(with signed webhooks).

AGPL-3.0, as the rest of Kilowatch.
