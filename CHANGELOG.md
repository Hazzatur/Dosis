# Changelog

All notable changes to Dosis. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and versions
follow [Semantic Versioning](https://semver.org/) (0.x: anything may still change).
Android `versionCode` = major × 10000 + minor × 100 + patch (0.6.0 → 600). The F-Droid/Play "What's new" text is a short
excerpt in `fastlane/metadata/android/<locale>/changelogs/<versionCode>.txt`.

## [Unreleased]

### Fixed
- Desktop: quitting stops background work before closing the database, so a save still in progress can't crash the
  app on the way out.
- `scripts/check-apk.sh` accepts relative APK paths from any directory.
- `docs/release.md`: a fresh clone needs `ANDROID_HOME` set.

## [0.8.0] - 2026-12-17 (versionCode 800)

**First public release.** Earlier versions were built and tested privately and never published; their notes are kept
below as history. Sync is still experimental.

### Added
- Open-source licenses in Settings → About: Dosis's license and every library's license, readable offline.
- **Show connect code** (Settings → Data, when connected): this device's code as a QR and as text, to connect another
  device. It asks first, asks for the screen lock whenever the phone has one, blocks screenshots on Android, never
  copies to the clipboard and closes after 2 minutes. The new device shares this device's token.

### Changed
- Connecting a device that already has medicines now lets you set that person's short label too (the first word of the
  name is suggested, as in People).
- "Added on another device" now appears only for people added after this device first knew the household.
- Server 0.8.0: no storage or protocol change; Dosis 0.6 and 0.7 apps keep working with it.

### Fixed
- The widget's "Logged at" line and Take button now expire on time even when the app is closed (newer Android versions
  delayed them).
- After updating from 0.6 or 0.7, no "added on another device" notice for people you already had.
- Widget: when doses for several people are due, each person's line shows their own time, not the earliest one.

### Docs
- Watches: why a Wear OS watch may show a reminder without vibrating in Alarm style.

## [0.7.0] (versionCode 700, not published)

**Update order:** if you use sync, update your own phone and the server (0.7.0) first, then every other device, and
only then add a second person. Name yourself when Dosis asks: until then you show as "Person 1".

### Added
- **People.** Keep several people's medicines in one app: yours, your partner's, your children's. Settings → People
  adds, renames and removes people. Each person has a short label (a name or an initial) that is shown on every dose:
  Today, the alarm page, notifications, the lock screen and the widget, even when medicine names are hidden.
- **Groups and filters.** Medicines can have an optional group inside a person (for example "Vitamins"). Today, Meds and
  the calendar can show everyone, one person or one group. A filter only changes what you see: reminders always ring.
  Opening Dosis from a reminder or the widget shows everyone again, and Today tells you when the filter hides a dose
  that is due.
- **One reminder per person.** When two people have medicines at the same minute, each gets their own notification and
  their own section on the alarm page, each with its own Take all, so one tap never logs another person's dose.
- **Choose who rings on each device** (Settings → Data, when sync is on and there are 2+ people). A person added on
  another device rings here until you turn them off on this device, and Today tells you when someone new was added.
- **Move a medicine to another person** from the medicine editor; its history moves with it.
- Importing a prescription asks whose it is when there are 2+ people. Vitals, the doctor report and the CSV exports are
  per person: a report never mixes people.
- Backups now include people (backup format 2). Restoring an older backup asks which person it belongs to.

### Changed
- Adding a second person, or connecting sync, first asks for a real name for the person whose medicines are already
  in the app.
- With sync, adding a person needs server 0.7.0 or newer; an older server is refused with a message instead of
  losing data. Server 0.7.0 still works with Dosis 0.6 devices (they ignore people).
- Connecting a device that already has its own medicines checks the server first, so the same prescription is not
  added twice under different people.
- "Questions for your doctor or pharmacist" is now "Questions for the doctor or pharmacist", since it can be anyone's.
- The computer app and the web app show the same per-person notifications and alarm cards as the phone.

### Fixed
- Linux AppImage: the app could crash right at start on some systems (a bug in the Java launcher when reading its long
  settings). The launcher settings are now short, so it starts reliably.
- A reminder that was showing when a sync changed whose medicine it is (for example the first sync after updating to
  0.7) now moves to the new person's notification instead of disappearing while the alarm still rings.

## [0.6.0] (versionCode 600, not published)

