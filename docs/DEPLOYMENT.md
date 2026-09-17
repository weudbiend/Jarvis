# Putting the backend online with HTTPS

The APK refuses a non-HTTPS backend outside local development, so the server
needs a real certificate before the app can talk to it (README §72, master
instruction §33).

Two routes. **Route A is the one to take if you have never run a server** — it
needs no domain, no DNS and no certificate work.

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

# 3. From the repository root, create the app without deploying yet
fly launch --no-deploy --copy-config --config deploy/fly.toml --name jarvis-backend-<something-unique>

# 4. Attach a Postgres database (sets DATABASE_URL for you)
fly postgres create --name jarvis-db
fly postgres attach jarvis-db

# 5. Set the secrets — nothing sensitive goes into the repository
fly secrets set \
  JARVIS_JWT_SECRET="$(openssl rand -hex 32)" \
  JARVIS_OPENAI_API_KEY="sk-..." \
  JARVIS_ADMIN_USERNAME="..." \
  JARVIS_ADMIN_PASSWORD="..."

# 6. Deploy
fly deploy --config deploy/fly.toml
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

## Route B — your own VPS with a free domain

Use this when you want a name like `jarvis.duckdns.org` and full control. Any
VPS works; Oracle Cloud's Always Free tier is the usual no-cost choice.

### 1. Get a free domain

**DuckDNS** (free, no card, unlimited renewals):

1. Open <https://www.duckdns.org> and sign in with Google/GitHub.
2. Type a subdomain, e.g. `myjarvis`, and press **add domain**.
3. Put your server's public IP in the **current ip** box and press **update ip**.
4. You now own `myjarvis.duckdns.org`.

Alternatives: **Cloudflare** if you already own a domain (free plan, free
certificates), or **nip.io** for throwaway testing — but nip.io cannot get a
Let's Encrypt certificate, so it is not usable for the real thing.

### 2. Point ports 80 and 443 at the server

Let's Encrypt validates over port 80. On a cloud VPS, open both in the provider's
firewall *and* on the machine:

```bash
sudo ufw allow 80,443/tcp
```

### 3. Deploy

```bash
git clone https://github.com/weudbiend/Jarvis.git && cd Jarvis
cp deploy/.env.deploy.example deploy/.env
nano deploy/.env        # domain, email, passwords, OpenAI key, admin credentials

docker compose -f deploy/docker-compose.prod.yml --env-file deploy/.env up -d
docker compose -f deploy/docker-compose.prod.yml logs -f caddy
```

Caddy requests the certificate on first start and renews it by itself. When the
log says `certificate obtained successfully`, open
`https://myjarvis.duckdns.org/health`.

### 4. Keep it running

```bash
docker compose -f deploy/docker-compose.prod.yml --env-file deploy/.env ps
docker compose -f deploy/docker-compose.prod.yml --env-file deploy/.env pull   # update images
docker compose -f deploy/docker-compose.prod.yml --env-file deploy/.env up -d --build
```

Back up the `jarvis_postgres-data` volume; that is the accounts, memory and usage
history. The `jarvis_caddy-data` volume holds the certificates — losing it only
means re-issuing them.

---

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
docker compose -f deploy/docker-compose.prod.yml exec postgres \
  psql -U jarvis -d jarvis -c "DELETE FROM admins;"
```

Then set `JARVIS_ADMIN_USERNAME` / `JARVIS_ADMIN_PASSWORD` in `deploy/.env` and
restart the server — the bootstrap creates the account again.

---

## What this setup does not do yet

* No automated backups — set up `pg_dump` on a schedule before real users arrive.
* No email: no verification, no password reset, no alerts.
* No CDN or multi-region. One machine, one database.
* No paid plans or billing; the daily quota is the only spending control
  (`JARVIS_FREE_DAILY_QUOTA`).
