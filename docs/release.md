# Releasing Dosis

How to version, sign, check and publish a release, plus the F-Droid recipe and the Google Play declarations.
Nothing here needs secrets in the repository: keys live outside it, and CI builds unsigned release APKs.

## Versioning

- SemVer tags `vMAJOR.MINOR.PATCH` (for example `v0.4.0`). 0.x means anything may still change.
- `versionCode = major × 10000 + minor × 100 + patch`: 0.4.0 → **400**, 0.4.1 → 401, 1.0.0 → 10000.
  (0.1.0 and 0.2.0 used 1 and 2; every later code is larger, so updates install normally.)
- `versionCode` and `versionName` are **literals** in `androidApp/build.gradle.kts`. F-Droid's update checker parses
  them with a regex, so never compute them.
- Both flavors share the same versionCode; their application IDs differ (`com.hazzatur.dosis`, `com.hazzatur.dosis.gms`).
- Server: `SERVER_VERSION` in `server/src/main/kotlin/com/hazzatur/dosis/server/Protocol.kt` follows the app version.

## Signing

There are two keys, both kept **outside** the repository (for example `~/.config/dosis/keys/`, mode 600) with an
offline backup:

| Key | Used for | If lost |
|---|---|---|
| `dosis-foss.jks` | `foss` APKs on GitHub Releases and F-Droid (reproducible builds ship this signature); Android developer verification | Every user must uninstall and reinstall. Back it up. |
| `dosis-play-upload.jks` | Uploading `gms` bundles to Google Play (Play App Signing holds the real app key) | Can be reset through Play support. |

Create a key once:

```bash
keytool -genkeypair -keystore ~/.config/dosis/keys/dosis-foss.jks -storetype PKCS12 \
  -alias dosis -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=Dosis"
```

The build signs `release` builds only when a keystore is configured, from either source (environment variables win):

| Environment variable | `keystore.properties` key |
|---|---|
| `DOSIS_KEYSTORE_FILE` | `storeFile` (absolute, or relative to the repository root) |
| `DOSIS_KEYSTORE_PASSWORD` | `storePassword` |
| `DOSIS_KEY_ALIAS` | `keyAlias` |
| `DOSIS_KEY_PASSWORD` | `keyPassword` |

`keystore.properties` sits at the repository root and is git-ignored (so are `*.jks` and `*.keystore`):

```properties
storeFile=/home/me/.config/dosis/keys/dosis-foss.jks
storePassword=…
keyAlias=dosis
keyPassword=…
```

With neither present, `assembleFossRelease` produces `androidApp-foss-release-unsigned.apk` (this is what CI and
F-Droid build). Signing uses APK Signature Scheme v2 + v3 (no v1: minSdk is 26).

One signing config is applied to both flavors. To build the Play bundle with the upload key, point the variables at it
for that one command:

```bash
DOSIS_KEYSTORE_FILE=~/.config/dosis/keys/dosis-play-upload.jks DOSIS_KEY_ALIAS=upload \
DOSIS_KEYSTORE_PASSWORD=… DOSIS_KEY_PASSWORD=… ./gradlew :androidApp:bundleGmsRelease
```

Check a signed APK: `$ANDROID_HOME/build-tools/36.0.0/apksigner verify --print-certs <apk>`.

## Release checklist

1. On `main`, with a clean tree, CI green.
2. Bump `versionCode`/`versionName` in `androidApp/build.gradle.kts` (and the server version).
3. `CHANGELOG.md`: move items from *Unreleased* into the new version with today's date.
4. Write `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt` and the `es-419` one (≤ 500 characters each).
5. If the UI changed, update screenshots (synthetic demo data only, `-PnoSeed=true` builds) in `docs/screenshots/`
   and copy them to `fastlane/metadata/android/en-US/images/phoneScreenshots/` (1.png …; no GIFs).
6. Commit, tag `vX.Y.Z`, push the tag.
7. Build from a **fresh clone of the tag** (never the working tree), with JDK 21:
   ```bash
   git clone --branch v0.8.0 https://github.com/Hazzatur/Dosis.git dosis-release && cd dosis-release
   export JAVA_HOME=/path/to/jdk-21
   export ANDROID_HOME=/path/to/Android/Sdk          # a fresh clone has no local.properties to point at the SDK
   # Signed if keystore.properties / DOSIS_* are set. The flags keep the passwords out of a long-lived daemon and out
   # of the configuration cache, and make sure nothing is reused from another checkout's build cache.
   ./gradlew --no-daemon --no-configuration-cache --no-build-cache :androidApp:assembleFossRelease
   scripts/check-apk.sh                                # no seed, no Google code in foss, no dependency-info block
   mkdir -p dist && cp androidApp/build/outputs/apk/foss/release/androidApp-foss-release.apk dist/dosis-0.8.0-foss.apk
   ```
   (AGP 9 has no `applicationVariants` output renaming, so the copy is the rename.)
