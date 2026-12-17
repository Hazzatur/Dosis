# Dosis

[![CI](https://github.com/Hazzatur/Dosis/actions/workflows/ci.yml/badge.svg)](https://github.com/Hazzatur/Dosis/actions/workflows/ci.yml)
[![Latest release](https://img.shields.io/github/v/release/Hazzatur/Dosis)](https://github.com/Hazzatur/Dosis/releases/latest)
[![License: GPL-3.0-or-later](https://img.shields.io/badge/license-GPL--3.0--or--later-blue)](LICENSE)

Medication reminders that ring like an alarm, and a record of what you took, for you and the people you care for.
Free and open source, no ads, no tracking, no account. Android is the main app; there is also a Linux app, a web
preview and an optional sync server you run yourself.

> Dosis helps you remember. It does not give medical advice. Follow your doctor's and pharmacist's instructions.

| Today | Alarm | People | Widget |
|---|---|---|---|
| <img src="docs/screenshots/today.png" width="200" alt="Today screen: doses due now for Alex and Fer, each with their label, and filter chips for everyone or one person"> | <img src="docs/screenshots/alarm.png" width="200" alt="Full-screen alarm over the lock screen: who the dose is for, the medicine and amount, with Take, Snooze and Silence"> | <img src="docs/screenshots/people.png" width="200" alt="People settings: two people with their short labels and colors"> | <img src="docs/screenshots/widget.png" width="200" alt="Home-screen widget showing the next doses and how many medicines are due"> |

| Week | Month | Editor | OLED theme |
|---|---|---|---|
| <img src="docs/screenshots/week.png" width="200" alt="Week view: medicines by day, with symbols for taken, not logged and upcoming"> | <img src="docs/screenshots/month.png" width="200" alt="Month view: doses logged out of the total for each day"> | <img src="docs/screenshots/editor.png" width="200" alt="Medicine editor: when changes start, how long the course lasts, and a preview of the next doses"> | <img src="docs/screenshots/today-oled.png" width="200" alt="Today screen in the pure-black OLED theme"> |

<sub>Screenshots use made-up demo data.</sub>

## Download

- **Android 8.0+**: [latest release](https://github.com/Hazzatur/Dosis/releases/latest) → `dosis-0.8.0-foss.apk`.
  Allow installing apps from your browser or file manager when Android asks. Then run the setup wizard and the
  10-second test with the phone locked.
- **Linux**: `Dosis-0.8.0-x86_64.AppImage` from the same page ([desktop guide](docs/desktop.md)).
- **Web**: self-hosted only; there is no public Dosis website ([web guide](docs/web.md)).
- **Sync server** (optional): [docs/sync-server.md](docs/sync-server.md).
- **F-Droid**: planned (the store text is ready in [`fastlane/`](fastlane/metadata/android)). **Google Play**: not
  published.

**Check the download.** `sha256sum -c SHA256SUMS`. The APK's signing certificate (SHA-256) is
`c235e9dda8c219a5d6276dddb456f003ee739c981cbf89330ffd2632bbcfb1a2`: check it with
`apksigner verify --print-certs`, or on the phone with AppVerifier
(`C2:35:E9:DD:A8:C2:19:A5:D6:27:6D:DD:B4:56:F0:03:EE:73:9C:98:1C:BF:89:33:0F:FD:26:32:BB:CF:B1:A2`).

Updating keeps your data. **Switching from another build of Dosis** (for example a debug or self-built one): export a
backup, install this release, run the setup wizard and the test alarm, restore the backup, then uninstall the old app
before your next dose. While both are installed, both ring.

## Platforms

| Platform | How it reminds you | Status | Tested on |
|---|---|---|---|
| **Android** 8.0+ | Alarm-style ringing on the alarm volume with a full-screen page over the lock screen | main app | Android 15 and 17 emulators |
| **Linux** (AppImage) | Tray app: desktop notification with Take all / Snooze and a sound, while the computer is on and you're logged in | works while you're logged in | KDE Plasma 6.8 on Wayland (Arch) |
| **Web** (self-hosted) | Only while Dosis is open in a browser tab | preview | Chromium |

**Your phone stays your alarm.** A computer can't ring while it sleeps, and a browser tab can be paused or closed.
**Not tested yet:** GNOME (needs the AppIndicator extension for a tray icon), Ubuntu/Fedora, Firefox, Safari, most
phone brands, a real suspend and resume, screen readers.

## Highlights

- **Reminders that ring**: one exact alarm that rings like a clock alarm, with a full-screen page over the lock screen,
  repeating until you confirm.
- **Safe by design**: a late dose stays tied to its prescribed time, you're warned before a dose too close to the next
  one, and nothing is ever auto-marked as missed.
- **People**: your family's medicines in one app, a short label on every dose, one reminder per person, and each
  device chooses whose reminders it rings for.
- **Calendar, vitals and a doctor report** (PDF, text or CSV, English or Spanish).
- **Your data stays with you**: local by default, backups you control, optional sync with your own server.
- **Setup wizard and reliability check** for everything that can stop a reminder (including Xiaomi/HyperOS settings).

<details>
<summary>All features</summary>

- **Reminders that ring.** One exact alarm, re-armed after a reboot, an update, a time-zone change or a clock correction. In alarm style (the default) the app rings like a clock alarm: it plays the sound itself on the **alarm volume** (not the notification or call volume), vibrates, and shows a **full-screen alarm page** over the lock screen with **Take all**, **Snooze**, **Silence** and **Open**. It also posts one notification per time slot ("10:00 PM · 5 medicines") and repeats every 10 minutes (configurable) until you confirm, up to a limit.
- **Safe by design.** A late dose stays tied to its prescribed time. Once the next dose of the same medicine is due, the app won't offer the older one as "take now"; you can only record it ("took it at…", "not taken", "not sure"). It warns you before taking a dose close to the next one, never auto-marks anything as "missed", and has no streaks or gamification.
- **Today** screen: back-fill card, due-now slots, today's timeline, isolation and follow-up countdowns, and questions for your doctor.
- **Calendar**: Day timeline, Week (medicines × days), Month (per-day logged/total) and Year (heatmap). Status is shown with symbols as well as color.
- **Vitals**: temperature in °C or °F (stored exactly as entered), blood pressure, pulse and SpO₂, plus a fever chart.
- **Themes**: System, White, Dark and OLED (pure black), with a choice of 13 highlight colors or wallpaper colors (Android 12+). Status colors stay fixed so a red accent never hides "late".
- **Medicines**: add or edit medicines (every few hours, set times, or as needed), with a preview before saving. Editing keeps past history; stop, resume, or start a new course.
- **As needed (PRN)**: log a dose in one tap, with a warning if it is too soon or over the daily limit, and a list of everything taken in the last 24 h.
- **Dose history that stays right**: each logged dose keeps the amount and unit you took, so changing a dose later doesn't rewrite the past.
- **Care plan**: appointments, questions for your doctor (with a large-text view, and quick-add from Today) and instructions such as isolation dates.
- **Share with your doctor**: a report for a chosen period (doses taken and not logged per medicine, as-needed doses, vitals, optionally your notes) as a PDF, plain text or CSV, in English or Spanish.
- **Reminders that fail safe**: if a reminder can't be built or its sound can't start, a plain notification rings instead, and the next reminder is always armed. Old notifications for doses replaced by the next one are cleared.
- **Sounds**: alarm-style or notification-style, any system sound or your own audio file (Android 10+), and vibration on or off.
- **Setup wizard**: on first launch, one step per thing that can stop a reminder from ringing. It covers notifications, alarm or notification style, exact alarms, battery saving, the full-screen alarm and the alarm volume (with a slider). On Xiaomi/Redmi/POCO it adds Autostart and the lock-screen / background pop-up permissions. Each step opens the right system screen, and a test can ring now or in 10 seconds so you can lock the phone first. You can run it again from Settings.
- **Reliability check**: Settings → "Will reminders ring?" shows the same checks with a fix for each, plus phone-specific tips.
- **Data**: local-only by default (nothing leaves the device, and it is excluded from cloud backup). Prescriptions can be imported as JSON ([format](docs/prescription-format.md)), a full backup can be exported and restored (restore merges and never deletes; "Replace all data" is a separate, twice-confirmed choice that lists the medicines whose reminders would stop, and can be undone), and dose history and vitals export as CSV that opens in Excel with accents intact.
- **Safety copies**: Dosis keeps a private copy of your data before every restore and before the first sync, with **Undo last restore**. Optionally it saves a daily backup to a folder you choose (keeping the last 7).
- **People**: keep your family's medicines in one app. Each person has a short label shown on every dose, notification and the widget; filters show everyone, one person or one group (such as vitamins) without ever silencing a reminder. Doses due at the same minute get one notification and one Take all per person, each device chooses whose reminders it rings for, and vitals and doctor reports are per person.
- **App lock** (off by default): asks for your fingerprint, face or screen lock when you open Dosis and after a minute away. Alarms and their buttons keep working while it is locked, and over the lock screen the alarm can show only how many medicines are due.
- **Home-screen widget**: your next doses at a glance; tap it to open Dosis. An optional Take button (off by default) logs the doses due now when nothing needs checking. It shows only how many medicines unless you turn names on, and never names or Take while the app lock is on.
- **Sync with your own server** (experimental, off by default): share medicines and logged doses between phones through a small self-hosted Ktor + SQLite server ([setup](docs/sync-server.md)). Connect by scanning the QR code the server prints (`gen-token --qr`; Android camera, only while scanning) or by pasting a connect code (`https://server#token`). Each phone chooses whether it rings or only keeps track, and when one phone logs a ringing dose the others stop ringing. Sync never turns a taken dose back into a pending one. A copied or restored phone turns sync off until you reconnect it. A connected device can show its own connect code (QR and text, after your screen lock) to set up another of your devices. You can disconnect, or delete your data from the server, at any time.
- **Open source**: Settings → About → Open-source licenses lists Dosis's license and every library's.
- **Languages**: English and Spanish, with proper plurals and dose units ("2 tablets", "2 tabletas").

- **Watches**: Dosis has no watch app yet. On Wear OS, phone notifications usually appear on the watch too, with Take all and Snooze. In the default Alarm style the phone rings by itself and posts the reminder notification silently, so a watch usually shows it without vibrating; in Notification style the watch alerts like the phone (neither tested on a real watch). Don't rely on a watch alone. A paired watch may show medicine names even when your lock screen hides them. Watches connected through Gadgetbridge may also show reminders, depending on its settings (not tested).

</details>

Ideas, no dates: optional Firebase + Google sign-in (Play flavor only), connect codes made by the server for each
device, iOS, and a Wear OS app. See [docs/PLAN.md](docs/PLAN.md).

## Privacy in short

- Your data stays on your device unless you set up sync with a server you (or someone you trust) run.
- No ads, no analytics, no account, and no Dosis-run servers.
- Details: [PRIVACY.md](PRIVACY.md). Security reports: [SECURITY.md](SECURITY.md).

## Help and feedback

Questions and bugs: [wiki](https://github.com/Hazzatur/Dosis/wiki) and [issues](https://github.com/Hazzatur/Dosis/issues).
Never post real medicine names, doses, notes, people's names or your server address or token; use made-up data.
Security problems: [SECURITY.md](SECURITY.md). Dosis is maintained in spare time, so replies can take a while. Puedes
escribir en español.

See [CHANGELOG.md](CHANGELOG.md) for what changed.

## Build

Requirements: the Android SDK (API 37), and **JDK 21** with `jlink` (the JetBrains Runtime bundled with IntelliJ has no `jlink` and fails).

```bash
export JAVA_HOME=/path/to/jdk-21
./gradlew :shared:jvmTest                # fast core tests, no emulator needed
./gradlew :androidApp:assembleFossDebug  # APK in androidApp/build/outputs/apk/foss/debug/
./gradlew -PserverOnly=true :server:installDist   # sync server, no Android SDK needed
```

Full check, the same as CI (`.github/workflows/ci.yml`):

```bash
./gradlew :shared:jvmTest :server:test :androidApp:testFossDebugUnitTest \
  :androidApp:assembleFossDebug :androidApp:assembleGmsDebug :androidApp:assembleFossRelease :androidApp:assembleGmsRelease
scripts/check-apk.sh   # release APKs: no personal seed; foss: no Google/Firebase code
```

`-PnoSeed=true` leaves the optional private prescription seed out of debug builds too (use it for screenshots and
anything you share). Release builds never include it.

### Release builds and signing

`./gradlew :androidApp:assembleFossRelease` gives an **unsigned** APK unless a key is configured. To sign, put a
git-ignored `keystore.properties` at the repository root (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`) or
set `DOSIS_KEYSTORE_FILE`, `DOSIS_KEYSTORE_PASSWORD`, `DOSIS_KEY_ALIAS` and `DOSIS_KEY_PASSWORD`. Keep the keystore
outside the repository. Versions follow SemVer, with `versionCode = major*10000 + minor*100 + patch` (0.8.0 → 800).
The full checklist, the F-Droid recipe, reproducible-build notes and the Google Play declarations are in
[docs/release.md](docs/release.md).

### Flavors
| flavor | for | exact alarms | Google code |
|---|---|---|---|
| `foss` | F-Droid / sideload | `USE_EXACT_ALARM` (granted automatically) | none |
| `gms` | Google Play | `SCHEDULE_EXACT_ALARM` (the user grants it) | Firebase sync later |

### Project layout
```
shared/      Kotlin Multiplatform core (android, jvm, wasm): schedule expander, Room DB, repository, import/backup, sync
ui/          shared Compose Multiplatform screens (Android, Linux, web)
desktopApp/  Linux app (tray, D-Bus notifications, AppImage packaging)
webApp/      web app (Kotlin/Wasm, data in the browser's private storage)
server/      optional self-hosted sync server (Ktor, SQLite; container image, Quadlet/Compose/Caddy examples)
androidApp/  Android app: reminders (AlarmManager, notifications, receivers), widget, Android-only settings
docs/        plan, file formats, sync server guide, release guide
fastlane/    store text and screenshots (F-Droid / Google Play)
scripts/     release and CI helpers (check-apk.sh, build-appimage.sh, server-smoke.sh, web e2e tests)
samples/     example prescription (synthetic)
private/     (git-ignored) your own prescription seed: private/assets/seed/prescription.json
```

## License
GPL-3.0-or-later. See [LICENSE](LICENSE).
