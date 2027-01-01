# LocalWatch

**Your watch. Your data. Your phone.**

[![CI](https://github.com/fedrux/localwatch/actions/workflows/ci.yml/badge.svg)](https://github.com/fedrux/localwatch/actions/workflows/ci.yml)
[![License: AGPL-3.0-or-later](https://img.shields.io/badge/license-AGPL--3.0--or-later-blue.svg)](LICENSE)

LocalWatch is a privacy-first, fully local health data hub for smartwatches. The goal is an
Android app that talks **directly to your watch over Bluetooth** (starting with the Huawei
Watch 4 Pro), keeps every reading in an encrypted database on your phone, analyses it on-device
and lets you back it up as a password-encrypted file you can store anywhere - including a
synced Google Drive folder - because the file is encrypted before it leaves the app.

No account. No cloud. No telemetry. No `INTERNET` permission.

> **Branch `gadgetbridge` - the integrated app: Gadgetbridge sync engine + LocalWatch layer.**
> This branch is a downstream of [Gadgetbridge](https://gadgetbridge.org/) (upstream
> `2026.12.0`, AGPL-3.0-or-later, retained under its own licence and copyright).
>
> - **One app, one launcher: LocalWatch** (applicationId `org.localwatch.app`, app name
>   "LocalWatch"). From the LocalWatch screen the button **"Orologio e sincronizzazione"** opens
>   the embedded Gadgetbridge device/sync screen (no separate icon). Uninstall any upstream
>   Gadgetbridge build before installing, because this app declares the same Pebble provider
>   authority.
> - **Automatic data feed**: when the LocalWatch screen is opened it calls `GadgetbridgeBridge`,
>   which copies the last 30 days of what Gadgetbridge synced from the watch (steps, distance,
>   heart rate, resting heart rate, SpO2, stress, sleep stages) into the encrypted LocalWatch
>   database. No manual export needed after pairing.
> - **No `INTERNET` permission**: Gadgetbridge mainline removes it from the merged manifest and
>   the privacy gate (`scripts/check_merged_manifest.py`) fails the build on `INTERNET`,
>   network state, `AD_ID` or any permission outside the upstream allowlist.
> - **Trimmed permissions**: sensitive upstream Gadgetbridge permissions not needed for watch
>   sync and health analysis (SMS, call log, phone state, calls, contacts, calendar, location,
>   camera, overlays, media content control) are removed from the merged manifest
>   (`tools:node="remove"`) and are forbidden by the gate. What remains is Bluetooth,
>   notifications, foreground service, boot/companion/battery helpers and legacy storage.
>   The upstream notification listener (phone notifications forwarded to the watch) and its
>   monitor service are removed too, because Play Protect hard-blocks sideloaded apps that
>   declare `NOTIFICATION_LISTENER`. The LocalWatch layer itself needs none of this.
> - Core (`core/`, zero runtime dependencies) is unchanged from `main`: importers, analytics,
>   `.lwb` crypto and the offline report builder.
>
> The `main` branch keeps the standalone LocalWatch app (file-picker import, no Bluetooth sync).
> Debug APK: artifact `localwatch-sync-debug-apk` of the latest *Gadgetbridge + LocalWatch* job
> on the Actions tab. See [docs/android-app.md](docs/android-app.md) for the design.

Read this in [Italian](README.it.md).

## Why

Smartwatch vendors collect health data in their clouds. Huawei Health does not even offer an
official sync to Android's on-device Health Connect. LocalWatch takes the opposite approach:

- **direct sync** from the watch to your phone, reusing the community-tested Gadgetbridge
  Huawei/Honor Bluetooth stack instead of depending on the vendor app;
- **everything on-device**: storage, analysis, charts and reports run on your phone;
- **portable, encrypted backups**: move to a new phone without an account and without giving
  anyone your health records;
- **verifiable privacy**: guarantees are enforced by tests, not just by promises.

## Privacy by construction

| Guarantee | How it is enforced |
|---|---|
| Core never touches the network | `core` has **zero runtime dependencies** beyond the Kotlin standard library; `PrivacyGateTest` fails CI if network APIs appear in the sources |
| Backups are encrypted before leaving the device | `.lwb` = AES-256-GCM + PBKDF2-HMAC-SHA256 (600 000 iterations), all from the platform JDK/Android crypto - see [docs/backup-format.md](docs/backup-format.md) |
| No cloud, no account, no telemetry | There is no server component at all |
| Android app cannot access the internet | The app declares **no permissions at all** (no `INTERNET`, no storage, no location); CI builds the APK and `scripts/check_merged_manifest.py` fails if the **merged** manifest gains `INTERNET`, `AD_ID`, location, storage or any unexpected third-party permission |
| Android local database encrypted | SQLCipher 4.22.0 database; a random 256-bit key is wrapped by a non-exportable Android Keystore key (`DbKeyManager`) |
| Android cloud backup disabled | `allowBackup=false` + `dataExtractionRules` + `fullBackupContent` exclude everything, checked by the manifest gate |
| No scripts in reports | `ReportBuilder` produces a single static HTML file: inline CSS + inline SVG charts, no `<script>`, no `src=`/`href=`, no external URLs, CSP `default-src 'none'; style-src 'unsafe-inline'`; tests assert all of this and that untrusted imported strings are HTML-escaped |

See [PRIVACY.md](PRIVACY.md) for the full threat model, including what LocalWatch cannot
control (for example: the vendor app keeps uploading until you unpair the watch from it).

## Repository layout

```
core/                     Kotlin/JVM library, zero runtime dependencies, JVM-testable on a PC
  src/main/kotlin/org/localwatch/core/
    Metrics.kt            canonical metric registry
    Model.kt              MetricSample, SleepSession, Workout, ImportResult
    HealthStore.kt        storage contract + InMemoryHealthStore
    TimeUtil.kt           timestamp normalization + epoch conversion
    importer/             CsvImporter, HuaweiExportImporter
    analytics/            daily aggregation, sleep nights, Pearson correlations
    backup/               MiniJson, BackupCodec (.lwb payload), BackupCrypto (AES-GCM + PBKDF2)
    report/               ReportBuilder: self-contained offline HTML report (inline CSS/SVG, CSP)
app/                      Android app (Compose): dashboard, SAF import, .lwb backup/restore, HTML report
  src/main/java/org/localwatch/app/
    MainActivity.kt       Compose entry point
    LocalWatchViewModel.kt  import/backup/dashboard state (coroutines, IO dispatcher)
    data/                 DbKeyManager (Android Keystore), SqlCipherHealthStore (HealthStore)
    ui/LocalWatchApp.kt   dashboard, cards, mini charts, password dialog, Italian UI
scripts/check_merged_manifest.py   privacy gate on the merged Android manifest
docs/                     architecture, Android app design, data sources, backup format, phase 0 gate
.github/workflows/ci.yml  core tests (Linux/Windows) + Android build, lint, manifest gate, debug APK
```

## Quick start (contributors)

The PC is used **only for building and testing**; the product is the Android app.

Requirements: JDK 21 (the Gradle wrapper downloads Gradle itself). For the Android app you also
need the Android SDK with platform `android-37.2` and build-tools `37.0.0` (Android Studio or
command-line tools).

```bash
./gradlew :core:test                              # core tests, no Android SDK needed
./gradlew :app:assembleDebug                      # debug APK -> app/build/outputs/apk/debug/
./gradlew :app:lintDebug
python3 scripts/check_merged_manifest.py          # privacy gate on the merged manifest
```

On Windows use `gradlew.bat`. The core suite includes the privacy gate, importer fixtures,
analytics and backup tests.

### Try the core from Kotlin

```kotlin
val store = InMemoryHealthStore()
HuaweiExportImporter.import(store, File("path/to/unzipped-huawei-export"), tzOffsetMinutes = 60)
CsvImporter.import(store, File("my-data.csv").readText())

val summary = Analytics.buildSummary(store)
val top = Analytics.correlations(summary.daily).take(5)

// Encrypted portable backup
val json = BackupCodec.exportJson(store).toByteArray()
val blob = BackupCrypto.encrypt(json, password)
// ...and restore
val restored = InMemoryHealthStore()
BackupCodec.importJson(restored, BackupCrypto.decrypt(blob, password).decodeToString())
```

## Data sources

- **Huawei Health official export** - request your data from the HUAWEI ID Privacy centre
  (Privacy centre -> Request your data), unzip the download, then import the folder with
  `HuaweiExportImporter`. The adapter reads the community-reverse-engineered JSON format
  best-effort and reports unrecognised keys as warnings. See [docs/data-sources.md](docs/data-sources.md).
- **Generic CSV** - `metric,ts,value[,unit]`, e.g. `heart_rate,2026-12-01T08:00:00,72,bpm`.
  Useful for any other source or for synthetic test data.
- **Direct Bluetooth sync from the watch** - planned via a downstream integration of
  Gadgetbridge; see [docs/android-app.md](docs/android-app.md) and the validation gate in
  [docs/phase-0-validation.md](docs/phase-0-validation.md).

## Documentation

- [ARCHITECTURE.md](ARCHITECTURE.md) - modules, data flow, canonical schema, analytics rules
- [docs/android-app.md](docs/android-app.md) - Android app design (Gadgetbridge downstream, Room/SQLCipher, encryption, SAF backup)
- [docs/backup-format.md](docs/backup-format.md) - `.lwb` encrypted backup format specification
- [docs/data-sources.md](docs/data-sources.md) - Huawei export, CSV format, Gadgetbridge notes
- [docs/phase-0-validation.md](docs/phase-0-validation.md) - 30-day real-device validation gate on a Huawei Watch 4 Pro
- [PRIVACY.md](PRIVACY.md) - privacy guarantees and threat model
- [ROADMAP.md](ROADMAP.md) - milestones and stop criteria
- [CONTRIBUTING.md](CONTRIBUTING.md) - how to contribute safely

## Disclaimer

LocalWatch is an independent open-source project, not affiliated with or endorsed by Huawei or
the Gadgetbridge project. It is a wellness tool, **not a medical device**, and nothing it shows
is medical advice. Correlations describe association, not causation.

## License

[AGPL-3.0-or-later](LICENSE). This keeps LocalWatch compatible with the Gadgetbridge ecosystem
(also AGPL-3.0-or-later): if you improve LocalWatch and distribute it, you share the source.