8. Smoke-test on a phone: install over the previous version, check that the next alarm time is unchanged and that a
   10-second test alarm rings with the screen locked.
9. Create the GitHub Release for the tag: attach `dosis-X.Y.Z-foss.apk`, the AppImage, the web tarball and a
   `SHA256SUMS` file (bare file names), paste the changelog section and the SHA-256 of the signing certificate.
10. Google Play (when the listing exists): `bundleGmsRelease` with the upload key, upload to the testing track first.
11. F-Droid picks up the new tag by itself (`UpdateCheckMode: Tags`); check the build log once it runs.

## F-Droid

The `foss` flavor has no Google/Firebase code, no proprietary libraries, and no anti-features (the optional sync server
is free software the user runs). `USE_EXACT_ALARM` and `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` are fine on F-Droid.
CI fails if Firebase or Play services ever reach `foss` (dependency graph and dex check).

Store text and screenshots come from `fastlane/metadata/android/` in this repository: `en-US/` and `es-419/`
(Latin-American Spanish; Google Play has no `es-MX`, and the F-Droid client falls back by language, so Mexican devices
get it). Screenshots live only in `en-US/` and are used for every language. Missing for now: `images/icon.png`
(512 × 512) and `images/featureGraphic.png` (1024 × 500); F-Droid uses the APK icon until they exist.

### fdroiddata recipe (draft)

