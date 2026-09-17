# Installing on a server that already runs other projects

Written for exactly this situation: a VPS that already serves sites on ports 80
and 443, with Let's Encrypt certificates that must keep renewing. JARVIS goes on
alongside them, takes no port they use, and changes none of their configuration.

The rule the installer follows: **if ports 80 or 443 are busy, it never touches
them.** It binds `127.0.0.1` only, and your existing web server forwards a
hostname to it when you are ready.

---

## Step 1 — connect from Termux

Install **Termux from F-Droid** (<https://f-droid.org/packages/com.termux/>) —
the Google Play build is abandoned and fails on package installs.

```bash
pkg update -y && pkg install -y openssh
ssh root@169.58.60.51
```

If the session keeps dying when the screen locks, turn off battery optimisation
for Termux in Android settings.

---

## Step 2 — give the server read access to the private repository

The repository is private, so `curl https://raw.githubusercontent.com/...` returns
404 and `git clone` asks for credentials. Set up access once, then everything
else runs from the clone.

### Use a deploy key, not a personal access token

A classic `ghp_...` token with the `repo` scope grants **write access to every
repository you own**. A server that only needs to pull code should never hold
one, and a token that has ever been pasted into a chat, an email or a terminal
someone else can scroll back through should be treated as compromised and
revoked.

A deploy key is the opposite: read-only, scoped to this one repository, generated
on the server so the private half never travels, and removable with one click.

```bash
# 1. Create the key on the server (no passphrase: nothing types it at boot)
ssh-keygen -t ed25519 -N "" -C "jarvis-$(hostname)" -f /root/.ssh/jarvis_deploy

# 2. Show the public half
cat /root/.ssh/jarvis_deploy.pub
```

Copy that single line. On GitHub open
**`https://github.com/weudbiend/Jarvis/settings/keys/new`**, title it
`jarvis-vps`, paste the key, and **leave "Allow write access" unchecked**.

```bash
# 3. Clone with that key
GIT_SSH_COMMAND="ssh -i /root/.ssh/jarvis_deploy -o IdentitiesOnly=yes -o StrictHostKeyChecking=accept-new" \
  git clone git@github.com:weudbiend/Jarvis.git /opt/jarvis

# 4. Make the key stick, so updates work later without repeating it
git -C /opt/jarvis config core.sshCommand \
  "ssh -i /root/.ssh/jarvis_deploy -o IdentitiesOnly=yes"

cd /opt/jarvis
```

There is also a script that does all of this and tests the result:
`bash deploy/setup-deploy-key.sh` — but it lives in the repository you cannot
clone yet, so the four commands above are the way in the first time.

### If you would rather use a token

Use a **fine-grained** token, not a classic one: GitHub → Settings → Developer
settings → Personal access tokens → Fine-grained → **Only select repositories**
→ this repository → Repository permissions → **Contents: Read-only**.

Keep it out of your shell history by writing it to a file:

```bash
printf '%s' 'github_pat_...' > /root/.jarvis-token
chmod 600 /root/.jarvis-token

JARVIS_TOKEN_FILE=/root/.jarvis-token bash install.sh
```

The installer stores it in `/root/.jarvis-git-credentials` (mode 600) and points
git at it through a repository-local credential helper. It never writes the
token into the remote URL, so it does not appear in `.git/config` or in
`git remote -v`.

---

## Step 3 — look before touching anything

```bash
cd /opt/jarvis
bash deploy/survey.sh
```

This reads and prints; it installs nothing and changes nothing. You get:

* every listening port and the process behind it,
* who owns 80 and 443,
* running Docker containers and their port mappings,
* existing Let's Encrypt certificates and when they expire,
* nginx/Apache sites already configured,
* firewall state,
* free ports it suggests for JARVIS.

**Read the output before continuing.** Two lines matter most:

* `port 80 → nginx` (or apache2, caddy) — expected on your server, and the
  reason the installer will choose proxy mode.
* the certificate list — those renew through whatever already manages them.
  JARVIS must not start a second ACME client on the same ports, or the two will
  fight over renewals.

Keep the output. If anything goes wrong later, it is the "before" picture.

---

## Step 4 — install

Run it from inside the clone — the installer notices and installs from there
instead of trying to clone again:

```bash
cd /opt/jarvis
bash deploy/install.sh
```

It detects the busy ports and says so:

```
    ! port 80 is already used by nginx
    ! port 443 is already used by nginx
    ✓ installing in proxy mode: JARVIS will not touch ports 80 or 443
    ✓ the backend will listen on 127.0.0.1:8100
```

It asks three things:

| Question | Answer |
| --- | --- |
| Hostname you will point at it later | `jarvis.example.com`, or press Enter to decide later |
| OpenAI API key | `sk-...` — typed hidden, stored only in `/opt/jarvis/deploy/.env` (mode 600) |

Then it installs Docker if missing, clones into `/opt/jarvis`, generates the
database password, session secret and admin credentials, builds the server and
starts three containers. Five minutes, most of it compiling Go.

To choose the port yourself:

```bash
JARVIS_MODE=proxy JARVIS_BIND_PORT=8123 bash deploy/install.sh
```

### What it does to your existing setup

| | |
| --- | --- |
| Ports 80/443 | untouched |
| nginx/Apache config | not read, not written |
| Existing certificates | not touched; no second ACME client runs |
| Existing containers | untouched; ours are named `jarvis-*` in their own compose project and network |
| Firewall | rules are added **only if ufw is already active**. If ufw is installed but off, the installer refuses to enable it — switching a firewall on would close every port your other projects rely on |
| PostgreSQL | no port mapping at all; reachable only from the JARVIS containers |
| Redis | same |
| Backend | `127.0.0.1:8100` — reachable from this machine only |

---

## Step 5 — check it works, without exposing it

```bash
curl http://127.0.0.1:8100/health          # {"status":"ok"}
docker ps --filter name=jarvis             # three containers
jarvis-status                              # health summary
```

From outside the server that port answers nothing — that is intentional and
correct. Confirm it:

```bash
curl --max-time 5 http://169.58.60.51:8100/health   # must fail
```

---

## Step 6 — give it a hostname and HTTPS (when you are ready)

You already run Let's Encrypt, so reuse it. Nothing new is installed.

### With nginx

```bash
cat > /etc/nginx/sites-available/jarvis <<'CONF'
server {
    listen 80;
    server_name jarvis.example.com;

    location / {
        proxy_pass         http://127.0.0.1:8100;
        proxy_set_header   Host              $host;
        proxy_set_header   X-Real-IP         $remote_addr;
        proxy_set_header   X-Forwarded-For   $proxy_add_x_forwarded_for;
        proxy_set_header   X-Forwarded-Proto $scheme;
        proxy_read_timeout 120s;
    }
}
CONF

ln -s /etc/nginx/sites-available/jarvis /etc/nginx/sites-enabled/
nginx -t && systemctl reload nginx
certbot --nginx -d jarvis.example.com
```

`certbot --nginx` rewrites that block for HTTPS and adds the certificate to the
same renewal timer as your other sites.

`X-Forwarded-For` matters: without it every request looks like it comes from
`127.0.0.1` and the rate limiter would treat all your users as one.

### With Apache

```apache
<VirtualHost *:80>
    ServerName jarvis.example.com
    ProxyPreserveHost On
    ProxyPass        / http://127.0.0.1:8100/
    ProxyPassReverse / http://127.0.0.1:8100/
</VirtualHost>
```

```bash
a2enmod proxy proxy_http
a2ensite jarvis && systemctl reload apache2
certbot --apache -d jarvis.example.com
```

### Where does the hostname come from?

* A subdomain of a domain you already own — nothing to register, one DNS record.
* Or a free DuckDNS subdomain: <https://www.duckdns.org>, sign in, add a name,
  point it at `169.58.60.51`. Free, no card, takes two minutes.

After the certificate exists, record the address so the panel and the app use it:

```bash
cd /opt/jarvis
sed -i 's|^JARVIS_SITE_ADDRESS=.*|JARVIS_SITE_ADDRESS=jarvis.example.com|' deploy/.env
docker compose -f deploy/docker-compose.prod.yml --env-file deploy/.env up -d
```

Then the panel is at `https://jarvis.example.com/admin`, and the APK is built
with `JARVIS_BACKEND_URL=https://jarvis.example.com/`.

---

## Step 7 — day to day

```bash
jarvis-status    # containers, health, certificate expiry
jarvis-logs      # follow logs
jarvis-update    # back up, pull, rebuild, restart
jarvis-backup    # dump the database to /var/backups/jarvis (keeps 14 days)
```

A nightly backup:

```bash
echo "0 3 * * * root /usr/local/bin/jarvis-backup" > /etc/cron.d/jarvis-backup
```

---

## If you need to remove it completely

```bash
cd /opt/jarvis
docker compose -f deploy/docker-compose.prod.yml --env-file deploy/.env down -v
rm -rf /opt/jarvis /usr/local/bin/jarvis-*
rm -f /etc/nginx/sites-enabled/jarvis      # only if you added it
rm -f /root/.ssh/jarvis_deploy /root/.ssh/jarvis_deploy.pub /root/.jarvis-git-credentials
```

`down -v` deletes the JARVIS database volume and nothing else. Your other
projects, their containers and their volumes are in different compose projects
and are not affected.

---

## Troubleshooting

**The build runs out of memory.** The Go build needs roughly 1 GB. On a small
VPS, add swap:

```bash
fallocate -l 2G /swapfile && chmod 600 /swapfile && mkswap /swapfile && swapon /swapfile
echo '/swapfile none swap sw 0 0' >> /etc/fstab
```

**`docker compose` is not found.** The plugin is missing:

```bash
apt-get install -y docker-compose-plugin
```

**The port is taken after all.** Pick another:

```bash
JARVIS_MODE=proxy JARVIS_BIND_PORT=8137 bash deploy/install.sh
```

**nginx says "502 Bad Gateway".** The backend is not answering:

```bash
curl http://127.0.0.1:8100/health
jarvis-logs
```

**Something already listens on the port I chose, and it is not mine.** Run
`survey.sh` again — it will show which process owns it.