### Added
- Optional Take button on the widget (off by default: Settings → Widget). On the larger widget size it logs the medicines
  due now with one tap, only when one group is due and nothing needs checking (a dose not logged, or the next dose
  close); otherwise it says to open Dosis. It re-checks the data at the moment you tap, so a widget that is out of date
  never logs the wrong dose, and the other phones stop ringing right away. Hidden while the app lock is on. There is no
  Undo on the widget: undo in Today.
- Scan a QR code to connect sync (Android): the server prints it with `dosis-server gen-token --qr https://your.server`.
  Scanning only fills in the address and token; you still check and tap Next. The camera is used only while the
  scanner is open, and screenshots are blocked while it is.
- The connect step now always says that everything in Dosis will be copied to that server, so a code from someone else
  can't quietly send your data away.

### Changed
- Spanish and English wording pass: consistent terms ("medicina", "respaldo", "copia de protección", "si es necesario"),
  clearer as-needed limits, "En la mañana / Al mediodía / En la noche" time chips (the old "Mañana 8:00" read as
  "tomorrow"), "Todas tomadas / Algunas tomadas" in the calendar legend, and "Repetir si no se registra".
- Server docs: every `gen-token` example uses `--log-driver=none`, because container output is kept in the system
  journal otherwise.

### Fixed
- Care-plan error messages are now announced by screen readers, like the medicine editor's.

## [0.5.0] (versionCode 500, not published)

### Added
- **Linux app (AppImage).** The same screens as on Android, plus a tray icon. It reminds you with a desktop
  notification (Take all / Snooze) and a sound for up to 3 minutes, while the computer is on and you're logged in. It
  catches up after a sleeping laptop wakes, checks your server first so it doesn't nag about a dose you already took on
  the phone, can start at login, and shows no medicine names in notifications unless you turn that on. One instance at
  a time; data in `~/.local/share/dosis` (0700/0600). See docs/desktop.md.
- **Web app (preview, self-hosted).** The same screens in a browser tab. Works on its own (data stays in that browser)
  or with your Dosis server, ideally served from the same address behind Caddy. Reminds you only while the tab is
  open and says so. One tab at a time, "Delete Dosis data from this browser", a backup nudge, no third-party requests.
  See docs/web.md.
- On computers: a "last synced" line, a warning when the computer's clock is off from the server's (it would skew
  as-needed limits), and a time-zone check before saving a medicine when the computer reports UTC or a different zone.

### Changed
- The app's screens (Today, Calendar, Meds and the care plan, Vitals, the doctor report, Settings and sync setup) now
  live in a shared Compose Multiplatform module, so the coming Linux and web versions use the same screens. On Android
  they look and work as before. Reminders, the alarm page, notifications, the widget, the app lock and the setup wizard
  are unchanged Android code.
- Built with Compose 1.13 and Material 3 1.5 (compileSdk 37.1).
- Sync and backup texts say "this device" instead of "this phone", because the same screens now run on computers.
- The doctor report's words now come from a built-in table, so a report in English or Spanish no longer depends on
  the phone's language settings. The text is identical to v0.4.

### Fixed
- Android lint now also checks the shared screens; 434 unused texts were removed.

## [0.4.0] (versionCode 400, not published)

### Added
- Replace all data from a backup (Settings, restore preview, next to Merge). It asks twice and names the
  medicines whose reminders would stop. It is not available while sync is connected or a reminder is ringing.
  A safety copy is saved first, and "Undo last restore" brings everything back.
- Sync setup: "Paste connect code" button. Next checks the server itself, so the separate Test button is gone. A
  certificate the phone doesn't trust now says so, instead of "can't reach the server". Addresses in 100.64.0.0/10
  (Tailscale, carrier NAT) count as private.

### Changed
- Dose units are pluralized and translated: "2 tablets", "2 tabletas"; units you typed yourself stay as typed. The
  doctor report uses the report's language for units.
- Plural forms for every count in English and Spanish, checked by a test. The report shows counts as "label: n".
- Spanish wording: "Es hora" instead of "Toca ahora", "Sin certeza" in the report, "copias de protección" for safety
  copies. The "too close to the next dose" message now suggests checking the leaflet or asking a pharmacist first.
- Android lint runs in CI and fails the build on errors.

### Fixed
- If one reminder notification can't be built, a plain "time for your medicine" notification is posted instead, and
  the next reminder is always armed. On Android 17, if the alarm sound can't get audio focus or no sound can start,
  the notification also rings with its channel sound.
- Notifications for doses already superseded by the next dose of the same medicine are removed, so they no longer
  pile up in the shade.
