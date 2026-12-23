# Kadans – Deployment

How the API gets from this repository to a public `https://api.<your-domain>` that the apps talk to.
Everything the code can do is done (`Dockerfile`, `deploy/`); what is left needs accounts, money and DNS,
which only the owner has. Accounts and keys themselves are tracked in [OWNER-CHECKLIST.md](OWNER-CHECKLIST.md).

## What is being deployed

One container (the API) and one Postgres database. **Exactly one API instance, always on** – this is a
constraint, not a preference: the Quartz scheduler, the pomodoro deadline watcher, the push queue and the
SignalR hub all live in that process, in memory. That rules out anything that scales to zero or runs
several replicas (serverless containers in their default mode), and it is why migrations can safely run
at startup.

The image is host-neutral. Configuration is environment variables only; nothing secret is in the image.

## Where to host it

Recommendation: **a small VPS in the eastern US (Miami if offered, else Virginia / New York) running
`deploy/docker-compose.yml`**. Roughly 2 GB RAM is comfortable for the API plus Postgres; production runs on 2 vCPU and 4 GB.

| Option | Fits Kadans? | Trade-off |
|---|---|---|
| **VPS + Docker Compose** (Hetzner, DigitalOcean, Vultr, …) | Yes – always on, WebSockets, Postgres on the same box, lowest price of the three | You are the operator: OS updates, backups off the box (both covered below) |
| **Container PaaS** (Fly.io, Render, Railway) | Yes, if pinned to one always-on instance | Less to operate, TLS and deploys handled; managed Postgres usually costs more than the whole VPS |
| **Big cloud** (Cloud Run + Cloud SQL, Azure App Service + Postgres) | Works, but needs "min instances = 1 / always allocated CPU" | Several times the price for nothing a personal app needs yet |

