# Putting the backend online with HTTPS

The APK refuses a non-HTTPS backend outside local development, so the server
needs a real certificate before the app can talk to it (README §72, master
instruction §33).

> **Already running other projects on that server?** Read
> [`EXISTING_SERVER.md`](EXISTING_SERVER.md) instead: it covers surveying what is
> there first and installing alongside it without taking ports 80 and 443.

Two routes:

* **You already rent a VPS** (Contabo, Hetzner, Oracle…) → **Route B**. One
  command installs everything, and you can run it from your phone.
* **You have no server** → **Route A**. Fly.io gives you an HTTPS address with
  no domain, no DNS and no certificate work at all.

---

## Route A — Fly.io: a free HTTPS URL, no domain needed

Fly serves `https://<your-app>.fly.dev` with a certificate it manages. That URL
is a perfectly good backend address for the beta.

```bash
# 1. Install flyctl (Linux/macOS; on Windows use PowerShell: iwr https://fly.io/install.ps1 -useb | iex)
curl -L https://fly.io/install.sh | sh

# 2. Sign up / sign in (opens a browser; a card may be required for verification,
#    the small shared-cpu machine and the free Postgres allowance cost nothing)
fly auth signup      # or: fly auth login

# 3. From the backend directory (the build context the Dockerfile expects)
cd backend
fly launch --no-deploy --copy-config --name jarvis-backend-<something-unique>

# 4. Attach a Postgres database (sets DATABASE_URL for you)
fly postgres create --name jarvis-db
fly postgres attach jarvis-db

# 5. Set the secrets — nothing sensitive goes into the repository
fly secrets set \
  JARVIS_JWT_SECRET="$(openssl rand -hex 32)" \
  JARVIS_ANTHROPIC_API_KEY="sk-ant-..." \
  JARVIS_ADMIN_USERNAME="..." \
  JARVIS_ADMIN_PASSWORD="..."

# 6. Deploy
fly deploy
```

Then:

* API base URL: `https://jarvis-backend-<something-unique>.fly.dev/`
* Operator panel: `https://.../admin`
* Health check: `https://.../health` → `{"status":"ok"}`

The app reads `DATABASE_URL`, `REDIS_URL` and `PORT` when its own
`JARVIS_*` variants are unset, which is why the Fly-injected values work
untouched. Redis is optional — without it the rate limiter runs in-process,
which is fine for one machine.

**Render** works the same way if you prefer it: a Blueprint-less Web Service from
this repository with `backend/Dockerfile`, plus their free Postgres, gives you
`https://<name>.onrender.com`. Free instances sleep after inactivity, so the
first request after a pause is slow — acceptable for a beta, annoying for voice.

---

## Route B — your own VPS (Contabo, Hetzner, Oracle…) with a free domain

One command does the whole thing: Docker, firewall, secrets, DNS, certificate,
database, admin account. You can run it entirely from your phone.

### 1. Get a free domain — 2 minutes, no card

An APK cannot talk to a plain-HTTP backend, and a bare IP address cannot have a
Let's Encrypt certificate, so the domain is not optional.

1. Open <https://www.duckdns.org> and sign in with Google, GitHub or Reddit.
2. Type a subdomain — pick something unlikely to be taken, e.g.
   `jarvis-8f3k`, not `myjarvis` — and press **add domain**.
3. Copy the **token** shown at the top of the page. The installer uses it to
   point the name at your server, so you do not have to fill in the IP by hand.

You now own `jarvis-8f3k.duckdns.org`. It is free, it does not expire, and
Let's Encrypt issues certificates for it.

*(If you already own a domain, just create an A record pointing at the VPS IP
and skip the token — answer `skip` when the installer asks.)*

### 2. Connect to the VPS from your phone with Termux

1. Install **Termux from F-Droid**: <https://f-droid.org/packages/com.termux/>.
   The Google Play build is abandoned and will give you package errors.
2. In Termux:

```bash
pkg update -y && pkg install -y openssh
ssh root@YOUR_SERVER_IP
```

Contabo emails the root password when the server is created. The first login may
ask you to change it — do that, and keep the new one.

### 3. Run the installer

On the server (still in Termux):

```bash
curl -fsSL https://raw.githubusercontent.com/weudbiend/Jarvis/main/deploy/install.sh -o install.sh
bash install.sh
```

It asks four things:

| Question | Answer |
| --- | --- |
| Domain | `jarvis-8f3k.duckdns.org` |
| Email | yours — Let's Encrypt sends expiry warnings there |
| OpenAI API key | `sk-...` (typed hidden, stored only in `/opt/jarvis/deploy/.env`) |
| DuckDNS token | the token from step 1, or `skip` |