- The test alarm follows the same rules as real reminders, so it never sounds more reliable than they would.
- With sync on two phones, the phone that didn't take the doses kept ringing: it now stops within seconds when the
  other phone logs them.
- The calendar's first day of the week now follows a language change without restarting the app.

## [0.3.0] (versionCode 300, not published)

### Added
- Setup wizard on first launch (and again from Settings): one step per thing that can stop a reminder from ringing
  (notifications, alarm or notification style, exact alarms, battery saving, full-screen alarm, alarm volume, and the
  extra Xiaomi/Redmi/POCO permissions), each opening the right system screen, plus a test that rings now or in 10 s.
- Dose amount and unit are saved with each logged dose, so history stays right after a dose change (database
  migration 1 → 2). CSV export gains `amount` and `unit` columns and opens in Excel with accents intact.
- Doctor report: a summary of a chosen period (doses taken and not logged per medicine, as-needed doses, vitals,
  optionally notes) as a PDF, plain text or CSV, in English or Spanish, shared only when you tap Share.
- Safety copies: Dosis keeps a private copy of your data before every restore and before the first sync, with
  "Undo last restore". Optional daily backup to a folder you choose (keeps the last 7).
- Sync with your own Dosis server (experimental, off by default): connect with a server address and token, choose
  whether this phone rings or only keeps track, sync on open and after changes, disconnect or delete server data.
  A copied or restored phone gets a new device id and turns sync off until you reconnect.
- App lock (off by default): asks for your fingerprint, face or screen lock when you open Dosis and after 1 minute
  away. Alarms and notification buttons keep working while locked; over the lock screen the alarm can show only how
  many medicines are due.
- Read-only home-screen widget with your next doses. It shows only how many unless you turn on names (and never
  names while the app lock is on). Tapping it opens Dosis; it cannot log a dose.
- Server: container image runs as a non-root user with a health check; Podman Quadlet, Compose and Caddy examples;
  `scripts/server-smoke.sh`.
- Release engineering: optional release signing from `keystore.properties` or environment variables, F-Droid/Play
  metadata (English and Spanish), GitHub Actions CI, `scripts/check-apk.sh`, privacy and security policies,
  [release checklist](docs/release.md).

### Changed
- Alarm style now rings from the app itself: a foreground service plays the sound on the alarm volume, vibrates and
  opens a full-screen alarm page over the lock screen (Take all, Snooze, Silence, Open). Phones that ignore the
  notification channel's sound (Xiaomi/HyperOS) no longer deliver the alarm as a silent notification.
- Release APKs no longer include the APK dependency-info block or VCS info, so they can be reproduced by F-Droid.

### Fixed
- Release builds no longer bundle personal files: the optional private prescription seed is included only in debug
  builds (and not even there with `-PnoSeed=true`). CI checks every release APK for it.
- If the phone's clock ran ahead (wrong time at boot or a manual change) and was then corrected, doses in between
  could stay silent. Reminders for doses that are not due yet are now re-armed every time the alarm is set.


## [0.2.0] - 2026-12-12 (versionCode 2, not published)

### Added
- Vitals: temperature in °C or °F (stored exactly as entered), blood pressure, pulse and SpO₂, with a fever chart.
- Medication editor: every few hours, set times or as needed, with a preview before saving; edit, stop, resume,
  delete or start a new course while keeping past history.
- As-needed (PRN) logging with minimum-interval and maximum-per-day warnings and a last-24-hours list.
- Care plan: appointments, questions for the doctor (with a large-text view) and instructions such as isolation dates.
- Backup export and restore (restore merges and never deletes), CSV export of doses and vitals, custom alarm sound file.
- Optional self-hosted sync server (`server/`, Ktor + SQLite, token auth) and the shared sync engine. The Android app
  does not sync yet.

## [0.1.0] (versionCode 1, not published)

### Added
- Kotlin Multiplatform core: schedule expander, Room 3 database, repository, prescription import (JSON) and dose logic.
- Today screen with due-now slots, back-fill card and timeline; one notification per time slot with Take all and
  Snooze; re-alerts; one exact alarm re-armed after reboot, update and time-zone change.
- Themes (System, White, Dark, OLED black) with accent and wallpaper colors; Settings; sound picker; reliability check.
- Calendar: Day, Week, Month and Year views.
- English and Spanish.

[Unreleased]: https://github.com/Hazzatur/Dosis/compare/v0.8.0...HEAD
[0.8.0]: https://github.com/Hazzatur/Dosis/releases/tag/v0.8.0
