# Privacy policy

*Applies to the Dosis Android app (all builds: F-Droid/GitHub `foss` and Google Play `gms`), the Dosis Linux app
(AppImage), the Dosis web app and the optional Dosis sync server. Last updated: 2026-12-17.*

Dosis is a medication reminder and tracker. It stores health-related information you enter yourself: medicines and
doses, when you took them, vitals (temperature, blood pressure, pulse, SpO₂), appointments, questions and notes.

## Short version

- **No ads, no analytics, no tracking, no crash reporting.** Dosis contains no advertising or analytics SDKs.
- **No account.** You do not sign in to use Dosis.
- **Your data stays on your phone** unless you set up sync with a server that you run yourself.
- The developers of Dosis never receive your data.

## Where your data is kept

- **On your phone**, in the app's private storage. Other apps cannot read it.
- **Not in Google cloud backup.** Dosis opts out of Android cloud backup. When you move to a new phone with Android's
  device-to-device transfer (cable or Wi-Fi), the app data can be copied to the new phone.
- **Backup and CSV files** are created only when you choose *Export* in Settings (or turn on automatic backup), and they are saved where you pick
  (for example your Downloads folder or a cloud drive app). These files are **not encrypted**: anyone who can open the
  file can read it. Keep them somewhere safe and delete old ones you no longer need.
- **Sharing** (for example sending an export to your doctor) happens only when you tap *Share*, through the app you
  choose. What that app does with the file is covered by its own policy.
- **Safety copies** are kept in the app's private storage before a restore and before the first sync (the last 5).
  They are never uploaded and are left out of device-to-device transfer. If you turn on *Automatic backup to a
  folder*, a copy is written every day to the folder you pick; like exports, these files are not encrypted.
- **Doctor reports** (PDF, text or CSV) are made only when you ask for one, kept in the app's cache until shared,
  and deleted the next time the app starts.
- **The home-screen widget** shows only how many medicines are due unless you turn on names. The optional Take button
  is hidden while the app lock is on. **The app lock** uses Android's own fingerprint, face or screen lock; Dosis never
  sees or stores them.
- **A paired smartwatch** may show medicine names from reminders, whatever the lock-screen setting.
- **People.** If you add people (Settings → People), their names, labels and medicines are kept like the rest of your
  data: on this device, in your backups and, if you use sync, on your server. Each person's **label** (a name or an
  initial you choose) is shown on reminders, the lock screen, the alarm page and the widget even when medicine names
  are hidden, so you can tell whose dose it is: pick a label you're comfortable showing there.

## Sync (optional)

Dosis can be connected to the **self-hosted Dosis sync server**, which you (or someone you trust) run on your own
computer or server. Sync is off unless you set it up. When it is on:

- your records are sent to **that server only**, protected in transit by HTTPS;
- the server stores them so your other devices can fetch them; it does not share them with anyone;
- whoever runs the server can read the data on it. It is not end-to-end encrypted;
- you can turn sync off at any time and delete your data from the server.

One sync account is one household: everyone who uses it can see and change every person's data. There are no
per-person permissions, so share an account only with people you'd show all of it to.

**Show connect code** (Settings → Data) shows this device's code as a QR and as text so you can connect another device.
Anyone who sees it can read and change your data on the server, and the new device shares this device's token. On
Android it can't be screenshotted, and it is never copied to the clipboard.

Dosis has no central server and the developers run no sync service.

## Linux app

- **Where:** `~/.local/share/dosis/` (or `$XDG_DATA_HOME/dosis`): the database, settings, the sync token and safety copies.
  The folder is readable only by your user (0700) and the files are created 0600. They are **not encrypted**: anyone
  who can log in as you, or read your home folder, can read them. Don't use Dosis on a shared computer account.
- **No app lock** on the computer. The lock on your phone doesn't protect the computer.
- **Notifications show no medicine names** unless you turn that on in Settings, and never while Do Not Disturb is on
  (KDE turns it on during screen sharing). The tray icon's tooltip never shows names.
- **Logs** (which can end up in the system journal when Dosis starts at login) carry only short error codes, never
  medicine names, doses, notes or tokens. Crash dumps are turned off.
- **Network:** only your own sync server, if you connect one. No other connections.
- **Removing it:** quit Dosis, then delete `~/.local/share/dosis/` and `~/.config/autostart/dosis.desktop`.

## Web app

- **Where:** in your browser's storage for that exact web address (Origin Private File System and localStorage). It is
  **not encrypted**, and anyone who can use that browser profile can read it, as can browser extensions you install.
- **The browser can delete it:** clearing site data, a private window, or Safari's 7-day cleanup removes everything.
  Export backups, or connect your server. *Settings → Delete Dosis data from this browser* removes it on purpose.
- **Whoever hosts the web app can change it to read your data.** There is no official Dosis website: host it yourself
  (for example next to your sync server) or use a host you trust.
- **No third-party requests:** fonts are bundled, there are no analytics, and a strict content security policy blocks
  other sites. Only your sync server is contacted, if you connect one. The sync token is kept in the browser's storage.

## Permissions

| Permission | Why |
|---|---|
| Notifications, exact alarms, full-screen alarm, foreground service (media playback), wake lock, vibrate, run at startup | To ring medication reminders on time, also after a reboot and over the lock screen. |
| Ignore battery optimizations (F-Droid/GitHub build only) | So the phone's battery saver does not delay or block reminders. |
| Internet, local network | Only for the optional sync server you configure. |
| Camera (asked only when you tap *Scan QR code*) | Only to read a sync connect code. Frames are processed on the phone, never stored or sent, and the camera is off as soon as the scanner closes. The QR code is the key to your data on the server: scan only your own. |

## Deleting your data

- Uninstall Dosis, or use Android *Settings → Apps → Dosis → Storage → Clear storage*, to remove everything on the
  phone.
- Delete any backup or CSV files you exported, wherever you saved them.
- If you used sync, delete your data on the server too (the server can delete all of a user's data on request).

## Children

Dosis is not directed at children. An adult may keep a child's medicines in Dosis as one of their people; that data
stays on the adult's devices (and their own server, if they use sync). Dosis collects no data from anyone, so it
collects none from children.

## Medical disclaimer

Dosis is **not a medical device** and does not give medical advice, diagnosis or treatment. It helps you remember what
you and your doctor already decided. Always follow your doctor's and pharmacist's instructions. Do not rely on any app
as the only way to remember a medicine that you must not miss.

## Changes and contact

Changes to this policy are listed in the repository history and in [CHANGELOG.md](CHANGELOG.md).
Questions: open an issue in the project's repository (do not include real health information). Security problems: see
[SECURITY.md](SECURITY.md).
