# Your own Kilowatch server

See your car's charging from anywhere, even while the head unit is asleep, and ask it to stop or resume a charge. You run it yourself on a computer at home: a Raspberry Pi, a NAS, or anything with Docker or Python. It's free, and your data stays on your machine.

<img src="../docs/mockups/server-page.png" alt="The server's page: battery level, last heard from, range, limits, recent sessions and drives" width="320">

**Is this the one you need?**

| | What it's for | Works when the head unit is asleep |
|---|---|---|
| **Page for your phone** (in the app) | A look at the car on your home Wi-Fi. Nothing to install | No |
| **Home Assistant** ([guide](../docs/home-assistant.md)) | Sensors, graphs and automations | Shows the last values |
| **Your own server** (this page) | A page for any phone, anywhere, with sessions, drives, backups and stop/resume | Shows the last values |

You can use all three at once.

## What to expect

- **The car sends, the server waits.** While the head unit is awake and on Wi-Fi, it sends the status every minute, or every 20 seconds while charging. Nothing can wake a sleeping head unit, so the page then shows the last values and how old they are.
- **Stop and Resume wait for the car.** They run the next time the car checks in, and are dropped after 12 hours. If the head unit sleeps all night, so does your request.
- **What the server gets:** charging values, limits, range, odometer, temperatures, sessions with their cost, drives (distance, energy, cost, how they compare with your usual), and the *names* of your places. Also backups, with your places and settings but without passwords. Never your position, VIN or raw car data.

## Before you start

