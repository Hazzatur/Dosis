# Dosis on the web

Dosis for the web is the same app as on Android (the shared Compose UI) compiled to WebAssembly. It is a set of
static files that you host yourself. There is **no project-hosted instance**: whoever serves the files can change
the code and read the data in the browser, so serve it yourself, next to your own sync server if you have one.

Your phone stays your alarm. The web version reminds you only while a Dosis tab is open (see [Reminders](#reminders)).

- [What you need](#what-you-need)
- [Build](#build)
- [Self-hosting behind Caddy](#self-hosting-behind-caddy)
- [Your data in the browser](#your-data-in-the-browser)
- [Reminders](#reminders)
- [One tab at a time](#one-tab-at-a-time)
- [Privacy and security](#privacy-and-security)
- [Testing](#testing)

## What you need

A current desktop browser with WebAssembly GC, the Origin Private File System (OPFS) and Web Locks:
Chrome or Edge 119+, Firefox 120+, Safari 18.2+.

| Browser | Status |
|---|---|
| Chromium (Linux), via the automated tests | Tested |
| Chrome / Edge on Windows or macOS, Firefox, Safari | Not tested yet |
| Phones and tablets | Not supported: the page says "On a phone, use the Dosis app" |

Browsers that can't run it get a plain page that says so. A private window (or a browser with site storage
turned off) shows "This browser can't save Dosis data" instead of starting without storage.

## Build

```sh
./gradlew -PnoSeed=true :webApp:wasmJsBrowserDistribution   # webApp/build/dist/wasmJs/productionExecutable/
webApp/make-dist.sh                                          # dist/dosis-web-0.5.0.tar.gz + .sha256
```

`make-dist.sh` runs `scripts/check-web-dist.sh`, which fails if the build contains source maps, `local.properties`,
anything named `private` or `seed`, or a static file pointing at another host. A web build never includes a
prescription. Size: about 18 MB on disk, 6 MB gzip, 4.5 MB brotli (Skia and the app are WebAssembly).

Contents: `index.html`, `boot.js` (feature check, then loads `dosis.js`), `dosis.js` + `*.wasm` + chunks,
`composeResources/` (texts), `fonts/` (a Noto Sans subset with ₂ ≥ ▲ ▼ → −; SIL OFL 1.1, see `fonts/OFL.txt`),
`sw.js` (only for system notifications; no caching, no offline mode) and `icon.svg`.

## Self-hosting behind Caddy

Serve the files and your Dosis sync server from **one origin** (same scheme, host and port). The page's Content
Security Policy only allows requests to its own origin, so the sync server must be reachable at `/api/*` and
`/health` of the same address. The server code needs no change: Caddy routes the paths.

```caddyfile
dosis.example.com {
	encode zstd gzip
	header {
		Content-Security-Policy "default-src 'self'; script-src 'self' 'wasm-unsafe-eval'; worker-src 'self'; connect-src 'self'; img-src 'self' data: blob:; style-src 'self' 'unsafe-inline'; object-src 'none'; base-uri 'none'"
		Referrer-Policy no-referrer
		X-Content-Type-Options nosniff
		-Server
	}
	@sync path /api/* /health
	handle @sync {
		reverse_proxy 127.0.0.1:8080
	}
	handle {
		root * /srv/dosis-web
		file_server
	}
}
```

1. Unpack `dosis-web-0.5.0.tar.gz` into `/srv/dosis-web` (check the `.sha256` first).
2. Run the sync server as in [sync-server.md](sync-server.md) (port 8080 on 127.0.0.1, `DOSIS_TRUST_PROXY=true`).
   Without a sync server, drop the `@sync` block: the web app works on its own.
3. Open `https://dosis.example.com`. To sync, go to Settings → Data → Connect… and enter `https://dosis.example.com` and a
   token (use a separate token per browser, like per phone).

Notes:
- HTTPS is required (OPFS, service workers and the app's sync rules need a secure origin); `localhost` works for trials.
- No COOP/COEP headers are needed. Don't add caching rules that keep an old `index.html` for long; if the page is
  older than the data it finds, it asks you to reload.
- `.wasm` must be served as `application/wasm` (Caddy does this).
- Never put the web app on a different origin than the server "to try it": the browser blocks it (CSP), on purpose.

## Your data in the browser

- Everything is stored in this browser's private storage **for this exact address** (scheme + host + port): the
  database (SQLite on OPFS), the settings, the sync state and the safety copies. Another browser, another browser
  profile, or another address (`www.` vs. not) sees nothing.
- It is deleted by: clearing site data or cookies for the site, a private window closing, Safari's 7-day cleanup of
  sites you haven't opened, the browser running low on disk. Dosis asks the browser to keep its storage
  (`navigator.storage.persist()`); Settings → "Will reminders ring?" shows whether the browser agreed.
- The first start shows a card that must be acknowledged, with exactly these risks. After 7 days without an export,
  a reminder to export a backup appears.
- **Export a backup often** (Settings → Data → Export backup), or connect your Dosis server.
- Settings → This browser → **Delete Dosis data from this browser** removes the database, the safety copies, the
  settings, the sync connection and the service worker from this browser only. Your phone and your server keep theirs.
- The sync token is stored in plain text in the browser's storage (like the rest of the data). Anyone who can use
  this browser profile can use it. Delete the browser's data or revoke the token on the server when you stop using it.

## Reminders

- Reminders work **only while Dosis is open in a tab** on this computer. Browsers delay or pause background tabs,
  and nothing rings when the browser is closed or the computer sleeps. The engine re-checks the wall clock at least
  every 30 seconds and whenever the tab becomes visible, so a late reminder still comes as soon as the tab runs.
- A dose missed while the computer was asleep is shown with a catch-up warning ("Check your phone first … Never take
  a dose again to catch up"). With sync on, Dosis first asks the server whether it was already logged elsewhere.
- A due slot shows a card at the top of the page with **Take all** and **Snooze**.
- Sound: browsers block sound until you click in the page; until then Dosis shows "Sound is off until you click
  anywhere in Dosis". Keep the tab open after clicking once.
- System notifications: allow them in Settings ("Allow notifications"). They show the time and how many medicines,
  never the names; clicking one brings the tab forward. There are no buttons in web notifications.
- With sync connected you choose whether this browser rings too ("Reminders on this device"); the phone is the alarm.

## One tab at a time

The database can be open in one tab only. A second tab shows "Dosis is already open in another tab." with
**Use here**, which moves Dosis to that tab (the first tab stops and shows the same message). A tab the browser
freezes or puts in its back/forward cache gives the data up and reloads when you return to it.

## Privacy and security

- The page makes no requests to any other site: no fonts, analytics or CDNs (the font is bundled). The CSP above
  (also in `index.html` as a `<meta>`) enforces it.
- The browser console shows short codes only (never medicine names, doses, notes or tokens).
- There is **no app lock** on the web. Anyone who can use this browser or computer account can see your medicines.
  Don't use Dosis on a shared or public computer.
- **Browser extensions** that can "read and change data on all sites" can read everything Dosis shows (the page
  keeps an accessibility copy of the screen text) and its storage. Use a browser profile without such extensions.
- Whoever hosts the files controls the code. That's why there is no public instance; host it yourself.

## Testing

```sh
./gradlew -PnoSeed=true :webApp:wasmJsBrowserDistribution
scripts/web-e2e/run.sh          # Playwright + Chromium against a local static server (127.0.0.1:18117)
scripts/web-e2e/sync-e2e.sh     # + podman: Dosis server image and Caddy on https://localhost:18143, two browsers
```

The suite fails on any request to another origin and on any console line containing a medicine name (or a token).
It covers: CSP meta, prescription import and reload, second tab and "Use here", a fast-forwarded clock ringing the
in-page alarm and a system notification, Take all, the catch-up copy, Spanish (es-MX) plurals, backup export,
"Delete Dosis data from this browser", the plain page for unsupported browsers and the phone screen. The sync test
connects two browser profiles of one user, checks that data arrives and that Take all in one stops the other ringing.
Node, npm and Playwright's Chromium are needed (`node_modules` and results stay under `build/web-e2e/`).