Submit as a merge request to [fdroiddata](https://gitlab.com/fdroid/fdroiddata) as
`metadata/com.hazzatur.dosis.yml`. The signing-certificate hash below is the `dosis-foss` key's.

```yaml
Categories:
  - Medication
  - Health Manager
License: GPL-3.0-or-later
AuthorName: hazzatur
SourceCode: https://github.com/Hazzatur/Dosis
IssueTracker: https://github.com/Hazzatur/Dosis/issues
Changelog: https://github.com/Hazzatur/Dosis/blob/HEAD/CHANGELOG.md

AutoName: Dosis

RepoType: git
Repo: https://github.com/Hazzatur/Dosis.git
Binaries: https://github.com/Hazzatur/Dosis/releases/download/v%v/dosis-%v-foss.apk

Builds:
  - versionName: 0.8.0
    versionCode: 800
    commit: v0.8.0
    subdir: androidApp
    sudo:
      - apt-get update
      - apt-get install -y openjdk-21-jdk-headless
      - update-java-alternatives -a
      - sdkmanager "platforms;android-37.1"  # Compose 1.13 needs compileSdk 37.1; check the buildserver has it
    gradle:
      - foss

AllowedAPKSigningKeys: c235e9dda8c219a5d6276dddb456f003ee739c981cbf89330ffd2632bbcfb1a2

AutoUpdateMode: Version
UpdateCheckMode: Tags ^v[0-9.]+$
CurrentVersion: 0.8.0
CurrentVersionCode: 800
```

- `Binaries:` turns on reproducible-build verification: F-Droid builds the APK itself, compares it with the one on the
  GitHub release, and if they match, publishes **our** signed APK. Users can then switch between GitHub and F-Droid
  builds without reinstalling.
- No `prebuild` step is needed: the private prescription seed is wired into debug builds only, and `private/` is not in
  the repository anyway.
- Get the certificate hash with `apksigner verify --print-certs dist/dosis-0.8.0-foss.apk` (the "SHA-256 digest" line).
- Both categories exist in fdroiddata's `config/categories.yml` (checked 2026-12). VERIFY again when submitting.

## Reproducible builds

What the build already does:

- `dependenciesInfo { includeInApk = false; includeInBundle = false }`: no Google-encrypted dependency block in the APK
  signing block (F-Droid rejects it, and nobody else can read it). `scripts/check-apk.sh` fails if it comes back.
- `vcsInfo { include = false }` for release: no `META-INF/version-control-info.textproto`, so an APK built from a source
  tarball, a shallow clone or a checkout with local changes is byte-identical to one built from the tag.
- Gradle wrapper and every plugin and library version are pinned; R8 in AGP 9.5 no longer depends on the CPU count.
- Zip entries carry fixed timestamps (AGP default).

What you must do:

- Build with **JDK 21** (F-Droid's build server uses OpenJDK 21) and the wrapper's Gradle, on Linux, from a fresh clone
  of the tag.
- Keep `compileSdk`/build-tools as the build declares them; don't build with a newer local SDK that AGP would pick up.
- Before tagging a release that goes to F-Droid, build the unsigned APK twice (two clean clones) and compare:
  `cmp a.apk b.apk`. After F-Droid has built, `apksigcopier compare dosis-0.8.0-foss.apk --unsigned <fdroid-unsigned.apk>`
  (or `fdroid build --server` + `fdroid verify` locally).

Known risks, with the fix to try only if a diff actually shows up:

- `assets/dexopt/baseline.prof` / `.profm` (from the AndroidX/Compose library profiles) are listed by F-Droid as
  occasionally non-deterministic. Last resort (costs some startup speed): disable the ART-profile tasks with
  `tasks.configureEach { if (name.contains("ArtProfile")) enabled = false }`.
- **apksigner version.** F-Droid's docs warn that signatures made by apksigner ≥ 35 could not be copied by
  apksigcopier (fdroiddata issue 3299). VERIFY whether that is fixed. If it is not: build unsigned and sign by hand with
  `build-tools/34.0.0/apksigner` (not installed on the dev machine at the time of writing; only 35 and 36 are).
  Gradle signs with AGP's bundled apksig library, not with the build-tools apksigner.
- Checked locally on 2026-12-13: a signed and an unsigned `fossRelease` build had identical zip entries (same CRCs) and
  no `version-control-info` file. This used the same Gradle daemon and cache; the two-clean-clones check above is
  still the real test.

## Google Play (`gms` flavor)

Not published yet. What the listing will need:

| Item | What to do |
|---|---|
| App bundle | `bundleGmsRelease`, signed with the **upload** key; enroll in Play App Signing. |
| `SCHEDULE_EXACT_ALARM` | Only in `gms` (Play does not allow `USE_EXACT_ALARM` for medication reminders: it is reserved for alarm-clock and calendar apps). No declaration form, but on Android 14+ it is denied by default: the setup wizard asks the user to allow it, and without it reminders fall back to inexact alarms with a warning. |
| `USE_FULL_SCREEN_INTENT` | Full-screen intent declaration in *App content* is mandatory. Claim the "alarm" use with an honest description: "user-scheduled medication alarms that ring at an exact time and show a full-screen alarm". Play may refuse the automatic grant; the app already checks `canUseFullScreenIntent()` and the wizard sends the user to the system setting, so a refusal does not block publishing. |
| Foreground service `mediaPlayback` | `AlarmService` plays the alarm sound while ringing (≤ 3 min). Declare it in the FGS form: description, user impact ("a missed medication dose"), and a **video** link (unlisted YouTube) showing a dose being set and the alarm ringing on a locked phone. Under Android 17 rules (`targetSdk 37`) background audio needs the exact-alarm permission plus `USAGE_ALARM`, which is why ringing depends on exact alarms. Moving to `systemExempted` is planned for v0.4. |
| Health apps declaration | Mandatory, also for testing tracks. Category: **Medication and Treatment Management**. |
| Privacy policy URL | Serve [PRIVACY.md](../PRIVACY.md) (for example via GitHub Pages) and link it in the console and the listing. |
| Store description | Must include "Dosis is not a medical device and does not give medical advice." (already in `full_description.txt`). |
| Data safety | Without Firebase: data leaves the phone only to a server the user configures. Declare conservatively: *Health info* (and *Other: medication*) **collected, optional, for app functionality**, encrypted in transit, user can delete; **not shared**; no ads, no analytics. If Google sign-in / Firebase is ever added: add email, name and user IDs, an in-app "delete my account and data" flow and a web deletion URL. |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | `foss` only (Play restricts it). Without the permission, the wizard falls back to the system battery-optimization list (`PhoneChecks`). |
| Target API | Play requires 36 since 2026-08-31; the app targets 37. |
| Screenshots | Play requires the long side to be at most twice the short side. The current 360 × 800 screenshots are 2.22:1, so take new ones for Play (for example 1080 × 1920) or pad them. Also a 512 × 512 icon and a 1024 × 500 feature graphic. |
| New personal developer account | A closed test with at least 12 testers for 14 days is required before production. |

## Android developer verification

From 2026-09-30 (some countries; worldwide in 2027) Android requires apps installed outside Play to come from a
registered developer. Register `com.hazzatur.dosis` with the **foss signing key** in the Android Developer Console.
Reproducible F-Droid builds ship that same signature, so they stay covered; an F-Droid-signed build would use a different
key and need extra registration.

## CI

`.github/workflows/ci.yml` runs on pushes to `main`, on tags `v*` and on pull requests, with no secrets:

- JDK 21 (Temurin), Android SDK `platforms;android-37.1` + `build-tools;36.0.0`, Gradle cache.
- `:shared:jvmTest :server:test :androidApp:testFossDebugUnitTest`, debug builds of both flavors, and unsigned
  release builds of both flavors.
- The `foss` release dependency graph must not contain Firebase / Play services, then `scripts/check-apk.sh`
  (no seed in release APKs, no `com.google.firebase` / `com.google.android.gms` in foss APKs, no dependency-info block).
- APKs are uploaded as workflow artifacts (14 days).
- A second job builds the server container image with Docker and runs `scripts/server-smoke.sh` against it (or a plain
  `/health` check if the script is missing).

Before making the repository public, pin every action to a full commit SHA. Signed releases stay a manual step on the
maintainer's machine (keys never go into CI).
