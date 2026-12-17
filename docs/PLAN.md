# Dosis — plan

Open-source (GPL-3.0), ad-free medication tracker. Kotlin Multiplatform core, Jetpack Compose Android app now; iOS/desktop later.

How this plan was made: one architect agent drafted it. Three advisors covered Android reminder reliability, product and clinical safety, and data/sync/stack. Two red-team agents then reviewed the merged draft on the assumption that it was wrong. Their main corrections are listed at the end.

## Principles
1. **Reminders that ring come first.** Calendar views and themes come after.
2. **Never encourage a double dose.** A dose stays tied to its prescribed time. Once the next dose of the same medicine is due, an older unlogged dose can only be back-filled ("took it at…", "not taken", "not sure"). Nothing is auto-marked "missed". There are no streaks or gamification.
3. **Local-first.** The local database is the source of truth. Sync is optional, and it can never turn a taken dose back into planned.
4. **No personal health data in the repo.** Real prescriptions live in `private/`, which git ignores. Tests use synthetic data.

## Stack (verified building on 2026-12-12)
- AGP 9.5.0, Kotlin 2.4.21, Gradle 9.8.2. Build with `JAVA_HOME=~/Android/jdk-21`; JBR 25 has no `jlink`.
- `:shared` is KMP with `android` (via `com.android.kotlin.multiplatform.library`) and `jvm` (fast tests, future desktop) targets.
  - Room **3.0.3** (`androidx.room3`) + KSP 2.3.15, sqlite-bundled 2.7.1.
  - kotlinx-datetime 0.8.0 + `kotlin.time.Instant`, kotlinx-serialization.
- `:androidApp`: Compose BOM 2026.09, Material 3, materialkolor (accent → scheme), DataStore, WorkManager.
  - Flavors `foss` (F-Droid, no Google code, `USE_EXACT_ALARM`) and `gms` (Play, `SCHEDULE_EXACT_ALARM`, Firebase later).
- DI is hand-wired: an `AppGraph` in the Application class.

## Data model (`shared/.../db`)
- Tables: `prescription`, `medication` (holds a JSON `ScheduleSpec`), `dose`, `vital`, `instruction` (isolation, diet, doctor questions), `appointment`.
- `ScheduleSpec` has three parts:
  - rule: `Interval(anchor, everyMinutes)`, `TimesOfDay(startDate, times)` or `AsNeeded(minInterval, maxPerDay)`;
  - end: `DoseCount`, `Days`, `Until` or `Never`;
  - `zoneId`.
- "Every 8 h for 5 days" counts as 15 doses.
- Doses are stored as rows.
  - Each row's id is `medId@plannedEpochSeconds`, unique on (medicationId, plannedAt).
  - Generating doses is idempotent. Rows are inserted with "ignore on conflict", and soft-deleted rows are revived.
  - Editing a schedule soft-deletes only future PLANNED doses. History is never rewritten.
- Dose status: PLANNED, TAKEN, SKIPPED or UNKNOWN.
  - Display states are derived: UPCOMING, DUE, OVERDUE, NOT_LOGGED.
- Reminder state lives on each row: `nextAlertAt` and `alertCount` (device-local, never synced).
- Every row has sync columns: `updatedAt`, `updatedBy`, `deleted` (tombstone) and `dirty`.
- Vitals:
  - Temperature is stored canonically in °C, along with the value and unit the user typed (no rounding drift).
  - BP is systolic, diastolic and pulse; SpO2 and weight are also recorded.
  - An "after a fever reducer" flag marks readings taken after an antipyretic.

## Reminders (`androidApp/.../reminders`)
- **One alarm** is set at `min(nextAlertAt)`.
  - `AlarmManager.setAlarmClock` by default (never deferred by Doze, which matters for the 06:00 dose). Optional `setExactAndAllowWhileIdle`.
  - Falls back to an inexact alarm plus a warning banner if exact alarms aren't allowed.
- `reconcile()` is idempotent and runs under a process-wide mutex. It is called:
  - after every write
  - on app start and when the alarm fires
  - on `BOOT_COMPLETED`, `MY_PACKAGE_REPLACED`, `TIME_SET`, `TIMEZONE_CHANGED` and exact-alarm permission changes
  - from a periodic WorkManager watchdog