- A computer at home that stays on, with [Docker](https://docs.docker.com/get-docker/) (or Python 3.8 or newer).
- The head unit connected to your home Wi-Fi.

> [!NOTE]
> While the head unit is connected to Wi-Fi, wireless CarPlay and Android Auto can drop every minute or two. You may want to connect it only at home. Don't use NEMESIS's *Use Telematics Internet* for this: the car's SIM is only for the manufacturer's own services.

## 1. Start the server

**With Docker:**

```sh
git clone https://github.com/zpoon/gen5w-kilowatch
cd gen5w-kilowatch/server
mkdir -p data && sudo chown 10001 data    # Linux only: the server doesn't run as root
docker compose up -d --build
```

**Or with Python,** nothing else to install:

```sh
git clone https://github.com/zpoon/gen5w-kilowatch
cd gen5w-kilowatch/server
python3 kilowatch_cloud.py
```

To check it's running, open <http://localhost:8080/healthz> on the same computer. It should say `ok`.

`localhost` only works on the computer the server runs on. If that one has no screen, like many a Raspberry Pi or NAS, use [its address](#the-servers-address) from another device instead.

## 2. Create your account

Open <http://localhost:8080> and choose a user name and a password of 10 characters or more. Any user name will do. If you signed up with an email on an earlier version, keep signing in with that. There is one account; after that, nobody else can sign up. It can only be created from your home network, Tailscale or the computer itself, never from the internet.

To change either later: **Account**, at the bottom of the page. A new password signs out every other phone and computer.

## 3. Link the car

### The server's address

The car, your phone and other devices need the computer's address on your home network. It's different in every home. To find it, on the server's computer:

| | |
|---|---|
| **Windows** | Run `ipconfig` and look for **IPv4 Address** |
| **Mac** | System Settings > Wi-Fi or Network > **Details** > **IP address** |
| **Linux, Raspberry Pi** | Run `hostname -I` and take the first one |
| **NAS** | Its network settings, or your router's list of devices |

It's four numbers with dots, often starting with `192.168.` or `10.`. Add `:8080` and that's what the car needs. Reserve the address for that computer in your router, so it doesn't change later.

### Link it

1. On the server's page, tap **Link a car**. It shows a 6-digit code, valid for 15 minutes.
2. In the car, open Kilowatch > **Settings > Remote access > Your server** and tap **Link**.
3. Type the server's address with `:8080` at the end, then the code. `localhost` and names ending in `.local` don't work here: to the car, `localhost` is the car itself.

The car says **connected**, and the page shows your battery level within a minute. Your past sessions and drives are sent too.

![Settings > Remote access > Your server, linked and connected](../docs/mockups/settings-server.png)

## 4. Allow Stop and Resume (optional)

It's off until you switch on both of these in the car:

- **Settings > Remote access > Page for your phone > Let the page stop a charge**
- **Settings > Changing settings > Let Kilowatch change charge settings**

Stop ends the charge and leaves your limits alone; Resume starts it again. On DC, or if the car doesn't take that, Kilowatch lowers the charge limit instead, which works above 50%, the car's lowest limit. Resume then puts your limits back.

## Reach it away from home

**Recommended: [Tailscale](https://tailscale.com/)**, a free private network between your own devices. Install it on the server's computer and on your phone, then open `http://<the computer's Tailscale name>:8080` on your phone from anywhere. The car keeps using the home address, and nothing is open to the internet.

Don't forward port 8080 in your router: without HTTPS, your password would travel in the open.

<details>
<summary><b>With your own domain and HTTPS</b></summary>

Create your account first, from home. Then put a reverse proxy in front. It speaks HTTPS to the world and plain HTTP to Kilowatch, which needs no setting for it. Have the proxy pass on three headers, as most do by themselves (Caddy, SWAG and Nginx Proxy Manager included):

- `Host`, the original one, or signing in is refused (nginx: `proxy_set_header Host $http_host;`)
- `X-Forwarded-For`, so that someone guessing passwords is locked out and you aren't (nginx: `proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;`)
- `X-Forwarded-Proto`, so the login cookie is only ever sent over HTTPS (nginx: `proxy_set_header X-Forwarded-Proto $scheme;`)

Use a long password that you use nowhere else: the page is then open to anyone who finds it. Tailscale stays the safer choice, as nobody else can reach the page at all.

If the car also uses the `https://` address, for example to send from other Wi-Fi networks, there's a catch: the head unit runs Android 4.4, which only knows older ciphers. Many modern setups refuse those, Caddy's defaults included. This Caddyfile lets both in:

```caddyfile
kilowatch.example.com {
    reverse_proxy localhost:8080
    tls {
        ciphers TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256 TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256 TLS_ECDHE_ECDSA_WITH_AES_128_CBC_SHA TLS_ECDHE_RSA_WITH_AES_128_CBC_SHA
    }
}
```

`localhost` is right when Caddy is installed on the same computer as the server. If it's on another computer or in its own container, use the server's address instead.

Phones and computers still use TLS 1.3. Kilowatch brings Let's Encrypt's root certificates itself, as the head unit doesn't have them. The ciphers were tested off-car against Caddy 2.10; HTTPS from a real head unit hasn't been confirmed yet. If it doesn't connect, link the car with the home address instead.
</details>

## How it's protected

- **Passwords and the car's key** are stored as hashes. The rest of the database isn't encrypted, so keep the `data` folder and copies of it to yourself: they show where and when you charge and drive, by place name.
- **Guessing:** ten wrong passwords or link codes in ten minutes, and that address has to wait.
- **The car's key** can only send that car's values, and read your backups. If a head unit is sold or lost, or there's a car on the page you don't know: **Unlink this car**, at the bottom of its card.
- **With Docker** it runs without root and can only write to its data folder.

Found a hole? Please [report it privately](https://github.com/zpoon/gen5w-kilowatch/security/advisories/new), not as an issue.

## Looking after it

**Update:** in the `gen5w-kilowatch/server` folder, run `git pull && docker compose build --pull && docker compose up -d`. That also brings Python's own security fixes, so it's worth doing now and then without a new version. Your data and the link to the car are kept.

**Back up:** everything is in the `data` folder. Stop the server first so the copy is complete:

```sh
docker compose stop
sudo cp -r data data-backup
docker compose start
```

**The car's backups:** about once a day, when something changed, the car sends a backup of its charges, drives, places and settings. A newly linked car sends its first once it has logged a charge or a drive. The server keeps the last 14, and one for each of the 12 months before. To put one back, on this car or a newly linked one: **Settings > Backup > Restore** in the car. It offers the newest first; **Older** goes back. The page also has downloads, which work from a USB drive too: put the file at the top of the drive. To stop sending drives and backups, switch off *Send drives and backups by itself* there.

Back up the `data` folder as well: the car's backups are in it.

**Forgot the password?** This removes only the login. Then open the page and create the account again; the car stays linked.

```sh
docker compose exec kilowatch python3 -c "import sqlite3; d = sqlite3.connect('/data/kilowatch.db'); d.execute('DELETE FROM accounts'); d.execute('DELETE FROM logins'); d.commit()"
```

**Unlink the car:** Settings > Remote access > Your server > **Unlink**. If the server is reachable, this also deletes the car, its sessions and its drives there. Its backups stay, so a new link can restore them; the page has a button to delete them. The car keeps its own history.

**Delete drives** in the car (Settings > Help and privacy) deletes them on the server too, with the backups they were in, the next time the car checks in.

## If something doesn't work

| What you see | What to do |
|---|---|
| The page doesn't open | Check `docker compose ps` and `docker compose logs`. From other devices use [the server's address](#the-servers-address), not `localhost`, and allow port 8080 in its firewall |
| `unable to open database file` in the logs | The server can't write to `data`: run `sudo chown -R 10001 data`, then `docker compose restart` |
| Port 8080 is already used | Change `"8080:8080"` to `"8090:8080"` in `docker-compose.yml`, run `docker compose up -d`, and use port 8090 everywhere |
| **Couldn't reach ...** in the car | The head unit isn't on the same network. Check the address: [it may have changed](#the-servers-address). Open it on a phone on that Wi-Fi to check. Guest networks often keep devices apart |
| **That code is wrong or has expired** | Tap **Link a car** again for a new code |
| **this car isn't linked any more** | The car was removed from the server, or the server's data is new. Link it again |
| **offline: ...** in the car | No connection right now. It tries again by itself every minute |
| The values are old | The head unit is asleep or off Wi-Fi. They update when it's next awake and connected |
| Stop does nothing | Check both switches in step 4. The page shows the car's answer once it has checked in |

Still stuck? [Open an issue](https://github.com/zpoon/gen5w-kilowatch/issues) with the message you see.

## Settings

Under `environment:` in `docker-compose.yml`, or as environment variables with Python:

| Name | Default | What it does |
|---|---|---|
| `KW_PORT` | `8080` | The port. With Docker, change `ports:` instead |
| `KW_DB` | `/data/kilowatch.db` in Docker, else `./kilowatch.db` | Where the data is |
| `KW_SECURE` | `0` | `1` marks the login cookie HTTPS-only even if the proxy doesn't say it used HTTPS. It doesn't turn HTTPS on, and without HTTPS signing in won't stick |
| `KW_SETUP_ANYWHERE` | `0` | `1` lets the account be created from the internet, for a rented server. Set it back afterwards |

<details>
<summary><b>Start it at boot without Docker</b> (Raspberry Pi and other Linux)</summary>

As `/etc/systemd/system/kilowatch.service`, with your own user name and folder:

```ini
[Unit]
Description=Kilowatch server
After=network-online.target
Wants=network-online.target

[Service]
User=pi
WorkingDirectory=/home/pi/gen5w-kilowatch/server
NoNewPrivileges=true
PrivateTmp=true
ProtectSystem=full
ExecStart=/usr/bin/python3 kilowatch_cloud.py
Restart=always

[Install]
WantedBy=multi-user.target
```

Then `sudo systemctl enable --now kilowatch`. The data is in `kilowatch.db` (and `kilowatch.db-wal`) in that folder.
</details>

<details>
<summary><b>For developers</b></summary>

One Python file, standard library and SQLite only. `python3 -I server/test_cloud.py` runs a real server on a free port and tests it.

`KW_MODE=hosted` is code for a paid hosted service (Lemon Squeezy, Fly.io, `fly.toml`). It's tested but shelved: it isn't deployed or offered, and the app doesn't point at it. Its settings are described at the top of `kilowatch_cloud.py`. The account is matched to the payment by `checkout[custom][account_id]`, or by email.
</details>

AGPL-3.0, as the rest of Kilowatch.