Then it installs Docker, opens ports 22/80/443, clones the repository into
`/opt/jarvis`, generates the database password, the session secret and the admin
credentials, builds the server, starts everything behind Caddy and waits for the
certificate. First run takes 3–6 minutes, most of it compiling Go.

At the end it prints the admin username and password **once**. Write them down.

To run it without any questions — useful for a rebuild:

```bash
JARVIS_SITE_ADDRESS=jarvis-8f3k.duckdns.org \
JARVIS_ACME_EMAIL=you@example.com \
JARVIS_AI_KEY=sk-ant-... \
DUCKDNS_TOKEN=your-token \
bash install.sh
```

Running it a second time is safe: it keeps the secrets and the database it
already created, and only updates the code and restarts.

### 4. Check it

```bash
curl https://jarvis-8f3k.duckdns.org/health     # {"status":"ok"}
```

Open `https://jarvis-8f3k.duckdns.org/admin` in the phone browser and sign in.

### 5. Running it day to day

The installer leaves four commands on the server:

```bash
jarvis-status    # containers, health check, certificate expiry date
jarvis-logs      # follow the logs (Ctrl+C to stop)
jarvis-update    # back up, pull the latest code, rebuild, restart
jarvis-backup    # dump the database to /var/backups/jarvis (keeps 14 days)
```

A nightly backup is one line:

```bash
echo "0 3 * * * root /usr/local/bin/jarvis-backup" > /etc/cron.d/jarvis-backup
```

Restoring, if it ever comes to that:

```bash
bash /opt/jarvis/deploy/manage.sh restore /var/backups/jarvis/jarvis-20260101-030000.sql.gz
```

### Keeping the session alive

Android suspends Termux, and an SSH session dies with it. The installer finishes
in minutes so it rarely matters, but for anything longer run `tmux` **on the
server**:

```bash
apt-get install -y tmux
tmux new -s jarvis
# work; detach with Ctrl+B then D
# reconnect later with: tmux attach -t jarvis
```

Also turn off battery optimisation for Termux in Android settings, or the phone
will kill it mid-command.

## Running with no domain at all

You can skip the domain entirely. Answer the installer's first question with the
server's IP address instead of a name, and it switches strategy automatically.

**What stays the same:** the connection is HTTPS, encrypted exactly as before.
The APK still refuses plain HTTP, and Android's cleartext block stays on.

**What changes:** no public certificate authority will issue an ordinary
certificate for a bare IP address, so Caddy signs one with its own authority
instead. Nothing on Earth trusts that authority yet — so you tell your phone to,
once.

```bash
bash install.sh
#   Domain or IP address: 203.0.113.77
```

Two extra steps, once per phone:

1. **Install the certificate.** On the phone open
   `http://203.0.113.77/jarvis-ca.crt` (plain HTTP is fine — a CA certificate is
   public and contains no private key), then
   Settings → Security → Encryption & credentials → Install a certificate →
   **CA certificate** → Install anyway. The exact path differs by vendor; search
   Settings for "certificate".
2. **Build the APK so it accepts it:**

```bash
JARVIS_ALLOW_USER_CA=true \
JARVIS_BACKEND_URL=https://203.0.113.77/ \
./gradlew assembleRelease
```

In GitHub Actions, add a repository variable `JARVIS_ALLOW_USER_CA` = `true`.

Without that flag the APK trusts only the system certificate store and will
refuse your server — which is the correct default, and is why it is a flag.

### What it costs you

| | Domain (free DuckDNS) | IP address only |
| --- | --- | --- |
| HTTPS | yes | yes |
| Certificate trusted everywhere | yes | no — only on phones where you installed the CA |
| Extra steps per phone | none | install the CA once |
| Admin panel in a browser | opens normally | warning you must click through, unless the CA is installed |
| Android notice | none | a standing "network may be monitored" warning while the CA is installed |
| Security | a stolen CA cannot be added silently | anyone who can unlock the phone and install a CA can read this app's traffic |
| Server IP changes | update one DNS record | reissue the certificate and reinstall it on every phone |
| Setup time | 2 minutes on duckdns.org | 0 minutes |

The honest summary: **the IP-only route trades two minutes of setup for a
permanent extra step on every phone and a weaker trust model.** A DuckDNS
subdomain costs nothing, is not a purchase, and removes all of it. Use the IP
route when you want the backend running in the next five minutes, or when the
server has no name yet — and move to a domain before other people install the
app.