- The app is not direct-boot aware: alarms are re-armed after first unlock.
- **When the alarm fires,** all doses with `nextAlertAt ≤ now + 30 s` are collected and grouped by planned slot.
  - Each slot gets **one notification**, listing each medicine with its amount and instruction.
  - Actions: **Take all**, **Snooze 10 min**, or tap to open the checklist.
  - Re-alerts come every 10 min, up to 4 alerts. After that the dose stays "not logged" quietly.
  - Superseded doses stop ringing.
  - Importing a prescription with past doses never floods notifications.
- **Sounds:** notification channels can't change their sound after creation, so the channel ID carries a revision (`doses_r{n}`). Picking a sound creates a new channel and deletes the old one.
  - The choice is "notification" vs "alarm-style" (alarm stream). Custom files are copied into MediaStore Notifications (API 29+).
- **Alarm style rings from the app, not the channel** (added after a field report on a Xiaomi POCO: the "alarm" reminder arrived as a silent notification because MIUI/HyperOS ignores the channel's audio attributes). `AlarmService` is a short-lived foreground service (`mediaPlayback`) that plays the sound with `USAGE_ALARM` (alarm volume), vibrates, and posts a full-screen-intent notification that opens `AlarmActivity` over the lock screen. While it rings, the slot notifications are posted silently; if the service cannot start, they keep their channel sound. Ringing stops on Take all / Snooze / Silence / Open, when the slot is handled anywhere else, or after 3 minutes; re-alerts ring again.
- **Reliability screen:** status of notification permission, exact alarms, battery optimization, full-screen intent and alarm volume, plus a dontkillmyapp.com link.
- **Setup wizard** (first launch, and again from Settings): one page per check, each with a button that opens the matching system screen, then a test that rings now or in 10 s. The 10-second test uses an alarm-clock alarm, so it also works with the phone locked. On Xiaomi the wizard adds Autostart and "Show on Lock screen" / background pop-ups. These are read from MIUI app-ops (10008, 10020, 10021) where possible; otherwise the user ticks them off. The checks live in `PhoneChecks`, shared by the wizard and the Settings card. Existing installs see the wizard once after updating, because `onboarded` was never set before.

## UI
Bottom navigation: **Today · Calendar · Meds · Vitals · Settings**.
- **Today:**
  - Countdown chips: isolation "day N of 7" and follow-up date.
  - Back-fill card for unlogged past doses.
  - Slot cards with per-medicine Take/Skip, Take all and Undo.
  - Warning when taking a late dose too close to the next one.
  - Doctor-questions card and quick vitals entry.
- **Calendar:**
  - Day: a timeline of doses and vitals.
  - Week: a medicines × days grid with status symbols.
  - Month: a calendar with a per-day logged/planned ratio, using symbols as well as color.
  - Year: a 12-month heatmap plus course bars.
  - Status colors are fixed and do not depend on the accent color.
- **Meds:** a list with course progress. The editor covers name, strength, form, amount and unit, instructions, schedule rule and end. It offers stop course, delete, and a preview of generated doses.
- **Vitals:** temperature in °C/°F (chart with a 38 °C line), blood pressure and pulse, SpO2, weight. Both comma and dot decimal separators are accepted.
- **Settings:**
  - Theme: System, Light (white), Dark, OLED (pure black with outlines).
  - Accent swatches with a contrast check; dynamic color (Android 12+).
  - Temperature unit; reminder style and sound; re-alert interval.
  - Import prescription (JSON); export a backup (JSON) and history (CSV).
  - Sync: local-only by default; optional self-hosted server (v0.3). Firebase later.
  - Privacy: app lock, what the alarm shows over the lock screen, widget names.
  - About/licenses.
- Languages: Spanish (Mexico) and English from day one. Times follow the system 12 h/24 h setting.

## Sync (later milestones)
- `SyncBackend` interface: `push(changes)` / `pull(cursor)`. The cursor is assigned by the server.
- Merge rule:
  - Last-write-wins on `(updatedAt, updatedBy)`, with TAKEN, SKIPPED and UNKNOWN always beating PLANNED.
  - PLANNED rows are regenerated on each device, not trusted from the server.
  - Clock skew is guarded by a hybrid logical clock.
- **Self-hosted:**
  - `:server` is a Ktor 3.6 + SQLite service with a generic records table and bearer tokens.
  - `POST /api/v1/sync {deviceId, since, changes[]} → {cursor, changes[], hasMore}`.
- **Firebase** (gms flavor only):
  - Firestore `users/{uid}/{collection}/{id}`, signed in with Credential Manager + Google ID → Firebase Auth.
  - Options come from `local.properties`, so it builds without `google-services.json`.
  - Shows a "not end-to-end encrypted" notice and a delete-my-data option.

## Milestones
| # | Scope | Status |
|---|---|---|
| M0 | Build scaffold, KMP + Room 3 probe | done |
| M1 | Core: schedule expander, DB, repository, import, dose logic + tests | done |
| M2 | **First usable slice:** Today screen, back-fill, notifications, alarm chain, boot receiver, prescription import | done |
| M3 | Theming (Light/Dark/OLED, accent, dynamic), Settings, sound picker, reliability screen, es/en | done |
| M4 | Calendar Day/Week/Month/Year | done |
| M5 | Vitals (°C/°F, BP) + charts; medication editor (edit/stop/resume/delete, new course); care plan (appointments, questions, instructions); as-needed (PRN) logging with min-interval / max-per-day guard | done (v0.2) |
| M6 | Backup export + restore (merge, never deletes), CSV export, custom sound file; safety copies, undo restore, folder backup; doctor report; release signing, F-Droid/Play metadata, CI | done (v0.3) |
| M7 | Self-hosted sync server (`server/`, [docs](sync-server.md)), shared sync engine, Android sync client (experimental, off by default) | done (v0.3) |
| M8 | Firebase + Google sign-in (gms) | needs a Firebase project |
| M9 | Read-only widget ✅, app lock ✅ (v0.3); Compose Multiplatform UI → desktop/iOS; Wear OS | partial |
| M10 | Hardening for Android 17, plurals and units, lint in CI, replace-restore, sync connect UX | done (v0.4) |
| M11 | Shared Compose Multiplatform UI; Linux desktop (AppImage); web app (preview) | done (v0.5) |
| M12 | Widget Take button, QR pairing (server prints, phone scans), es-MX/en wording pass, cleanups | done (v0.6) |
| M13 | People: several people's medicines in one app, groups and filters, per-person reminders, per-device ringing, per-person vitals and reports; server 0.7.0 | in progress (v0.7) |

## v0.3 plan
An architect and three advisors (sync/security, product/clinical, release/store policy) drafted this round, and two red teams reviewed it assuming it was wrong.

- Nothing in v0.3 may weaken ringing, because people rely on it every day.
- Nothing in v0.3 may weaken ringing, because the app is in use by a patient mid-course.
- Risky features ship off by default. Any error in a reminder path means "ring".
- Hooks called from dose or reminder paths are fire-and-forget and never awaited under the scheduler's mutex.

**Waves**
| Wave | Package | Scope |
|---|---|---|
| L0 | lead | Shared hooks and stubs first, so workers never edit the same file. The ring path rings via `AlarmService` only with the exact-alarm permission (Android 17 mutes background alarm audio without it). If the service can't reach the foreground, the slot notifications are re-posted with sound. "Reminders on this device" is honored only while sync is connected. Release APKs no longer include `private/` assets. |
| A1 | C1 core | Each logged dose snapshots its amount and unit, with a manual Room migration 1→2 that backfills existing rows. CSV gains amount and unit columns and a UTF-8 BOM. |
| A1 | S server | Image builds and runs under podman, with a healthcheck, a smoke-test script and podman/Quadlet docs. |
| A1 | E release | Signing from properties or env, F-Droid/fastlane metadata, CI, CHANGELOG, PRIVACY and SECURITY files, versionCode 300. |
| A2 | R report | "Share with doctor" PDF, text and CSV. Quick-add a question from Today. |
| A2 | C2 backups | Automatic backup before restore and before the first sync, "Undo last restore", optional periodic backup to a chosen folder. |
| A2 | Y sync | Self-hosted sync client, experimental and off by default. Pairing, encrypted token, clone guard, ringing-time sync, "Reminders on this device". |
| B | L lock | App lock, off by default, plus what the alarm screen shows over the lock screen. |
| B | W widget | Read-only widget. |

**Deferred**
- Firebase / Google sign-in: needs a Firebase project before Google sign-in can be verified.
- Switching the foreground-service type to `systemExempted`: can't be verified here, and the Android 17 rule depends on the permission, not the type.
- Replace-restore as a user feature.
- A Take button in the widget.
- QR pairing, desktop, iOS and Wear OS.

## v0.4 plan
An architect and two advisors (Android platform, product/clinical wording) drafted this round, and two red teams (technical, scope) reviewed it assuming it was wrong. It was measured first on an Android 17 (API 37) emulator.

**Measured on Android 17 before starting**
- A real dose alarm rings unmuted, because exact-alarm permission exempts it from the new background-audio hardening. A stricter mode would mute it silently.
- The alarm page is shown by the full-screen notification. Starting it directly from the service is blocked, which is expected.
- Notifications of superseded slots piled up in the shade, and units never pluralized ("2 tablet").

**Packages**
| Package | Priority | Scope |
|---|---|---|
| L0 | lead | `DoseUnits` (plural and translated units, en/es), lint config with `MissingQuantity` as an error, a JVM test over every string resource (plural forms per language, same names and placeholders in en/es, no "count + word" in plain strings). |
| R | must | Reminder hardening. Each slot is posted inside its own guard, with a plain fallback notification. The next alarm is armed in `finally`. On Android 17, refused focus, a failed sound or any error in the alarm service also rings the notification channel. Superseded slots are cleared. The test alarm uses the same gate as real alarms. |
| Q | must | Lint errors fixed (0 left), plurals everywhere, the report in "label: n" form with units in the report's language, and narrow Spanish wording fixes. |
| B | should | Backup decoding with BOM, plurals, and "Replace all data": blocked while sync is connected or an alarm rings, a second confirm naming the medicines whose reminders stop, a safety copy first and Undo. |
| S | should | Sync connect code (paste button; typing never splits early), Next runs the check, a TLS error message, 100.64.0.0/10 counted as private. |
| V | lead | Verification on API 35 and 37 emulators: real doses (debug and R8 release), fault injection, upgrade from v0.3 without opening the app, two-phone ringing sync, HTTPS-only release, es-MX, and a 1-hour soak. It found a real bug: the second phone never synced while ringing, because the sync loop started before the alarm service. |

**Deferred**
- Firebase / Google sign-in: needs a Firebase project.
- A Take button in the widget, QR pairing, the desktop viewer and Wear OS.
- The `systemExempted` foreground-service type. The default Android 17 mode passes, and R adds the fallback instead.
- A broad Spanish terminology pass (v0.5). Buttons people already know are not renamed.

## v0.5 plan
Goal (the user's decisions): one shared Compose Multiplatform UI for Android, a Linux desktop app that rings from the
tray (AppImage), and a web app that works standalone in the browser and can also sync with the user's own server.
An architect and three advisors (shared UI on Android, Linux desktop, web) drafted it; two red teams reviewed it
assuming it was wrong, and two throwaway spikes (desktop, web) proved the risky parts before any real code.

**Ship order with stop points**
| Step | What | Status |
|---|---|---|
| S0 | Compose 1.13 / Material 3 1.5 / compileSdk 37.1 only, gated by a real dose on API 35 + 37 | done |
| A1 | `:shared` also builds for the web (wasmJs): Room on sqlite-web, Ktor browser engine, time zones never "SYSTEM" | done |
| A2 | `:ui` module: seams (files, share, clipboard, PDF, back, sync, reminders, settings slots), shared DateTimeText, compose resources, icons; the alarm path's imported symbols frozen (same names and signatures, pinned by a test) | done |
| Wave 1 | Six packages moved every screen into `:ui` with the same class names, each with UI tests rendering it on the JVM | done |
| A6 | `DosisRoot` (tabs, import/export) shared; MainActivity keeps only the theme, app lock, setup wizard and start-up | done |
| G1 | **Stop point A: Android v0.5.0.** Install over the previous build without opening, a real dose rings locked on API 35 + 37, cold-process fire, lock and widget survive, two-phone ringing sync, 12/24 h titles, R8 release dose | done |
| Y | Common sync controller and alert planning for computers (pull before a catch-up, sync while ringing, clock-skew and zone checks) | done |
| S2 | Linux desktop app: tray, D-Bus notifications, sound, wall-clock engine, single instance, autostart, AppImage; smoke-tested headless and on KDE Plasma 6.8 Wayland (stop point B) | done |
| S3 | Web app (preview): Room on OPFS in a worker, one tab, in-tab reminders, same-origin sync behind Caddy; Playwright suite (stop point C) | done |

**Rules that held throughout:** the reminder, widget, schema and server code shows no diff against v0.4; the setup wizard
and the biometric app lock stay Android-only (every wizard page is an Android system screen; the lock is
BiometricPrompt): this is the one accepted deviation from "every screen shared". Desktop and web get their own short
first-run sheet, and no app lock (they say so). The doctor report's words live in a Kotlin table (`ReportText`) because
compose resources can't load a language other than the UI's.

## v0.6 plan
A planner, two advisors (Android platform; Spanish wording) and a red team reviewed the round before any code. The user
decided: the widget Take button only on the larger widget, off by default, with no widget Undo; QR = the server prints a
per-device QR and the phone scans it ("show your code on a device" waits for per-device tokens); no smartwatch.

| Package | What | Gate |
|---|---|---|
| W | Widget Take: pure offer rules in `:shared` (`WidgetTake`), `DosisRepository.takeSlotIfExactly` (writes only if the slot's pending ids are exactly the rendered ones), a Glance callback that re-checks after a pull, writes under NonCancellable, pushes at once and redraws the widget; refused taps say so | GA: real taps on the R8 release build (hot, cold, double, stale, app lock, too close, not logged) |
| QS | Android QR scanner: CameraX + zxing, accepts only short `dosis1:` codes, fills the fields, never auto-connects, FLAG_SECURE | GB: emulator camera fed a QR image |
| Q3 | `dosis-server gen-token --qr URL`: terminal QR on stderr, token alone on stdout, UTF-8 safe, refuses http and non-terminals | GB: real pty + podman `--log-driver=none` (nothing in the journal) |
| E1 / E2 | Spanish (es-MX) and English wording pass; safety sentences changed only in vocabulary | GA/GC: i18n tests, screenshots |
| K | Cleanups: shared pickers in the care plan, a common screen-reader announce modifier, per-platform safety-copy count | unit + UI tests |

**Wear OS: evaluated and deferred.** There is no watch app. Phone notifications already reach a paired Wear OS watch
with Take all / Snooze, but in the default Alarm style the watch may not vibrate (the slot notifications are silent and
the ringing one is not bridged). A watch app would need Google Play services for the phone link (not in the F-Droid
build) or its own reminder engine. Candidate for later: make the bridged notification buzz in Alarm style.

## v0.7 plan (people)
Requirements were settled with the user first (one household per account; filters never change ringing; one Take all
per person; the person's label always visible; a real name before a second person or sync; each device chooses whom it
rings for; Android + server first, then desktop/web). A planner, platform and UX advisors and a red team reviewed it.

| Package | What | Gate |
|---|---|---|
| D | Room v3 (`person` table; person id, group and person stamps on every table, O(1) migration), person-stamp merge, backup format 2, `takeShown(ids)` (refuses ids that span 2+ people), `RingScope`, scoped `alertPendingInSlot`, per-person report/backup scope | G0: upgrade a v0.6 phone without opening it; the next dose rings |
| R | One notification and one alarm-page section per (minute, person); Take logs exactly the shown ids; a refused Take re-posts and keeps ringing | G1 (emulators) |
| W | Widget shows only people this device rings for; Take only for a one-person slot | G1 |
| U1–U3 | People screen, naming prompt and gates, Meds grouping, move; Today cards per (time, person), filters; per-person vitals, report, CSV, restore | unit/UI tests, G1 |
| Y | Per-device ring switches, new-person notice, old-server refusal, collision probe and re-key before the first upload | G1 against servers 0.6 and 0.7 |
| S | Server 0.7.0 stores `person` records; v0.6 clients keep working | interop matrix (0.6/0.7 phones × 0.4.0/0.7.0 servers) |
| C | Linux and web parity (stop point B) | G2 |

## Red-team corrections adopted
- Reminders were moved ahead of calendar views and theming.
- Past doses are back-filled, never auto-marked "missed". There is no "take now" once the next dose of that medicine is due.
- Room 3, not 2.8.5. JDK 21, not JBR. No Gradle toolchains. Room is exposed through `api`.
- Re-alert state was added to the schema, with a mutex around `reconcile()`. The app is not direct-boot aware.
- Sync never downgrades a taken dose, and PLANNED rows are not synced.
- Temperature is stored as entered. Status colors are independent of the accent.
- Spanish is included from day one.
- Prescriptions can carry "questions for the doctor/pharmacist" that are shown right away, not on the follow-up date.
