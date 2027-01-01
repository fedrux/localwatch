# Changelog

All notable changes to this project are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and the project uses
[Semantic Versioning](https://semver.org/).

## [0.4.4] - 2027-01-01 (branch `gadgetbridge`)

Device discovery without location permission on Android 12+.

### Changed

- `DiscoveryRequirements`: on Android 12+ (API 31+) only `BLUETOOTH_SCAN` and
  `BLUETOOTH_CONNECT` are requested, and the location toggle is no longer required to start
  device discovery (location permission/toggle remain required only on Android 11 and older,
  where BLE scanning needs them).
- Manifest: `BLUETOOTH_SCAN` declared with `usesPermissionFlags="neverForLocation"`.
- This makes the embedded Gadgetbridge discovery screen work without the location permission
  that LocalWatch removes for privacy/Play Protect reasons.

## [0.4.3] - 2027-01-01 (branch `gadgetbridge`)

Remove the Notification Listener capability so Google Play Protect stops hard-blocking the APK.

### Changed

- Removed the upstream Gadgetbridge `NotificationListener` service
  (`BIND_NOTIFICATION_LISTENER_SERVICE`) and `NotificationCollectorMonitorService` from the
  manifest. Google Play Protect hard-blocks internet-sideloaded apps that declare
  `RECEIVE_SMS`, `READ_SMS`, `NOTIFICATION_LISTENER` or `ACCESSIBILITY`; notification
  forwarding to the watch is disabled in this downstream.
- Privacy gate now fails if a notification-listener or accessibility service component appears
  in the merged manifest.
- First public debug release asset: `sync-v0.4.2`, then `sync-v0.4.3` on GitHub Releases.

## [0.4.2] - 2027-01-01 (branch `gadgetbridge`)

Trimmed manifest permissions to avoid the Google Play Protect block on sideloaded installs.

### Changed

- Removed from the merged manifest with `tools:node="remove"` the upstream Gadgetbridge
  permissions not needed for watch sync/health analysis: SMS (receive/send), call log,
  outgoing-call processing, calls (call/answer), phone state, contacts, calendar, location
  (fine/coarse/background), camera, system alert window and media content control. Upstream
  features relying on them (SMS/call notifications, caller lookup, calendar, camera, weather
  by location, overlays) are disabled in this downstream.
- Privacy gate: those permissions are now explicitly forbidden and removed from the allowlist.
- Explains and fixes the Google Play Protect "App bloccata" dialog on Android.

## [0.4.1] - 2026-12-31 (branch `gadgetbridge`)

LocalWatch is now the single visible app.

### Changed

- Single launcher icon: removed the separate Gadgetbridge launcher entry; the app is named
  **LocalWatch** (`applicationId org.localwatch.app`, mainline flavour `app_name`).
- New first button **"Orologio e sincronizzazione"** in the LocalWatch screen: opens the embedded
  Gadgetbridge device/sync screen (`ControlCenterv2`) inside the same app.
- Manifest privacy gate updated for the new application id.
- Note: uninstall upstream Gadgetbridge before installing (same Pebble provider authority).

## [0.4.0] - 2026-12-31 (branch `gadgetbridge`)

Integrated app: Gadgetbridge sync engine + LocalWatch layer (downstream of Gadgetbridge 2026.12.0).

### Added

- Merged downstream tree: upstream Gadgetbridge app + LocalWatch `:core` module + LocalWatch
  Compose activity (`org.localwatch.app`) exposed as an additional **LocalWatch** launcher.
- `GadgetbridgeBridge`: when the LocalWatch screen opens it reads the last 30 days that
  Gadgetbridge synced from the watch and writes them into the encrypted LocalWatch database -
  steps and distance (daily totals), heart rate, resting heart rate, SpO2, stress and sleep
  stages (from Gadgetbridge sleep sessions).
- Refresh on `ON_RESUME`: returning to LocalWatch after a Gadgetbridge sync updates the data
  and shows a notice with how many samples were imported.
- CI workflow for the branch: core tests (Linux/Windows), mainline debug APK build, merged
  manifest privacy gate (no `android.permission.INTERNET`, no `AD_ID`, upstream-only permission
  allowlist), APK artifact `localwatch-sync-debug-apk`.

## [0.3.0] - 2026-12-31

Self-contained offline HTML report, on-device.

### Added

- Core `report/ReportBuilder.kt`: builds a single static HTML report in Italian from the
  analytics summary and correlations - KPI cards, inline SVG bar/line charts, sleep stage split,
  workouts table, correlations table, data coverage table. No `<script>`, no `src=`/`href=`, no
  external URLs; CSP meta `default-src 'none'; style-src 'unsafe-inline'`; all dynamic strings
  HTML-escaped.
- Android app: **"Esporta report HTML"** button (system document picker) and
  `LocalWatchViewModel.exportReport(...)`; the notice reminds the user that the report is in
  clear text.
- Tests: `ReportBuilderTest` (offline/no-script/no-URL assertions, escaping of untrusted
  imported strings, empty state). Core test count: 34.

## [0.2.0] - 2026-12-31

First Android app slice (standalone, without Bluetooth sync yet).

### Added

- `app/` Android module (Kotlin, Jetpack Compose, Material 3, minSdk 26, targetSdk 37):
  - dashboard in Italian with summary cards, mini bar charts for steps/sleep/heart rate, sleep
    stage split, top correlations, workout list and data coverage;
  - import of an unzipped Huawei Health export folder and of CSV files through the Storage
    Access Framework (no storage permission);
  - `.lwb` encrypted backup export/restore via the system document picker with password dialog.
- `SqlCipherHealthStore`: SQLCipher for Android 4.22.0 database implementing `HealthStore`.
- `DbKeyManager`: random 256-bit database key wrapped by a non-exportable Android Keystore key.
- Privacy in the manifest: no permissions at all (no `INTERNET`), `allowBackup=false`,
  `dataExtractionRules` and `fullBackupContent` excluding cloud backup and device transfer.
- `scripts/check_merged_manifest.py`: CI privacy gate on the merged manifest (forbids network,
  ads, location, storage and unexpected third-party permissions; requires backups disabled).
- CI job `android`: builds core + debug APK + lint, runs the manifest gate, uploads the
  `localwatch-debug-apk` artifact.
- Core: `HuaweiExportImporter.importDocuments(...)` to import Huawei JSON documents already
  read (used by the app's SAF folder picker), with tests.

## [0.1.0] - 2026-12-31

First public release: dependency-free Kotlin/JVM `core` library for local health data handling.

### Added

- Canonical metric registry (17 imported metrics + 2 derived) with units and aggregation rules.
- Canonical data model: metric samples, sleep stage sessions, workouts, `ImportResult`.
- `HealthStore` storage contract and `InMemoryHealthStore` with idempotent upserts.
- Timestamp utilities: normalization to local `YYYY-MM-DDTHH:MM:SS`, epoch seconds/milliseconds
  conversion with pinned UTC offset.
- Generic CSV importer (`metric,ts,value[,unit]`) with per-row validation and warnings.
- Huawei Health official export importer (best-effort, community-reverse-engineered JSON:
  heart rate, resting heart rate, stress, SpO2, water, sleep stages, workouts), recursive folder
  scan, sleep span de-duplication, warnings for unrecognised keys.
- Analytics: daily aggregation (sum for additive metrics, mean for gauges), sleep nights
  across midnight with stage breakdown and efficiency, derived daily sleep/workout metrics,
  Pearson correlations with minimum common days.
- Backup: `localwatch-backup` v1 logical JSON snapshot (`BackupCodec`) and `.lwb` encryption
  using PBKDF2-HMAC-SHA256 (600 000 iterations) + AES-256-GCM with authenticated header
  (`BackupCrypto`), implemented with platform `javax.crypto` only.
- Minimal strict JSON parser/writer (`MiniJson`) with depth limits.
- Tests: 30 JUnit 6 tests covering importers, analytics, backup crypto, tamper detection and the
  privacy gate that forbids network APIs in core sources.
- CI workflow running core tests on Linux and Windows with Java 21.
- Documentation: README (EN/IT), privacy and threat model, architecture, Android app design,
  `.lwb` format spec, data sources, Phase 0 real-device validation protocol, roadmap,
  contributing, security policy.