### Why not a Let's Encrypt certificate for the IP?

Let's Encrypt began issuing certificates for IP addresses, but only as
short-lived certificates (about six days) that need an ACME client configured
for that profile and renewal several times a week. Caddy's support for that
profile is not something this repository has tested, so the installer does not
promise it. If you want a publicly trusted certificate, a name is still the
short path.

## Pointing the app at the backend

The APK carries the backend URL, baked in at build time:

```bash
JARVIS_BACKEND_URL=https://myjarvis.duckdns.org/ ./gradlew assembleRelease
```

In GitHub Actions, set it as a repository **variable** named
`JARVIS_BACKEND_URL` (Settings → Secrets and variables → Actions → Variables).
The trailing slash matters — it is a Retrofit base URL.

---

## The operator panel

`https://<your-domain>/admin`

* Sign in with `JARVIS_ADMIN_USERNAME` / `JARVIS_ADMIN_PASSWORD`. Those two are
  read **only while no admin exists**; afterwards the panel owns its credentials
  and you should remove them from the env file.
* **Overview** — users, active users, total spend, spend today and over 30 days,
  requests, tokens, a 14-day spend chart, and the biggest spenders.
* **Users** — every account with requests, tokens, cost and share of total spend.
  People who signed up and never spoke appear with zeros, which is what makes
  "how many actually use it" answerable.
* **Admin account** — change the username and password. The current password is
  always required, and saving signs out every other session.

The panel is served over the same HTTPS as the API, sets `no-store`, `HttpOnly`,
`Secure`, `SameSite=Strict` cookies, checks a CSRF token on every form, and rate
limits sign-in attempts.

### If you are locked out

There is no password-reset email. Recover from the database:

```bash
cd /opt/jarvis
docker compose -f deploy/docker-compose.prod.yml --env-file deploy/.env \
  exec postgres psql -U jarvis -d jarvis -c "DELETE FROM admins;"

# put a fresh username/password into deploy/.env, then:
docker compose -f deploy/docker-compose.prod.yml --env-file deploy/.env restart jarvis-server
```

The bootstrap only runs while the admins table is empty, so this is the way back
in — and the reason the table is worth backing up.

---

## What this setup does not do yet

* No automated backups — set up `pg_dump` on a schedule before real users arrive.
* No email: no verification, no password reset, no alerts.
* No CDN or multi-region. One machine, one database.
* No paid plans or billing; the daily quota is the only spending control
  (`JARVIS_FREE_DAILY_QUOTA`).

## Which model answers

The server talks to one of two vendors, chosen by `JARVIS_AI_PROVIDER` in
`deploy/.env` — or, when that is empty, by which key is present.

| | Anthropic | OpenAI |
| --- | --- | --- |
| Key | `JARVIS_ANTHROPIC_API_KEY=sk-ant-...` | `JARVIS_OPENAI_API_KEY=sk-...` |
| Ordinary turn | `claude-haiku-4-5` | `gpt-4o-mini` |
| Multi-step plan | `claude-sonnet-5` | `gpt-4o` |
| Screenshot | `claude-sonnet-5` | `gpt-4o` |

Those are defaults, not limits: naming a model in `JARVIS_MODEL_FAST`,
`JARVIS_MODEL_REASONING` or `JARVIS_MODEL_VISION` overrides the tier it belongs
to and leaves the others alone.

Switching vendor on a running server is two lines and a restart:

```bash
cd /opt/jarvis
sed -i 's|^JARVIS_ANTHROPIC_API_KEY=.*|JARVIS_ANTHROPIC_API_KEY=sk-ant-...|' deploy/.env
sed -i 's|^JARVIS_AI_PROVIDER=.*|JARVIS_AI_PROVIDER=anthropic|' deploy/.env
docker compose -f deploy/docker-compose.prod.yml --env-file deploy/.env up -d
docker compose -f deploy/docker-compose.prod.yml --env-file deploy/.env logs --tail 5 jarvis-server
```

The startup line names the provider and the three models it will use, so the log
is how you confirm the switch took effect rather than assuming it did.

What it costs per turn, at list prices, for a request of roughly 1500 input and
120 output tokens: about $0.0003 on `gpt-4o-mini`, about $0.002 on
`claude-haiku-4-5`. The admin panel estimates this per user from the token
counts the provider reports; a model the price table does not know reports zero
rather than a guess.

Prompt caching is requested on every Anthropic call, but it only engages above a
model-specific prefix size — 4096 tokens on Haiku 4.5 — which the system prompt
and tool definitions do not currently reach. It costs nothing and starts working
if they grow.

