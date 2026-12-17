# Dosis on Linux (desktop)

The desktop app is the same Compose UI as the Android app (`:ui`), in a window with a tray icon, packaged as one
AppImage: `Dosis-0.5.0-x86_64.AppImage`. It keeps its own data on this computer and can sync with your own Dosis
server (Settings → Data → Sync), like a second phone.

## How reminders work here (read this first)

Dosis reminds you on this computer only while it's on, awake, and you're logged in. It can't wake a sleeping laptop,
and Do Not Disturb can silence it. **Keep your phone as your main alarm.**

- Dosis must be running: closing the window keeps it in the tray; only **Quit** (tray menu or Settings → This computer)
  stops reminders, and it asks first. Turn on **Start at login** (first-run sheet or Settings → This computer) so it
  starts hidden in the tray after you log in.
- A reminder is a desktop notification with **Open**, **Take all** and **Snooze**, plus Dosis's own alarm tone for up
  to 3 minutes. It repeats every few minutes (Settings → Reminders), up to 4 times, like on the phone.
- **Medicine names are not shown in notifications** unless you turn on Settings → This computer → "Show medicine
  names in notifications". The tray tooltip and menu never show names.
- **Do Not Disturb** (the notification service says "Inhibited"): notifications never show names, Dosis plays no
  sound of its own and never brings its window to the front.
- If the computer was asleep when a dose was due, the reminder says so ("Due at 8:00 while this computer was
  asleep… Check your phone first… Never take a dose again to catch up"). With sync on, Dosis first asks your server
  (up to 20 s) whether the dose was already logged on another device.
- No notification service (or one without buttons): Dosis brings its window to the front instead (never while Do
  Not Disturb is on). Dosis never uses an always-on-top window.
- There's no app lock on this computer: anyone who can use your computer account can see your medicines. Don't use
  Dosis on a shared or public computer.

## Install and run

```sh
chmod +x Dosis-0.5.0-x86_64.AppImage
./Dosis-0.5.0-x86_64.AppImage                # needs FUSE 2 or 3 (most distributions have it)
./Dosis-0.5.0-x86_64.AppImage --appimage-extract-and-run   # without FUSE (unpacks to $TMPDIR, ~140 MB, reused)
```

Options: `--background` (start hidden in the tray; what "Start at login" uses), `--import FILE` (import a
prescription at start), `--test-reminder` (a test reminder 10 s after start). A second launch only brings the
running Dosis to the front. Without a graphical display Dosis prints one line and exits with code 3. Environment:
`DOSIS_SOUND=off` (no sound of its own), `DOSIS_DEBUG=1` (developer rows, http:// LAN servers), `TZ` (wins over
`/etc/localtime`; both are re-read every 30 s, so changing the time zone needs no restart).

## Where it keeps data

| What | Where | Mode |
|---|---|---|
| Database (Room/SQLite, same schema and migrations as Android) | `${XDG_DATA_HOME:-~/.local/share}/dosis/dosis.db` | folder 0700, files 0600 |
| Settings (one DataStore) | `…/dosis/settings.preferences_pb` | 0600 |
| Sync state (server URL, **token in plain text**, cursors) | `…/dosis/sync-state.json` | 0600 |
| Safety copies (before restore / undo / first sync; newest 5 kept) | `…/dosis/safety/` | 0600 |
| Single-instance lock / "show" socket | `…/dosis/dosis.lock`, `$XDG_RUNTIME_DIR/dosis.sock` | 0600 |
| Start at login | `${XDG_CONFIG_HOME:-~/.config}/autostart/dosis.desktop` (`Exec` rewritten on every start) | 0600 |
| JVM crash report (if any) | `${XDG_STATE_HOME:-~/.local/state}/dosis/hs_err_*.log` (no core dumps) | 0700 folder |

To remove everything: Quit, delete those paths and the AppImage. Logs (stderr, which the journal may keep) contain
only short codes and exception class names, never names, doses, notes, URLs or tokens. A home folder copied to
another computer is detected (hash of `/etc/machine-id`): the copy gets a new sync identity and must reconnect.

## Build

```sh
export JAVA_HOME=~/Android/jdk-21
./gradlew -PnoSeed=true :desktopApp:test        # engine, D-Bus (private dbus-daemon), single instance, files, logs
./gradlew -PnoSeed=true :desktopApp:run         # run from source (uses your real XDG folders!)
scripts/build-appimage.sh                        # → dist/Dosis-0.5.0-x86_64.AppImage (+ .sha256)
scripts/build-appimage.sh --smoke-only           # Xvfb + private D-Bus + fake notification service + private HOME
scripts/check-dist.sh                            # no seed / private / *.map / local.properties inside
```

`build-appimage.sh` runs `:desktopApp:createReleaseDistributable` (jlink'd Java 21 runtime; the module list includes
`jdk.security.auth`, without which every D-Bus connection fails in the packaged app only; ProGuard off), lays out the
AppDir (AppRun, one desktop id `dosis`, icon, `dosis.metainfo.xml` validated with `appstreamcli validate --no-net`,
THIRD_PARTY_NOTICES) and packs it with appimagetool 1.9.1 and the type-2 runtime 20251108, both downloaded into
`build/tools/appimage` and checked by sha256. The smoke run needs `Xvfb`, `dbus-daemon`, `python3-gi` and `sqlite3`.
Never run experiments against your real session: use private `XDG_*`/`HOME` and a private bus, as the smoke run does.

## Checking on a real desktop (KDE Plasma / GNOME)

```sh
./Dosis-0.5.0-x86_64.AppImage --test-reminder
```
Expected: tray icon (KDE; GNOME needs the AppIndicator extension, otherwise Dosis keeps its window and says so),
after 10 s a "Test reminder" notification with sound (≤ 3 min, stops when you dismiss it). Set a dose two minutes
ahead in the editor: it rings, "Take all" in the notification logs it. Quit from the tray (it asks). Then remove
`~/.local/share/dosis` and `~/.config/autostart/dosis.desktop` if this was only a test.

Not tested yet: GNOME, real suspend/resume (logind), Wayland-native tray (Dosis uses XWayland), screen readers.
