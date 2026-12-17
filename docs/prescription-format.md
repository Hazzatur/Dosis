# Prescription import format (`dosis.prescription` v1)

A prescription is a JSON file you can import from **Settings → Import prescription**. See [`samples/example-prescription.json`](../samples/example-prescription.json).

Importing the same file twice does nothing the second time. IDs come from the file's content, and records that already exist are kept as they are.

## Schedule
`schedule` has three fields: `rule`, `end` and `zoneId` (an IANA time zone such as `America/Mexico_City`).

| rule `type` | fields | meaning |
|---|---|---|
| `interval` | `anchor` (UTC instant of the first dose), `everyMinutes` | "every 8 hours" → `480`. Measured in elapsed time, so daylight-saving changes don't shift it. |
| `times` | `startDate`, `times` (`"HH:MM"` list) | Fixed clock times every day |
| `prn` | `minIntervalMinutes?`, `maxPerDay?` | As needed; no reminders |

| end `type` | fields | meaning |
|---|---|---|
| `days` | `days` | "for N days". For `interval`, this is N×24h ÷ interval doses (every 8 h for 5 days = 15). |
| `count` | `count` | Exact number of doses |
| `until` | `date` | Last day, inclusive |
| `never` | | Open-ended (doses are planned 30 days ahead on a rolling basis) |

`alreadyTaken` lists planned dose instants that were already taken before importing. Past doses that aren't listed show up as "not logged" so you can back-fill them. They never ring.

## Forms
`TABLET`, `CAPSULE`, `SUSPENSION`, `SYRUP`, `INHALER`, `DROPS`, `INJECTION`, `CREAM`, `OTHER`.

## Instruction kinds
`ISOLATION` (shows a "day N of M" countdown), `DIET`, `QUESTION` (shown on Today until marked done), `GENERAL`.

## Privacy
Keep real prescriptions out of git. Anything in `private/assets/seed/prescription.json` is bundled into your own builds (offered as "Load bundled prescription"), and git ignores the whole `private/` folder.
