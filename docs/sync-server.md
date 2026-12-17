# Dosis sync server

A small self-hosted server that lets several devices running Dosis share one data set.

It is a single JVM process (Kotlin, Ktor CIO) that stores everything in one SQLite file. It never looks inside your records: each record is an opaque JSON string, and the server only reads the envelope (table, id, timestamp, device).

> **Privacy.** Records are stored in plain text (`enc = 0`), so whoever runs the server can read the health data on it. Run it on a machine you control, put it behind TLS, and protect the database file and its backups like any other medical record.

> **One account = one household.** All tokens of one user (see [Tokens](#tokens)) share one data set: every person in it, with their medicines, doses, vitals and names. There is no per-person access control: any device of the household can see and change everyone's data. Another household (for example a friend who looks after his own children) uses its own server or at least its own user.

## Contents
- [Run it locally](#run-it-locally)
- [Configuration](#configuration)
- [Tokens](#tokens)
- [Container image](#container-image)
- [Podman (rootless)](#podman-rootless)
- [Run it as a service with Quadlet](#run-it-as-a-service-with-quadlet)
- [Docker](#docker)
- [TLS with Caddy](#tls-with-caddy)
- [Connect the app](#connect-the-app)
- [Smoke test](#smoke-test)
- [Backups and restore](#backups-and-restore)
- [Upgrades](#upgrades)
- [People (Dosis 0.7)](#people-dosis-07)
- [Protocol v1](#protocol-v1)

## Run it locally

You need JDK 17 or newer. From the repository root:

```sh
./gradlew -PserverOnly=true :server:installDist     # no Android SDK needed
server/build/install/dosis-server/bin/dosis-server gen-token alice
```

`gen-token` prints the new token on **stdout**. The explanatory tokens-file lines go to **stderr**, so you can capture just the token (see [Tokens](#tokens)). Keep the token: it is shown only once. To set up an Android phone by scanning instead of typing, add `--qr` and the server's address (see [Connect with a QR code](#connect-with-a-qr-code)). Then start the server:

```sh
DOSIS_TOKENS="alice:dsk_…" DOSIS_HOST=127.0.0.1 \
  server/build/install/dosis-server/bin/dosis-server
```

Check that it answers:

```sh
curl http://127.0.0.1:8080/health                                       # {"status":"ok"}
curl -H "Authorization: Bearer dsk_…" http://127.0.0.1:8080/api/v1/info # {"serverTime":…,"version":"0.8.0","protocol":1}
```

During development, `DOSIS_TOKENS=a:x ./gradlew :server:run` also works. Stop it with Ctrl+C.

## Configuration

Command-line flags override environment variables.

| Environment | Flag | Default | Meaning |
|---|---|---|---|
| `DOSIS_DB` | `--db PATH` | `./dosis.db` (`/data/dosis.db` in the image) | SQLite database file. Missing parent folders are created. |
| `DOSIS_HOST` | `--host HOST` | `0.0.0.0` | Address to listen on. Use `127.0.0.1` when a proxy runs on the same host. |
| `DOSIS_PORT` | `--port N` | `8080` | Port to listen on. In the container, change it with `DOSIS_PORT`, not `--port`: the health check reads `DOSIS_PORT`. |
| `DOSIS_TOKENS` | | | Comma-separated `user:token` pairs. |
| `DOSIS_TOKENS_FILE` | `--tokens-file PATH` | | A file with one token per line (see below). |
| `DOSIS_TRUST_PROXY` | `--trust-proxy` | `false` | Take the client IP from `X-Forwarded-For`. Turn it on only behind your own reverse proxy. |
| `JAVA_OPTS` | | | Extra JVM options, read by the start script. |

The server refuses to start without at least one token.

Other commands:
- `dosis-server gen-token [--qr URL] [USER]`
- `dosis-server --version`
- `dosis-server --help`

## Tokens

Give every device its own token (recommended): you can then remove one device without touching the others. **Show connect code** in the app shares the showing device's token instead, so both devices share its rate limit (60 requests a minute; a brief "try again" wait is possible) and are removed together. The **user** part decides which data the token can see: all tokens of `alice` share one data set, and `bob` can never see it. A user is a household: give every device of the household a token of the same user, and another household a different user. Tokens can't be limited to some people of a household.

Tokens-file format (`#` starts a comment):

```text
# user:token                       plaintext token
alice:dsk_3q2…
# user:sha256:<hex>                only the SHA-256 of the token; the file holds no secret
alice:sha256:<64 hex characters printed by gen-token>
bob:sha256:<64 hex characters printed by gen-token>
```

`dosis-server gen-token alice` prints the token on stdout and both ready-made tokens-file lines on stderr. Put the hashed line in the file and type the token into the app (or scan it: see [Connect with a QR code](#connect-with-a-qr-code)).

With the container image:

```sh
podman run --rm -it --log-driver=none localhost/dosis-server:0.8.0 gen-token alice
# copy the "alice:sha256:…" line into tokens.txt, enter the token in the app, then clear the terminal
```

Container output is kept in the system journal unless you pass `--log-driver=none`. A token that ends up there can be read back later with `journalctl`, so always pass it when the output contains a token. With `-t`, the container's stdout and stderr arrive mixed on one stream (with `\r\n` line ends), so don't capture `podman run -it` output in a variable.

To capture only the token, for example in a script, use the `installDist` build (see [Run it locally](#run-it-locally)), drop stderr and hash it yourself:

```sh
TOKEN=$(server/build/install/dosis-server/bin/dosis-server gen-token alice 2>/dev/null)
printf 'alice:sha256:%s\n' "$(printf %s "$TOKEN" | sha256sum | cut -d' ' -f1)" >> tokens.txt
echo "$TOKEN"     # type this into the app on one device, then forget it
```

- **Prefer the hashed lines in a tokens file.** Anyone who can run `podman inspect`/`docker inspect` or read the process environment sees plaintext `DOSIS_TOKENS` values.
- **Revoke** a lost phone's token: delete its line and restart the server. With a podman secret, recreate the secret (see below).
- Tokens must be long and random. Use `gen-token`; short tokens like `x` are for local tests only.
- After 20 failed logins in a minute from one IP, that IP gets `429` until the limit refills. Each token may make 60 requests per minute.

### Connect with a QR code

`gen-token --qr URL` also draws a QR code in the terminal. The Android app scans it in Settings → Data → Connect… → **Scan QR code**, which fills in the address and the token. You still tap **Next**, and the app checks the server and asks you to confirm, as with a typed token.

```sh
podman run --rm -it --log-driver=none localhost/dosis-server:0.8.0 \
  gen-token --qr https://dosis.example.com alice
# or, with the installDist build:
server/build/install/dosis-server/bin/dosis-server gen-token --qr https://dosis.example.com alice
```

- **URL** is the address the phone will use: `https://host[:port][/path]`, without `?`, `#` or `user:pass@`. Plain `http://` is accepted only for `localhost`, `127.0.0.1` and `10.0.2.2` (the emulator's view of your computer), with a note on stderr, because only debug builds of the app accept it. Anything else stops with exit code 2 and this message:
  `error: --qr needs https://host[:port][/path] (plain http only for localhost, 127.0.0.1 or 10.0.2.2, which only debug builds of the app accept)`
- The code holds `dosis1:<address>#<token>`. A phone's ordinary camera app shows it as text and doesn't open a browser.
- stdout is still the token alone, and with `USER` the tokens-file lines still go to stderr. The QR code goes to stderr too, as black-on-white blocks that scan on dark and light terminal themes. It is always written as UTF-8, also under a `C`/POSIX locale, so the terminal must show UTF-8.
- `--qr` needs an interactive terminal (stdin and stderr). Otherwise, for example with stderr redirected or in a container started without `-it`, it stops with exit code 2 and prints no token:
  `error: --qr needs an interactive terminal. With a container: podman run --rm -it --log-driver=none IMAGE gen-token --qr URL [USER]`
- After the code it prints: `Scan this in Dosis: Settings → Data → Connect… → Scan QR code. It is the key to this user's data: don't let anyone photograph it. When done, clear this terminal and its scrollback.` Do that: whoever photographs the code, or scrolls back to it, has the token.

## Container image

Build from the **repository root**. The root `.dockerignore` is an allowlist, so only the Gradle files, `server/` (minus `compose.yaml`, `deploy/`, any `*tokens*.txt` and `*.db`) and `protocol/` enter the build context. Personal data such as `private/`, `local.properties` and keystores never does.

```sh
podman build --format docker -f server/Dockerfile -t localhost/dosis-server:0.8.0 .
# or
docker build -f server/Dockerfile -t localhost/dosis-server:0.8.0 .
```

About the image:
- It runs as the non-root user `dosis`, declared numerically as `USER 10001:10001`.
- The database lives in the volume at `/data/dosis.db`. `/data` is owned by 10001 with mode 700.
- It has a `HEALTHCHECK` that runs `curl` against `/health` every 30 s. **Podman keeps it only when you build with `--format docker`.** The default OCI format silently drops it. You can also give it at run time with `--health-cmd`, as the Quadlet unit below does.
- The Gradle build uses a cache mount (`RUN --mount=type=cache`), so rebuilds don't download Gradle and the dependencies again. It works with podman/buildah and with Docker BuildKit (the default builder since Docker 23).
- The SQLite driver unpacks a native library into `/tmp`. With a read-only root filesystem, mount `/tmp` as a tmpfs that allows exec: `--tmpfs /tmp:rw,exec,nosuid,nodev,size=64m`. Docker's plain `--tmpfs /tmp` is `noexec`, which stops the driver from loading that library.
- The base images are fully qualified (`docker.io/library/eclipse-temurin:21-jre`) because podman refuses short names when it can't ask. Pin them by `@sha256:` digest for reproducible releases.

## Podman (rootless)

These steps run as your normal user. No root or daemon is needed.

```sh
# 1. Build (see above), then make a token for each device. Copy the "alice:sha256:…" line
#    into tokens.txt. Add --qr https://your.server to scan it with the phone (see Tokens).
podman run --rm -it --log-driver=none localhost/dosis-server:0.8.0 gen-token alice

# 2. Store the tokens file as a podman secret: it is not visible in `podman inspect`, and
#    nothing has to stay on disk next to the container.
podman secret create dosis_tokens tokens.txt

# 3. A named volume: on first use podman copies the image's /data, so it is already owned
#    by uid 10001. No chown needed.
podman volume create dosis-data

# 4. Run.
podman run -d --name dosis \
  -p 127.0.0.1:8080:8080 \
  -v dosis-data:/data \
  --secret dosis_tokens,uid=10001,gid=10001,mode=0400,target=/etc/dosis/tokens \
  -e DOSIS_TOKENS_FILE=/etc/dosis/tokens \
  --read-only --tmpfs /tmp:rw,exec,nosuid,nodev,size=64m \
  --cap-drop ALL --security-opt no-new-privileges \
  localhost/dosis-server:0.8.0

podman healthcheck run dosis && echo healthy     # needs the --format docker build
curl -fsS http://127.0.0.1:8080/health
```

Notes:
- **Secret options.** Podman mounts secrets root-owned with mode 0400 by default, and the server (uid 10001) could not read them. Hence `uid=10001,gid=10001,mode=0400`. With `--read-only`, such a secret can't go to the default `/run/secrets/…`, so give it an explicit `target=`.
- **Changing tokens.** `podman secret rm dosis_tokens && podman secret create dosis_tokens tokens.txt`, then recreate the container (`podman rm -f dosis` and run again; the data stays in the volume).
- **Bind mount instead of a named volume.** In rootless podman, uid 10001 in the container maps to a sub-uid on the host. Give the folder to it with `podman unshare`, and add `:Z` on SELinux hosts (Fedora, RHEL) so the container may use it:
  ```sh
  mkdir -p ./dosis-data
  podman unshare chown 10001:10001 ./dosis-data
  podman run … -v ./dosis-data:/data:Z …
  ```
  Without the chown, the server fails at start-up because it can't create `/data/dosis.db`. A plain `sudo chown 10001` is wrong for rootless podman, because the host uid 10001 is not the container's uid 10001.
- **Tokens file as a bind mount** (instead of a secret): `-v ./tokens.txt:/etc/dosis/tokens.txt:ro,Z -e DOSIS_TOKENS_FILE=/etc/dosis/tokens.txt`. The file must be world-readable (`chmod 644`). That's fine for hashed lines.
- **Ports below 1024** (for example a Caddy container on 80/443) need `sysctl net.ipv4.ip_unprivileged_port_start=80` for rootless podman, or run Caddy on the host.

## Run it as a service with Quadlet

[`server/deploy/dosis.container`](../server/deploy/dosis.container) is a Quadlet unit with the same settings as the `podman run` above. It also restarts the container when the health check fails. Quadlet doesn't read the image's `HEALTHCHECK`, so the unit declares its own.

```sh
podman secret create dosis_tokens tokens.txt          # once
mkdir -p ~/.config/containers/systemd
cp server/deploy/dosis.container ~/.config/containers/systemd/
systemctl --user daemon-reload                         # generates dosis.service
systemctl --user start dosis.service
systemctl --user status dosis.service
loginctl enable-linger "$USER"                         # start at boot, keep running after logout
journalctl --user -u dosis.service                     # logs (no tokens or health data)
```

The unit expects the image tag `localhost/dosis-server:0.8.0`. Change `Image=` if you use another tag. To upgrade, rebuild with the same tag and run `systemctl --user restart dosis.service`.

## Docker

```sh
docker run --rm -it --log-driver=none localhost/dosis-server:0.8.0 gen-token alice   # token, then the tokens-file lines
```

Docker also keeps container output (in its log files) unless you pass `--log-driver=none`. Create `tokens.txt` with the hashed line, then run:

```sh
docker run -d --name dosis --restart unless-stopped \
  -v dosis-data:/data \
  -v "$PWD/tokens.txt:/etc/dosis/tokens.txt:ro" \
  -e DOSIS_TOKENS_FILE=/etc/dosis/tokens.txt \
  --read-only --tmpfs /tmp:rw,exec,nosuid,nodev,size=64m \
  --cap-drop ALL --security-opt no-new-privileges \
  -p 127.0.0.1:8080:8080 \
  localhost/dosis-server:0.8.0
```

- A **named** volume gets the right owner automatically. A **bind mount** must be owned by uid 10001 (`sudo chown 10001:10001 ./data`; with rootful Docker the uids are the same inside and out).
- `tokens.txt` must be readable by uid 10001. Mode 644 is fine for hashed lines.
- `docker ps` shows `(healthy)` once the health check passes.

## TLS with Caddy

The server speaks plain HTTP. Put a TLS-terminating proxy in front of it and don't publish port 8080 to the internet. Caddy gets and renews certificates from Let's Encrypt automatically.

**Use a real certificate.** Android apps trust only the system certificate authorities, not user-installed ones. Self-signed certificates and private CAs therefore fail, and newer Android versions also check Certificate Transparency. A domain name pointing at your server and Caddy's automatic certificate are the easiest way to get it right. If the certificate isn't trusted, the app says "This phone doesn't trust the server's certificate" instead of "Can't reach the server".

Caddy's `tls internal` (its own private CA) is **for tests only**: release builds of the app reject it, and that is intended. Don't use it for a server your phones depend on.

**Caddy on the host** (the Quadlet/`podman run` setup above, port 8080 on 127.0.0.1):

```caddyfile
dosis.example.com {
    reverse_proxy 127.0.0.1:8080
}
```

Add `-e DOSIS_TRUST_PROXY=true` (or `Environment=DOSIS_TRUST_PROXY=true` in the Quadlet unit).

### Compose with Caddy

[`server/compose.yaml`](../server/compose.yaml) runs the server and Caddy together, with the same hardening flags. The server isn't published, so only Caddy can reach it. [`server/deploy/Caddyfile`](../server/deploy/Caddyfile) holds the domain.

```sh
cd server
# tokens.txt: hashed lines (see Tokens). Edit deploy/Caddyfile: your domain.
docker compose up -d --build        # or: podman compose up -d --build
```

Caddy starts after the server's health check passes. `DOSIS_TRUST_PROXY=true` is set because Caddy adds `X-Forwarded-For`. The server uses the right-most entry. Without it behind a proxy, every request seems to come from the proxy's IP, and a few failed logins would lock out every user for a minute.

In the app, enter `https://dosis.example.com` and the token.

## Connect the app

| Where the server runs | URL to enter in the app | Works with |
|---|---|---|
| Same computer as the Android **emulator** | `http://10.0.2.2:8080` (10.0.2.2 is the emulator's alias for the host) | debug builds only |
| A phone over USB, server on your computer | `adb reverse tcp:8080 tcp:8080`, then `http://127.0.0.1:8080` | debug builds only |
| Behind Caddy with a real certificate | `https://dosis.example.com` | all builds |

- **Debug builds** allow plain HTTP only to `10.0.2.2`, `localhost` and `127.0.0.1`. **Release builds** allow HTTPS only. A LAN address such as `http://192.168.1.10:8080` doesn't work in either.
- For the emulator, publish the port on the host's loopback (`-p 127.0.0.1:8080:8080`). The emulator reaches it through 10.0.2.2.
- On Android 17 and newer, a server on the local network (192.168.x.x, 10.x, 100.64.x.x–100.127.x.x as used by carrier NAT and Tailscale, `.local`) also needs the app's "local network" permission.

**Connect code.** The quickest way is a connect code: the address, `#`, then the token, e.g. `https://dosis.example.com#dsk_…`. Whoever runs the server builds it by joining the address and the phone's token with `#`, and passes it on privately (it works like a password). In Settings → Data → Connect…, tap **Paste connect code** (it reads the clipboard), or paste the code into either field. A pasted code is split into the address and token fields at once. A code **typed** by hand is split only when you tap **Next**. Next then checks the address and token with the server (Checking…) and shows an error in place or goes on to the confirm step. The app never contacts the server while you type, so a half-typed address never receives the token.

## Smoke test

[`scripts/server-smoke.sh`](../scripts/server-smoke.sh) builds the image and runs it with the hardened flags above. It uses only synthetic data. It then checks `gen-token`, `/health`, `/info` with a good and a bad token, uid 10001, the read-only root, and the health check. It also pushes a dose with one token, pulls it with a second token of the same user, and confirms another user sees nothing. Finally it checks that data survives a restart, that `DELETE /api/v1/data` rotates the epoch, and that the logs contain no token or record content. Everything it creates is named `dosis-smoke-*` and removed on exit.

```sh
scripts/server-smoke.sh                    # podman
DOCKER=docker scripts/server-smoke.sh      # docker
SKIP_BUILD=1 IMAGE=localhost/dosis-server:0.8.0 scripts/server-smoke.sh
```

It needs `curl`, `jq` and `sha256sum`.

## Backups and restore

Everything is in one SQLite file in WAL mode. A plain `cp` of `dosis.db` while the server runs can miss recent writes, which sit in `dosis.db-wal`. Use one of these methods.

**Online backup** (safe while the server runs; needs the `sqlite3` CLI):

```sh
sqlite3 /path/to/dosis.db ".backup '/backups/dosis-$(date +%F).db'"
```

With a container and a named volume (shown with podman; `docker run` takes the same arguments):

```sh
podman run --rm -v dosis-data:/data:ro -v "$PWD:/backup:Z" docker.io/library/alpine:3 \
  sh -c 'apk add -q sqlite && sqlite3 /data/dosis.db ".backup /backup/dosis-$(date +%F).db"'
```

**Offline backup:** stop the server, then copy `dosis.db`. Also copy `dosis.db-wal` and `dosis.db-shm` if they exist. A clean shutdown merges the WAL into the main file.

**Restore:** stop the server, replace `dosis.db` with the backup (and delete any old `-wal` and `-shm` files), then start the server again.
- Devices that synced after the backup was taken hold cursors the restored database has never issued.
- The server notices this, changes those users' **epoch**, and every device then uploads all its data again.
- Nothing newer than the backup is lost, as long as one device still has it.

Encrypt backups and keep them as private as the database itself.

## Upgrades

Pull or rebuild, then restart. The schema version is stored in `PRAGMA user_version` and migrations run at start-up. A server refuses to open a database created by a newer version, so it never damages one.

**From 0.7.0 to 0.8.0.** No database or protocol change: rebuild the image with the new tag and recreate the container on the same volume. Dosis 0.6, 0.7 and 0.8 apps all work with server 0.8.0.

**From Dosis 0.6 (server 0.4.0) to 0.7.0.** There is no database migration: both use schema 1, and 0.7.0 only accepts one more table (`person`). Take a backup first anyway (see [Backups and restore](#backups-and-restore)), rebuild the image with the new tag, and recreate the container on the same volume. Going back to 0.4.0 also works on the same file: it keeps the stored people and still hands them to the phones, but refuses new people and changes to them. Before you add a second person in the app, read [People](#people-dosis-07).

## People (Dosis 0.7)

Dosis 0.7 tracks medicines for several people (for example you, your partner and two children). On the server this is one more table, `person`, plus a few keys inside the records of the other tables. The server never reads them; the protocol is still v1.

**Update in this order:**
1. **Your own phone and the server first.** Update the server to 0.7.0 and your own phone to Dosis 0.7. Open the app on your phone and give the existing medicines' person a name.
2. **Then every other device** of the household (phones, desktop, web).
3. **Only then add the second person.** Until every device is updated, the app warns before adding one, and it refuses while the server is older than 0.7.0 ("Update the sync server first").

The first updated device that opens the app asks whose the existing medicines are, for the whole household. That's why it should be your phone.

**What works with what** (Dosis 0.6 ships server 0.4.0):

| | Server 0.4.0 | Server 0.7.0 |
|---|---|---|
| **Dosis 0.6 device** | as before | Keeps syncing as before. It doesn't know people: it shows and rings for every medicine of everyone, and its "Take all" logs everyone's doses of that minute. When it edits a medicine, the person assignment is dropped from the server's copy until a 0.7 device restores it (automatically, on its next sync). |
| **Dosis 0.7 device** | Everything but people syncs. People stay on the device (the server answers `unknown_table`); medicines of a person another device doesn't know show "?" and still ring. Adding a person is refused. | Everything syncs. |

**Which phone rings for whom** is chosen on each phone (Settings → Data → Reminders on this device). That choice is never sent to the server and is not in backups. A person added on another phone rings on this phone until you turn them off here. When sync is off on that phone, its token is refused, or its last successful sync is more than 24 hours old, the phone rings for everyone, so a stale choice never hides a dose.

**A phone may wake for people it doesn't ring for.** Alarms are scheduled for every dose of the household, and the phone decides when the alarm fires whether to ring. So the phone can wake up briefly at another person's dose time without making a sound, and the alarm-clock time in the status bar can show that person's next dose.

**People and privacy.** Names and labels are household data like medicine names: stored in plain text on the server, sent to every device of the user, never written to the server's log. See the [one account = one household](#dosis-sync-server) note at the top.

## Protocol v1

The wire format is frozen. The client copy is `shared/src/commonMain/kotlin/com/hazzatur/dosis/shared/sync/SyncProtocol.kt`, the server copy is `server/src/main/kotlin/com/hazzatur/dosis/server/Protocol.kt`, and both test suites parse `protocol/sync-v1-golden.json`. Any envelope change needs a new `protocol` number.

Changes inside protocol v1 are additive only: a new table, or new keys inside `data`. Dosis 0.7 added the `person` table and person keys; both test suites also parse `protocol/person-record-golden.json`.

### Endpoints

| Method and path | Auth | Purpose |
|---|---|---|
| `GET /health` | none | `{"status":"ok"}` for health checks |
| `GET /api/v1/info` | Bearer | `ServerInfo {serverTime, version, protocol}`; the app uses it to test a URL and token |
| `POST /api/v1/sync` | Bearer | push changes and pull newer ones (below) |
| `DELETE /api/v1/data` | Bearer | delete all of the caller's records and rotate the epoch; answers `{"deleted":N,"epoch":"…"}` |

### `POST /api/v1/sync`

Request: `SyncRequest {protocol: 1, deviceId, since: String?, changes: [SyncRecord]}`.

Each `SyncRecord` is `{table, id, updatedAt, updatedBy, deleted, enc, data}`:
- `table` is one of `prescription`, `medication`, `dose`, `vital`, `instruction`, `appointment`, `person` (`person` since server 0.7.0).
- `updatedAt` is the device's hybrid-logical-clock stamp (epoch ms).
- `updatedBy` is the device id.
- `data` is the entity JSON as a string. The server stores it byte for byte and never parses it.

**People (since 0.7.0).** A `person` record's `data` is `{id, name, label, colorArgb, sortOrder, createdAt, updatedAt, updatedBy, deleted}`. Deleting a person sends a tombstone that keeps `name` and `label`, so rows that still point at it can show who they were for. The records of `prescription`, `medication`, `vital`, `instruction` and `appointment` carry `personId`, `personAt` and `personBy` in `data` (`medication` also `groupName`). `personAt`/`personBy` are the person assignment's own stamp, merged on the devices independently of the row's stamp. Doses have no person: a dose belongs to its medication's person. Records without these keys (written by Dosis 0.6) belong to the default person `person-default` until a 0.7 device restores the assignment.

What the server does, in one transaction:
1. **Applies every accepted change with last-write-wins.** A change replaces the stored row only if `(updatedAt, updatedBy)` is greater, comparing `updatedAt` first, then `updatedBy` as a string.
   - An equal or older pair is a no-op. So replaying a push is harmless, and it does not create a new sequence number.
   - Deletes are rows with `deleted = true` (tombstones). They are kept, so other devices learn about them.
2. **Gives each stored change the next global sequence number.**
3. **Returns the caller's rows with `seq > since`,** in `seq` order, at most 500 at a time.

Response: `SyncResponse {cursor, changes, hasMore, rejected, serverTime, epoch}`.
- `cursor` is the `seq` of the last row returned. If nothing was returned, it is the current maximum, so it never goes backwards. Send it as `since` next time; a missing or empty `since` means "from the beginning".
- `hasMore = true`: call again with the new cursor (with or without more changes).
- The client's own pushes come back in `changes` too. Clients ignore them because their key is equal.
- `rejected` lists changes that were refused, as `{table, id, reason}`. Other changes in the same request are still applied.
- `serverTime` is the server clock (epoch ms), so clients can detect clock skew.
- `epoch` is the caller's namespace generation. When it differs from the one a client stored, the client must mark all its rows dirty, reset its cursor and sync again. It changes after `DELETE /api/v1/data` and after the server database is restored from a backup.

### Rejection reasons

| `reason` | Cause | What the client does |
|---|---|---|
| `future_timestamp` | `updatedAt > serverTime + 24 h` | restamp at `min(now, serverTime)` and retry once |
| `unknown_table` | `table` is not one of the seven (`person` counts since 0.7.0; a 0.4.0 server rejects it) | keep the row local; Dosis 0.7 treats a rejected `person` as "old server" |
| `invalid_id` | `id` empty or longer than 200 characters | keep the row local |
| `invalid_stamp` | negative `updatedAt`, negative `enc`, or `updatedBy` longer than 200 characters | keep the row local |
| `data_too_large` | `data` larger than 64 KiB (UTF-8) | keep the row local |

### Limits and errors

| Status | `error` code | When |
|---|---|---|
| 400 | `invalid_json` | the body is not a `SyncRequest` (for example, `deviceId` is missing) |
| 400 | `unsupported_protocol` | `protocol != 1` |
| 400 | `too_many_changes` | more than 1000 changes in one request |
| 400 | `invalid_cursor` | `since` is not a non-negative integer string |
| 400 | `invalid_device_id` | `deviceId` is blank or longer than 200 characters |
| 401 | `unauthorized` | missing or unknown Bearer token (sent with `WWW-Authenticate: Bearer`) |
| 413 | `body_too_large` | body over 1 MiB; clients split pushes into batches of about 800 KB |
| 429 | `rate_limited` | more than 60 requests per minute for one token (sent with `Retry-After`) |
| 429 | `too_many_auth_failures` | more than 20 failed logins per minute from one IP (sent with `Retry-After`) |
| 500 | `internal_error` | a bug; the log names the exception class only |

Error bodies are `{"error":"<code>","message":"<text>"}`.

### Storage

```sql
record(user, tbl, id, seq, updated_at, updated_by, deleted, enc, data, PRIMARY KEY(user, tbl, id))
UNIQUE INDEX record_user_seq ON record(user, seq)
meta(k, v)   -- 'seq' = global sequence; 'epoch:<user>' = that user's epoch
```

The server uses one SQLite connection. A single lock guards every read and write, so sequence numbers become visible in order and a cursor can never skip a row. The pragmas are `journal_mode=WAL`, `synchronous=FULL` and `busy_timeout=5000`.

Logs contain the method, path and status of each request. They never contain tokens, request bodies or record contents.
