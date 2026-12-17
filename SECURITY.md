# Security policy

Dosis handles health information, so security reports are very welcome.

## Reporting a vulnerability

- Please report privately through GitHub: the repository's **Security** tab → **Report a vulnerability**.
  Do **not** open a public issue for security problems.
- **Never include real health data** (yours or anyone else's) in a report. Use made-up medicines and values.
- Include the app or server version, the build (`foss` or `gms`), the Android version and device, and steps to reproduce.
- You should get an acknowledgement within 7 days. We will agree on a disclosure date with you once a fix is ready, and
  credit you in the changelog unless you prefer otherwise.

## Supported versions

| Component | Supported |
|---|---|
| Android app | the latest release only (currently 0.8.x) |
| Sync server | the latest release only (currently 0.8.x) |

Older versions get no fixes; please update first and check that the problem still happens.

## In scope

- Health data leaving the phone without the user asking for it (network, logs, other apps, cloud backup).
- Exposure of exported backups, CSV files or shared reports beyond what the user chose.
- Sync server: authentication and token handling, one user reading or changing another user's data, data surviving a
  delete request.
- Anything that stops a scheduled reminder from ringing (alarm suppression), or makes a dose look taken when it was not
  (or the other way round).
- A connect code shown by the app ending up in screenshots, the recent-apps preview, logs or the clipboard.
- Release integrity: signing, the `foss` build pulling in Google/Firebase code, personal data in release APKs.

## Out of scope

- Attacks that need a rooted or already compromised phone, or physical access to an unlocked phone.
- Exported backup and CSV files being readable: they are unencrypted by design and the app says so.
- A sync server set up by its operator without HTTPS or with weak tokens.
- Denial of service against a self-hosted server by someone who already holds a valid token.