Why the VPS: Kadans is personal-first and low-traffic, the one-instance constraint makes a PaaS's main
strength (scaling) irrelevant, and the compose file below is the entire operations story. Latency
matters for the pomodoro hub: from Haiti, Miami is the closest major region, then the US east coast.
Moving later is cheap – any other host takes the same `Dockerfile` and the same variables
(see [Other hosts](#other-hosts)).

Check current prices yourself; at the time of writing a suitable VPS is in the range of a few dollars
to about ten a month.

## Names and DNS

- **`api.<domain>`** → the API. It is what the apps are built for, what emailed links point at
  (`Email:LinkBaseUrl` – the API serves those pages) and what the Google consent screen can list.
  Keep the bare domain free for a future website or web app.
- One `A` record (and `AAAA` if the server has IPv6): `api` → the server's address.
- Resend: verify the domain in Resend and add the DNS records it shows (SPF/DKIM, optionally DMARC);
  then `EMAIL_FROM` can be `Kadans <no-reply@<domain>>`.

Kadans lives at **`api.kadansplanning.com`** (`deploy/.env.example` is filled in for it).

### DNS on Cloudflare: the `api` record is "DNS only"

Cloudflare creates records **proxied** (orange cloud) by default: the name then resolves to Cloudflare's
addresses, not the server's, and Cloudflare answers in front of it. Let's Encrypt must reach the server
directly to issue and renew its certificate, so set the `api` record to **DNS only** (grey cloud) – then the name
resolves to the server itself (`getent hosts api.<domain>` shows the server's address).

- A `521` with `Server: cloudflare` means Cloudflare cannot reach the server: the stack is not running
  yet, or ports 80/443 are closed. It is not a Kadans error.
- Nothing in Kadans needs the proxy. To add it later anyway: SSL/TLS mode **Full (strict)**, set only
  after the server has its certificate. Never "Flexible" – Cloudflare would talk plain HTTP to nginx, which
  redirects to HTTPS, an endless loop. Behind the proxy the API logs Cloudflare's addresses instead of
  the users', and its per-client rate limits would count every user behind the same Cloudflare address as
  one client. So stay DNS only, or first teach the API Cloudflare's client-address header.

## First deployment (VPS)

On a fresh Ubuntu LTS server, as a non-root user with sudo:

```bash
# 1. Docker + firewall
curl -fsSL https://get.docker.com | sudo sh
sudo usermod -aG docker "$USER" && newgrp docker
sudo ufw allow OpenSSH && sudo ufw allow 80 && sudo ufw allow 443 && sudo ufw enable

# 2. The code and its configuration. deploy/.env is not in the repository (it holds the secrets):
#    it is made here from the template, with random secrets generated on the server itself.
git clone https://github.com/andyrub18/kadans.git && cd kadans/deploy
sed -e "s/^POSTGRES_PASSWORD=.*/POSTGRES_PASSWORD=$(openssl rand -hex 32)/" \
    -e "s/^JWT_KEY=.*/JWT_KEY=$(openssl rand -hex 32)/" .env.example > .env
nano .env                       # RESEND_API_KEY, GOOGLE_DESKTOP_CLIENT_SECRET (domain and ids are filled in)
mkdir -p secrets backups
#    The Firebase service-account key – the same file as ~/.kadans/firebase-admin.json in dev. Firebase
#    names the download kadans-420a7-firebase-adminsdk-….json; on the server it must be named exactly
#    firebase-admin.json (the compose file mounts the secrets folder; that is the name it reads). From your computer:
#      scp ~/.kadans/firebase-admin.json <user>@<server>:kadans/deploy/secrets/firebase-admin.json
#    (or `echo '{}' > secrets/firebase-admin.json` and PUSH_PROVIDER=Log to start without push).
#    It must exist before step 3: the API refuses to start without it.
chmod 600 .env
#    The API runs as uid/gid 1654 inside the container, not as you: give that group read access
#    (600 locks it out – "Access to the path '/run/secrets/firebase-admin.json' is denied").
sudo chown "$USER":1654 secrets/firebase-admin.json && chmod 640 secrets/firebase-admin.json

# 3. Start. The DNS record must already point here (DNS only on Cloudflare): certbot fetches the
#    certificate on first start, and nginx serves HTTPS about a minute later (Proxy and certificates).
docker compose up -d --build
docker compose logs -f api      # "applying N migration(s)" on the first start, then "Now listening on"
```

The API refuses to start with an incomplete configuration and lists **everything** that is missing in
one message (including a Firebase key path that is not a file, or a key the container cannot read), so
there is no restart-per-mistake loop. If `secrets/firebase-admin.json` did turn into a directory,
`sudo rm -r secrets/firebase-admin.json`, put the file there, and `docker compose up -d` again.

On the very first start only, each module logs `[ERR] Failed executing DbCommand … __ef_migrations_history`
twice before "applying N migration(s)": EF Core looks for its history table before creating it. Expected,
not an error; it does not come back once the schema exists.

First start only: set `INITIAL_ADMIN_ENABLED=true` with an email and a strong password, start, sign in,
turn on two-factor authentication, then set it back to `false` and `docker compose up -d`.

### Check it

```bash
curl https://api.<domain>/health/ready     # Healthy  (503 when Postgres is unreachable)
curl https://api.<domain>/health/live      # Healthy  (the process answers)
curl https://api.<domain>/auth/providers   # the Google client ids – never a secret
```

The interactive API reference (`/scalar`) is Development-only and is not served in production.
Point an uptime monitor at `/health/ready`.

## Building the apps for this server

Dev builds talk to localhost. A release build is told where production is, once, at build time:

```bash
cd clients/app
./gradlew :androidApp:assembleRelease  -Pkadans.apiBaseUrl=https://api.<domain>
./gradlew :desktopApp:packageDeb       -Pkadans.apiBaseUrl=https://api.<domain>   # or packageMsi / packageDmg
```

Put `kadans.apiBaseUrl=https://api.<domain>` in `~/.gradle/gradle.properties` on the release machine to
stop typing it. A build made for a server talks to it and nothing else: its Login screen has no server field, and an
address typed into an earlier dev build is ignored, so nobody holding the device can send its sign-ins elsewhere. Only
a dev build (no `-Pkadans.apiBaseUrl`) shows the field, for a phone testing against a laptop (OWNER-CHECKLIST →
Testing on a real Android phone).

One version number for every app: `kadans.version` in `clients/app/gradle.properties` (`1.1.0` for the first store
release), which a release can override (`-Pkadans.version=1.1.0`). It is Android's `versionName`, the desktop package's
version, and what the desktop's update check compares; Android's `kadans.versionCode` still goes up by one for every
upload to Play.

The desktop app learns of a new version from `latest.json` on the latest GitHub release (the site's
`/desktop/latest.json` sends it there), next to the installers under names that never change
(`kadans-linux-amd64.deb`, `kadans-linux-x86_64.rpm`, `kadans-windows-x64.msi`):

```json
{
  "version": "1.1.0",
  "minimumVersion": "1.0.0",
  "notes": { "en": "Faster reminders.", "fr": "Rappels plus rapides.", "ht": "Rapèl pi rapid." }
}
```

`minimumVersion` (optional) is the oldest version that still works with the server: raise it only with a release that
changed the API in a way older apps cannot follow; apps below it ask to update at every start. `notes` are optional.

An Android release build speaks https only: plain http is refused for every host, and only the system's certificate
authorities are trusted (`androidApp/src/main/res/xml/network_security_config.xml`). So it needs an https server, and
`assembleRelease` / `bundleRelease` stop before building without one ("A release build needs the server it is for,
over https"). Debug builds allow http (`src/debug/res/xml`), for the API on a laptop.

Google Play takes an Android App Bundle signed with your **upload key** (Play App Signing keeps the real app
signing key). Create the upload key once, keep it and its password out of the repository and backed up (losing it
means asking Google to reset it), and tell Gradle where it is in `~/.gradle/gradle.properties`:

```bash
keytool -genkeypair -keystore ~/.kadans/upload.jks -alias upload -keyalg RSA -keysize 4096 -validity 10000
```

```properties
kadans.upload.storeFile=/home/<you>/.kadans/upload.jks
kadans.upload.storePassword=…
kadans.upload.keyAlias=upload
kadans.upload.keyPassword=…
```

```bash
./gradlew :androidApp:bundleRelease -Pkadans.apiBaseUrl=https://api.<domain> -Pkadans.versionCode=1
# → androidApp/build/outputs/bundle/release/androidApp-release.aab, uploaded in Play Console
```

Every upload needs a higher `kadans.versionCode` (1, 2, 3, …). Without the upload properties the bundle comes out
unsigned and Play Console refuses it.

### App Links (the emailed password reset)

On a phone with Kadans from Google Play, the reset email's `https://api.kadansplanning.com/auth/reset-password` link opens
the app's own screen; anywhere else it opens the page the API serves. Android decides per install, by fetching
`/.well-known/assetlinks.json` from that host: the API serves it from `Features/Auth/AppLinks.cs`, with the SHA-256 of
Play's signing key (Protected with Play → Play Store protection → Manage Play app signing) and no other key, since the
link carries a reset token. **Update the server first**: Android 14 and older only check when the app is installed or
updated. On a phone, `adb shell pm get-app-links app.kadans` should say `api.kadansplanning.com: verified`. The host is
written in the manifest's filter and in `DeepLinks.kt`: they go with `Email:LinkBaseUrl` if the API ever moves.

## Releasing the desktop app

The desktop installers are built by GitHub, not on your computer (`.github/workflows/release.yml`), from a tag:

1. In a pull request, set `kadans.version` in `clients/app/gradle.properties` to the new version (the Android build
   uses it too), and if you want, write what is new in `clients/app/releases/<version>.json` (its README). Merge it.
2. Tag `main` with that version:

   ```bash
   cd ~/Desktop/Projects/Kadans && git checkout main && git pull
   git tag v1.0.1 && git push origin v1.0.1
   ```

3. GitHub → Actions → Release builds the `.deb` and `.rpm` on Ubuntu 22.04, the `.msi` and the Microsoft Store's
   `.msix` on Windows, with Java 25 and the production address, and publishes the GitHub Release "Kadans 1.0.1": the
   three installers under names that never change, `kadans-microsoft-store-x64.msix`, `latest.json` and `SHA256SUMS`
   (about 20 minutes). The site's download buttons point at it at once; the installed apps see it within a day. Publishing waits for your
   approval once the `release` environment asks for it (The Linux update channels).
4. Microsoft Store: Partner Center → Kadans → a new submission → Packages: upload that release's
   `kadans-microsoft-store-x64.msix` (OWNER-CHECKLIST → Microsoft Store). Each submission needs a higher version
   than the last.

- **The tag must be `kadans.version`**: the workflow stops at once otherwise, before building anything.
- **Why 22.04 and Java 25**: a `.deb` lists the libraries of the system that builds it, and 24.04's renamed ones
  (`libasound2t64`) do not exist on Ubuntu 22.04, Debian 12 or Mint 21; the Linux accents need Java 22 or later.
- **A bad release**: GitHub → Releases → edit it into a pre-release (or delete it), and "latest" is the previous one
  again; the apps that already installed it keep it until a fixed version with a higher number is out. apt keeps the
  newer index it has already read, whatever "latest" becomes: the fixed version is the cure, and a pre-release keeps the
  bad one's files where a deleted release would leave those computers a 404.
- **Windows** warns that the `.msi`'s publisher is unknown until it is signed (OWNER-CHECKLIST → Client); the Store's
  package installs without a warning, since the Store signs it.
- **The Store's package** (`tools/release/msix.py`): jpackage's app folder with `AppxManifest.xml` and the logos from
  `clients/app/desktopApp/msix/` (the identity Partner Center reserved; `kadans.version` as `a.b.c.0`, the fourth part
  being the Store's), the logos indexed by `makepri`, packed by `makeappx`, unsigned. Its launcher carries
  `-Dkadans.distribution=msstore`, so the app leaves updates to the Store and the start at sign-in to the package's
  startup task, which starts a second launcher, `KadansBackground.exe`, whose `.cfg` passes `--background`. x64 only:
  the bundled Java runtime is, and Windows on ARM runs x64 apps. Before publishing, the workflow installs a copy
  signed with a certificate made on the runner and starts Kadans from it (`tools/release/test-msix.ps1`).
- A pull request that changes the workflow, its scripts, the release notes or the desktop app's code (`desktopApp/`,
  `shared/src/jvmMain/`) builds everything and publishes nothing: a dry run, whose files (the `.msi` and `.msix` too)
  are the run's artifacts, an installer to try on a real computer before tagging. Actions → Release → "Run workflow"
  does the same for any branch. Downloading an artifact needs a signed-in GitHub account
  (`gh run download <run id> -n windows` does it from a terminal).

### The Linux update channels

A Kadans installed on Linux is updated with the rest of the system, by apt (Debian, Ubuntu, Mint, Pop!_OS), dnf
(Fedora) or zypper (openSUSE): the packages register Kadans' repository themselves, as Chrome's and VS Code's do.

- **What a repository is.** A few small files of the GitHub Release, beside the packages: `apt-InRelease` and
  `apt-Packages`, `rpm-repomd.xml`, its signature and what it lists. `tools/release/linux_repos.py` writes and signs them
  in the release workflow. The site's nginx sends `https://kadansplanning.com/apt/` and `/rpm/` to the latest release's
  files, and a package to its own version's. Only the redirect is on the server: GitHub never writes to it.
- **Why not GitHub Pages**: its terms refuse a site that serves an online business, and its 100 GB a month are some 1,300
  updates. Releases have no limit on bandwidth.
- **What the packages install.** `/etc/apt/sources.list.d/kadans.sources` and the key in `/usr/share/keyrings/`;
  `/etc/yum.repos.d/kadans.repo` (openSUSE: a copy in `/etc/zypp/repos.d/`) and the key in `/etc/pki/rpm-gpg/`. Someone who
  writes `Enabled: no` (`enabled=0`) keeps it through every update, and apt's file stays deleted once deleted. Removing
  Kadans takes the channel along. The files are in `clients/app/desktopApp/linux/`.
- **What is refused.** The index is signed, and names each package's checksum; the `.rpm` is signed too. An index or a
  package changed on GitHub, or signed by another key, installs nothing. What a signature cannot show is an old index
  served again: computers would then miss an update, never install something else.
- **The switch is the public key**, `clients/app/desktopApp/linux/kadans.asc`. Without it, a release has no repository, its
  packages no channel, and the site says nothing of one. With it, a release that cannot sign stops before publishing.
- **Checked on every pull request that touches it** (`tools/release/test_linux_channels.py`, with a key made for the run):
  Ubuntu 22.04 and 24.04, Debian 12 and 13, Fedora and openSUSE, each installing, updating, refusing a tampered index, a
  tampered package and another's signature, with the site's own nginx configuration.

**Whoever has the private key can install software as root on every Linux computer with Kadans.** It is made on your
computer, backed up offline, and given to GitHub only in the `release` environment, which the publishing job alone may
read, for a `v*` tag, once you approved that run. Setting it up, once:

1. The key. gpg asks for a passphrase: a long one, kept in your password manager.

   ```bash
   cd ~/Desktop/Projects/Kadans
   mkdir -p ~/.kadans && install -d -m 700 ~/.kadans/linux-signing
   gpg --homedir ~/.kadans/linux-signing --quick-gen-key "Kadans (Linux packages) <support@kadansplanning.com>" rsa4096 sign never
   gpg --homedir ~/.kadans/linux-signing --armor --export > clients/app/desktopApp/linux/kadans.asc
   (umask 077; gpg --homedir ~/.kadans/linux-signing --armor --export-secret-keys > ~/.kadans/linux-signing-key.asc)
   ```

2. The backup: copy `~/.kadans/linux-signing-key.asc` to a USB stick kept away from the computer. Lost, the key cannot be
   made again, and every Linux computer needs Kadans installed by hand once more.
3. GitHub → the repository's Settings → Environments → New environment, `release`: Required reviewers, yourself;
   untick "Allow administrators to bypass"; Deployment branches and tags → Selected → a **tag** rule, `v*`.
4. Its two secrets (the second command asks for the passphrase):

   ```bash
   gh secret set LINUX_SIGNING_KEY --env release < ~/.kadans/linux-signing-key.asc
   gh secret set LINUX_SIGNING_PASSPHRASE --env release
   ```

5. Commit `kadans.asc` with the site it changes (`python3 site/generate.py`), in the pull request of the next version.

The first release with it, in this order: the server first, with nginx recreated (Updating), since every computer that
installs the new package asks for `/apt/` or `/rpm/` from then on; then the tag, and your approval of the run (Actions →
the run → Review deployments); then the site's new words (`git pull` on the server). A Kadans installed before that has
no channel: its notice sends the person to the download page one last time.

- **Replacing the key, in time**: put both public keys in `kadans.asc` for one release still signed by the old one, then
  sign the next with the new. (`linux_repos.py` accepts one key today: it needs that change first.)
- **If it leaks**: delete the two secrets, make a new key (steps 1 to 5) and release a new version with it. Computers with
  the old key refuse that version, so people install it once from the site, and it brings the new key: say so in the
  release's notes (the app shows them) and publicly. Until then the old key's holder could only reach someone by also
  changing the release or the site.

## Updating

```bash
cd kadans && git pull && cd deploy && docker compose up -d --build
```

Every build fetches the newest .NET images first (`pull: true` in `deploy/docker-compose.yml`), so an update also
brings Microsoft's security fixes to the runtime (CVE-2026-114149 was fixed in ASP.NET Core 10.0.15); a cached image
would keep the old one forever. Updating with no new commit is the way to take such a fix alone.

Pending migrations are applied as the new container starts (`Database:MigrateOnStartup`, set by the
image; the log names each one). Migrations only go forward: to undo a bad release, check out the previous
commit, and if its schema is older, restore the last dump first.

nginx reads its configuration when its container starts, and `up -d --build` leaves a running nginx alone. After an
update that changed `deploy/nginx/` (2026-11-13: calendar feed links refused on port 80, calendar files compressed),
recreate it: `docker compose up -d --force-recreate --no-deps nginx`. HTTPS is away for a few seconds.

## The website

`https://kadansplanning.com` is plain files (`site/public`, made by `site/generate.py`: `site/README.md`), served by
the same nginx as the API, under their own certificate. Nothing of it runs in the API: a crawler on the site never takes
one of the API's places, and an API update never touches the site.

1. **DNS.** In Cloudflare, `A` records for `@` and `www` pointing at the server, **DNS only** like `api` (certbot
   checks them over port 80).
2. **`deploy/.env`.** `KADANS_SITE_DOMAIN=kadansplanning.com` (empty: no website).
3. **`docker compose up -d`.** nginx answers the site on port 80 at once; certbot gets one certificate for
   `kadansplanning.com` and `www`, and nginx serves HTTPS within a minute of it (`docker compose logs nginx` →
   `kadans: new certificate, nginx reloaded`). nginx restarts for a few seconds; the API does not.

Afterwards a change to the site is a `git pull`: nginx reads the files from the checkout. A change to `deploy/nginx/`
needs nginx made again, since it reads its configuration once, as it starts, and a plain `docker compose up -d` leaves
a container alone when nothing in the compose file changed:

```bash
cd kadans && git pull && cd deploy && docker compose up -d --force-recreate --no-deps nginx
```

nginx is away for a few seconds; the API does not restart.

- **Addresses.** `/en/…`, `/fr/…`, `/ht/…`, `/es/…`; an address without a language (`/`, the app's `/privacy` and `/terms`)
  goes to the visitor's, from the browser's first language (English when it is none of the four). `www` goes to the
  bare name. A page has one address: another spelling of it (`/en`, `/en/index.html`, `/en/download.html`,
  `/en/download/`) goes to that one. All of these are permanent redirects (301); the one that depends on the
  visitor's language is never kept by a browser (`Cache-Control: no-cache`).
- **Search engines.** Every page declares its address (`rel="canonical"`), itself in the other languages and the
  English one for everyone else (`hreflang`, `x-default`), and has its own description; `sitemap.xml` lists the 24
  pages with the same alternates, and `robots.txt` forbids nothing. The home pages give Google the site's
  name, Kadans (a `WebSite` block, JSON-LD), with `kadansplanning.com` as the alternate it falls back to. The addresses without a language are redirects
  and are named nowhere: when the pages gave them as `x-default` and nginx answered 302, Google indexed them in
  place of the English pages and reported those as "Duplicate, Google chose different canonical than user". In
  Google Search Console's page report, these are meant and need no fix: "Page with redirect" for the `http://`, `www`
  and language-less addresses, and "Blocked by robots.txt" for an installer under `/files/` (GitHub, where it leads,
  forbids crawlers its downloads; the buttons are `rel="nofollow"`). After a change to any of this, resubmit the
  sitemap there. The API's host answers `X-Robots-Tag: noindex`: its few pages (confirming an address, deleting an
  account) are reached from an email or from the website, not from a search.
- **Downloads.** The buttons point at `/files/<name>` and the desktop app's update check at `/desktop/latest.json`;
  nginx sends both to the latest GitHub release, whose files keep the same names. A release changes nothing here.
- **What nginx adds**: HSTS, a Content-Security-Policy that lets a page load its own files only (no inline script, no
  third party, no framing, no form), `nosniff`, a referrer policy; pages kept 10 minutes, the style and the mark a week
  (their addresses carry a hash of their content).

## Proxy and certificates

nginx terminates TLS in front of the API and the website (`deploy/nginx/`), and certbot gets the Let's Encrypt
certificates and renews them; both are services in the compose file. The TLS profile is one file, `nginx/tls.conf`,
for both. Until October 2026 it was Caddy: the load test measured nginx doing
the same work (TLS, HTTP/2, gzip, WebSockets) with half of Caddy's CPU per request (docs/LOADTEST.md).

- **First start.** nginx answers on port 80 only (Let's Encrypt's challenge, and a redirect to HTTPS for everything
  else) until certbot has the certificate; within a minute of it, nginx serves HTTPS
  (`docker compose logs nginx` → `kadans: new certificate, nginx reloaded`). It needs the DNS record pointing here
  and port 80 open; until then certbot retries every 15 minutes (`docker compose restart certbot` tries at once), and
  `docker compose logs certbot` says why.
- **Renewal.** certbot checks twice a day and renews well before the end; nginx reloads by itself. The expiry dates
  are a metric (`kadans_tls_certificate_expiry_timestamp_seconds`, one per certificate, labelled `domain`; the
  dashboard's "Certificate expires in" shows the first to expire), and the alert "Certificate expiring" fires 14 days
  before the first, when there is no certificate at all, or while the website's cannot be obtained (it reads 0).
- **Keep the `letsencrypt` volume**: the certificate and the Let's Encrypt account. Re-issuing the same name is
  rate-limited (5 a week).
- **What nginx does**: TLS 1.2 and 1.3 (Mozilla's intermediate profile), HTTP/2, gzip for the apps' JSON and for
  calendar feeds, HSTS, WebSockets for the hub, no version in the `Server` header, no access log (the metrics count
  requests). On port 80 everything is redirected to HTTPS except calendar feed links, which get a 404: a link asked
  for over plain http has travelled in the clear, and a redirect would let a calendar go on asking that way. Its main
  configuration (`deploy/nginx/nginx.conf`) allows 16,384 connections per worker: each open app holds one, and nginx
  a second to the API. The image's default, 1,024, refused new connections past about 1,000 open apps. It puts the client's own address in `X-Forwarded-For`,
  replacing whatever the client sent: the rate limits are per client, and a client must not pick its own. It asks
  Docker's DNS for the API's address every 10 s, so a recreated API container is found again.
- **Moving from Caddy** (once, on a server that ran it): `git pull`, `docker rm -f kadans-caddy-1`, then
  `docker compose up -d --build --remove-orphans`. Remove Caddy first: it holds ports 80 and 443, and on the first
  server nginx, started while Caddy still had them, came up running but without its network (no ports, no DNS).
  `docker port kadans-nginx-1` must list 80 and 443; if it lists nothing,
  `docker compose up -d --force-recreate --no-deps nginx`. HTTPS is back about a minute later. Once it is,
  `docker volume rm kadans_caddy_data kadans_caddy_config`.

## Subscriptions

Off until the Play product is live (`BILLING_REQUIRED=false`): no paywall, every phone gets its reminders, and every
account may turn on its calendar feed. To switch them on, once OWNER-CHECKLIST → Subscriptions is done:

```bash
cd deploy
# the Play Developer API service account key, readable by the API like the Firebase key
scp play-developer-api.json <user>@<server>:kadans/deploy/secrets/play-developer-api.json
sudo chown "$USER":1654 secrets/play-developer-api.json && chmod 640 secrets/play-developer-api.json
nano .env   # BILLING_REQUIRED=true
            # PLAY_SERVICE_ACCOUNT_FILE=/run/secrets/play-developer-api.json
            # PLAY_NOTIFICATIONS_SERVICE_ACCOUNT=<the Pub/Sub push subscription's service account>
docker compose up -d
```

It can go in two steps, as it did on 2026-12-17: first the key and `PLAY_NOTIFICATIONS_SERVICE_ACCOUNT` without
`BILLING_REQUIRED` (nothing changes for anyone: no paywall), then Play Console's "Send test notification", then
`BILLING_REQUIRED=true` once the free accounts are in. The API logs only the requests that fail, so an accepted
notification leaves no log line (a refused one leaves a 401 and a warning); Prometheus counts both, by status:

```bash
docker compose exec -T prometheus wget -qO- 'http://localhost:9090/api/v1/query?query=sum%20by%20(http_response_status_code)%20(http_server_request_duration_seconds_count%7Bhttp_route%3D%22%2Fbilling%2Fgoogle%2Fnotifications%22%7D)'
```

With `BILLING_REQUIRED=true` the API refuses to start if the key or the notification settings are missing. From
then on an account without a subscription (and not a free account) cannot turn on its calendar feed, and one that had
turned it on gives its calendars an empty calendar until it subscribes: its link is kept. The
Pub/Sub push subscription points at `https://<domain>/billing/google/notifications`, with authentication on (that
service account) and the same URL as audience.

### Free accounts

Some accounts get their phones free, with no store involved: the closed test's testers, the account Google's
reviewers sign in with (Play Console → App access), family. The person signs up (and confirms their address) first, or
signs in with Google once: that creates the account, its username the Gmail address, even though the paywall is what
they see next;
then an admin adds them in the admin console (below): **Free accounts → Add accounts…**, several at once
("marie, jean, rose"), or from an account's own page. A username always finds its account; an address only once it is
confirmed, since anyone can sign up with an address that is not theirs.

A change applies at once, without a restart: the person opens the app again, or taps "Restore my purchase" on the
paywall, and is in; Settings then says "Free access". Removing an account takes the access away at once. Being an
admin gives a phone nothing: only a subscription or a free account does. An admin account needs to be free only if it
signs in on a phone (the desktop app is free for everyone). Keep one account that is not free for testing purchases:
a free account never meets the paywall.

The list lives in the database (`billing.free_accounts`), so the backups keep it. (A first version read it from
`BILLING_FREE_ACCOUNTS` in `deploy/.env`; that is no longer read and can be deleted from it.)

## The admin console

An admin's tasks, from a menu, after one sign-in (password, then the two-factor code), from any machine with the
repository and the .NET SDK:

```bash
dotnet run --project tools/Kadans.Admin                                   # production
dotnet run --project tools/Kadans.Admin -- --api http://localhost:5199    # a server on this machine
```

- **Find accounts / Newest accounts**: by a piece of the name, username or address (several words in any order, each
  found somewhere: "joseph marie"), newest first, a page of 20 at a time:
  each one's sign-up date, whether its address is confirmed, whether it is an admin, free, deactivated, or closed and
  waiting to be erased. An account's page adds how it signs in, how its phones stand (in, or the paywall) and its
  subscription as the store reports it; from there, make its phones free or not, or deactivate it.
- **Free accounts**: the list, **Add accounts…** (several at once; each one that fails says why) and **Remove
  accounts…** (several at once, after a confirmation).
- **Subscriptions at a glance**: whether phones need one, the accounts paid up, the free ones, the accounts by state.
- **Server status**: `/health/live` and `/health/ready`, with their time. Graphs and logs stay in Grafana (Monitoring).

It talks to the API like any client, never to the database: `GET /users` (search), `/billing/free-accounts`,
`/billing/accounts/{id}`, `/billing/summary` and `PUT /users/{id}/deactivate`, each behind the `Admin` role. The
session lives in the process only, is refreshed when its access token runs out, and is revoked on leaving ("Sign out
and quit", or Ctrl+C). Production is reached over https only; plain http only for a server on this machine.
Deactivating an account signs it out everywhere and cannot be undone from the console, so it asks for the username to
be typed; an admin cannot deactivate their own account there. Another server: `--api <url>` or `KADANS_API`; another
username offered at sign-in: `--admin <name>`.

## Backups

The `backup` service writes one compressed dump a day to `deploy/backups/` and keeps two weeks, so data the nightly
retention deletes (ARCHITECTURE → Data retention) is gone from the server two weeks later. That
protects against a bad migration or a mistake – **not** against losing the server. Copy the folder off
the machine on a schedule (provider snapshots, `rclone` to object storage, or `scp` from another computer).

```bash
# restore the newest dump into a running stack (replaces the data)
cd deploy && docker compose stop api
gunzip -c backups/$(ls -t backups | head -1) | docker compose exec -T db psql -U kadans -d kadans -v ON_ERROR_STOP=1 --single-transaction
docker compose start api
```

The dump drops and recreates every Kadans table before loading, inside one transaction: either the
whole restore applies or nothing changes. Test a restore once before you need one.

A dump can hold accounts erased since it was taken (ARCHITECTURE → Account deletion). Save the list of erased
accounts **before** restoring, and hand it back after: the erasure job erases them again within 15 minutes.

```bash
# before the restore
docker compose exec -T db psql -U kadans -d kadans -At -c "SELECT user_id FROM identity.account_deletions WHERE erased_at IS NOT NULL" > erased.txt
# after the restore (and after `docker compose start api`)
while read id; do
  docker compose exec -T db psql -U kadans -d kadans -c "INSERT INTO identity.account_deletions (user_id, requested_at, erase_after) VALUES ('$id', now(), now()) ON CONFLICT (user_id) DO UPDATE SET erased_at = NULL, erase_after = now();"
done < erased.txt
```

## Monitoring

Prometheus, Loki and Grafana run next to the API (ARCHITECTURE → Observability). They need three lines in
`deploy/.env` (an `.env` made before them lacks them, and `docker compose up` says so):

```bash
cd deploy
echo "GRAFANA_ADMIN_PASSWORD=$(openssl rand -hex 24)" >> .env
echo "ALERT_EMAIL=you@example.com" >> .env            # where alerts go
echo "ALERT_FROM_ADDRESS=alerts@kadansplanning.com" >> .env   # on the Resend-verified domain; a bare address
docker compose up -d
```

Grafana is never on the internet: it listens on the server's loopback. From your machine:

```bash
ssh -L 3000:127.0.0.1:3000 <you>@<server>     # then http://localhost:3000, user admin, GRAFANA_ADMIN_PASSWORD
```

- **Dashboard:** the home page after signing in (also Dashboards → Kadans → Kadans).
- **Alerts:** Alerting → Alert rules (twelve, provisioned from `deploy/observability/grafana/provisioning/alerting/`).
  Alerting → Contact points → owner → Test sends a test email: do it once after the first start.
- **Searching logs:** Explore → Loki. Every property of an event is a field, nested ones joined with `_`:

  ```logql
  {service_name="kadans-api"} | detected_level="error"
  {service_name="kadans-api"} | RequestPath="/todos" | StatusCode >= 500
  {service_name="kadans-api"} | UserId="<id>"
  sum by (RequestPath) (count_over_time({service_name="kadans-api"} | StatusCode >= 400 [1h]))
  ```

- **Numbers over time:** Explore → Prometheus, e.g. the p95 of each route over 5 minutes:

  ```promql
  histogram_quantile(0.95, sum by (le, http_route) (rate(http_server_request_duration_seconds_bucket[5m])))
  ```

If the tunnel answers "connect failed: Connection refused", Grafana is not running on the server: `docker compose ps
grafana` and `docker compose logs --tail 30 grafana` say why (its last line names a bad setting, e.g. an
`ALERT_FROM_ADDRESS` written as `Name <address>`).

Retention is 30 days for both (Prometheus also stops at 2 GB). The dashboard and the alerts are files in the
repository: edit them there and `docker compose up -d` (Grafana does not keep changes made in its UI to them).

On a development machine the same stack runs with `docker compose -f deploy/observability/compose.dev.yml up -d`:
Grafana at http://localhost:3000 without a login, alert emails caught by Mailpit at http://localhost:8025, and the API
started with `dotnet run` (Development) already sends there.

## Operating

- Logs: Grafana → Explore → Loki (Monitoring above), or `docker compose logs -f api`: Serilog writes to the console
  too, and Docker keeps 5 × 10 MB per service (`x-logging` in the compose file), so a flood cannot fill the disk.
  Successful, fast requests are not logged; the metrics count them.
- Rate limits, per client address (the real one: nginx replaces `X-Forwarded-For` with it; IPv6 counts per /64).
  Sign-up, forgot password, resend confirmation and email change: 5 per 15 minutes. Sign-in, 2FA codes and
  password change: 20 a minute. "Export my data": 10 per 15 minutes (`RateLimiting__ExportPer15Minutes`).
  Everything else: 300 a minute. Health checks are never limited. Calendar feed
  links are counted apart, 600 a minute per address (`RateLimiting__FeedPerMinute`: Google's and Apple's servers read
  many people's feeds from the same addresses), and each link 60 times an hour wherever from
  (`Tasks__CalendarFeedFetchesPerHour`). On top of
  that, one confirmation, reset or email-change mail per address every 2 minutes. Over a limit the API answers
  429 with `Retry-After` and logs `Rate limit reached by <client> on <request>`
  (`docker compose logs api | grep "Rate limit"`). To change a number, add it to the `api` service's
  `environment` in the compose file, e.g. `RateLimiting__CredentialsPerMinute: "40"`.
- Server busy (admission control, ARCHITECTURE → Rate limiting): the API works on 32 requests at a time and lets 128
  more wait up to 2 s; past that it answers 503 "The server is busy" with `Retry-After: 5`, logs `Server busy: <n>
  request(s) turned away` at most every 10 s, and the "Server busy" alert fires. Once after a burst is survivable;
  daily means the server is too small for its users (the load test's capacity: docs/LOADTEST.md). The numbers are
  `Admission__MaxConcurrentRequests`, `Admission__QueueLimit`, `Admission__QueueTimeoutMilliseconds` and
  `Admission__RetryAfterSeconds` in the `api` service's `environment`. Keep `MaxConcurrentRequests` below the database
  pool (40): above it, requests wait for a connection instead, up to 15 s, and fail there.
- Postgres is tuned for this server in the compose file (`db` → `command`: cache, SSD costs, no JIT). With more memory,
  raise `shared_buffers` to a quarter of it and `effective_cache_size` to three quarters. The costliest queries:

  ```bash
  docker compose exec db psql -U kadans -d kadans -c "CREATE EXTENSION IF NOT EXISTS pg_stat_statements"   # once
  docker compose exec db psql -U kadans -d kadans -c "SELECT round(total_exec_time) AS ms, calls, left(query, 120)
    FROM pg_stat_statements ORDER BY total_exec_time DESC LIMIT 10"
  ```
- OS updates: `sudo apt update && sudo apt upgrade`, and `unattended-upgrades` for security patches.
- Certificates: certbot renews them (Proxy and certificates above); keep the `letsencrypt` volume.
- Secrets live only in `deploy/.env` and `deploy/secrets/` on the server (both git-ignored). Changing
  `JWT_KEY` signs everyone out, invalidates emailed links not yet opened and ends every calendar feed link (each
  person turns theirs on again in Settings and gives the new link to their calendar); changing `POSTGRES_PASSWORD`
  in `.env` does not change the password already stored in the database volume.
- Emailed links (confirm email, reset password, confirm a new email) carry tokens protected by ASP.NET
  Core Data Protection. Its key ring is in the database (`identity.data_protection_keys`), encrypted with
  a key derived from `JWT_KEY`: links survive updates, and a database dump alone cannot forge them.
- Calendar feed links (ARCHITECTURE → "The calendar feed") are signed with another key derived from `JWT_KEY`; the
  database keeps only what is signed, so a dump alone opens no feed. A link is never written to a log: a refused or
  slow read shows as `/calendar/feed/…`. Someone whose link got out replaces it in Settings; there is nothing to do
  on the server. How many are read: `kadans_calendar_feed_fetches_total` by outcome (`refused`: links that are
  unknown, replaced, turned off, or of a closed account; `withheld`: an empty calendar, the account has no
  subscription).

## Other hosts

Any platform that runs a container works with the same `Dockerfile`. Requirements to carry over:

- one instance, always on, no scale-to-zero; WebSockets allowed;
- the platform terminates TLS and forwards to port `8080` (the image already trusts `X-Forwarded-*`);
- a Postgres 16+ database, its connection string in `ConnectionStrings__kadans` (append
  `;GSS Encryption Mode=Disable` unless the database uses Kerberos – otherwise Npgsql logs
  "Cannot load library libgssapi_krb5.so.2" at start, harmless but alarming);
- the variables listed in `deploy/docker-compose.yml` under `api.environment` (double underscore = `:`);
- the Firebase key as `Push__Firebase__CredentialsJson` (the whole JSON in one secret) when mounting a
  file is not possible;
- a health check on `/health/ready`.
