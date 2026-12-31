# Architecture

## Overview

LocalWatch is split into a pure Kotlin/JVM **core** (`core/`, ready) and an **Android app**
(`app/`, v0.2.0 standalone slice ready; direct Bluetooth sync is the next milestone, see
[docs/android-app.md](docs/android-app.md)). The core holds all domain logic and has no runtime
dependencies, so it can be tested on a PC without an emulator or a device.

```
               ┌──────────────── Android app (v0.2.0: without Bluetooth yet) ────────────────┐
               │                                                                                 │
               │  SAF import (Huawei export folder / CSV) ─► :core importers ─┐                 │
               │                                                              ▼                 │
               │  SQLCipher database (HealthStore impl) ◄────────────── HealthStore             │
               │           ▲                                   │                                 │
               │           │                                   ▼                                 │
               │  Android Keystore key             Compose UI (cards, mini charts,               │
               │  (wraps DB key)                    correlations) ◄── :core analytics            │
               │                                                              │                 │
               │  SAF backup/restore ◄─ .lwb = :core BackupCrypto (AES-256-GCM + PBKDF2)       │
               │  SAF report export     ◄─ HTML statico = :core ReportBuilder (CSP, no script) │
               └─────────────────────────────────────────────────────────────────────────────────┘
                        ▲
                        │ next milestone (Phase 0/1): Gadgetbridge sync engine downstream feeds
                        │ the same HealthStore directly from the watch over Bluetooth
```

The PC is used only to build and test (`./gradlew :core:test :app:assembleDebug`, CI). There is
no desktop app.

### Android app module (`app/`)

| File | Responsibility |
|---|---|
| `MainActivity.kt` | Compose entry point, ViewModel wiring. |
| `LocalWatchViewModel.kt` | StateFlow UI state, import / backup / report operations on a single-thread IO dispatcher, SAF document reading, password zeroing. |
| `data/SqlCipherHealthStore.kt` | SQLCipher 4.22.0 database implementing `HealthStore` (same tables/upsert keys as the canonical schema). |
| `data/DbKeyManager.kt` | Random 256-bit DB key wrapped (AES-256-GCM) by a non-exportable Android Keystore key. |
| `ui/LocalWatchApp.kt` | Material 3 UI in Italian: action buttons, notice cards, dashboard cards, mini bar charts, sleep stages, correlations, workouts, coverage, password dialog. |

Manifest: no `<uses-permission>` entries; `allowBackup=false`; `dataExtractionRules` and
`fullBackupContent` exclude cloud backup and device transfer. CI gate:
`scripts/check_merged_manifest.py` on the merged manifest.

## Core module (`core/`)

Package `org.localwatch.core`:

| File | Responsibility |
|---|---|
| `Metrics.kt` | Canonical metric registry: name, unit, label, daily aggregation (`SUM` or `MEAN`). Unknown metrics are rejected. |
| `Model.kt` | `MetricSample`, `SleepSession`/`SleepStage`, `Workout`, `ImportResult` (counters + capped warnings). |
| `HealthStore.kt` | Storage contract (`upsertMetric/upsertSleep/upsertWorkout`, list methods) and `InMemoryHealthStore` for tests. Upserts are idempotent. |
| `TimeUtil.kt` | Normalizes timestamps to `YYYY-MM-DDTHH:MM:SS` and converts Huawei epoch seconds/milliseconds to local wall-clock time. |
| `importer/CsvImporter.kt` | Generic `metric,ts,value[,unit]` CSV importer with per-row validation and warnings. |
| `importer/HuaweiExportImporter.kt` | Best-effort reader for the official Huawei Health export (JSON files). |
| `analytics/Analytics.kt` | Daily aggregation, sleep nights, summary, Pearson correlations. |
| `backup/MiniJson.kt` | Strict, depth-limited JSON parser/writer (no third-party JSON dependency). |
| `backup/BackupCodec.kt` | Versioned logical snapshot `localwatch-backup` v1 (export/import JSON). |
| `backup/BackupCrypto.kt` | `.lwb` encryption: PBKDF2-HMAC-SHA256 + AES-256-GCM via `javax.crypto`. |
| `report/ReportBuilder.kt` | Self-contained offline HTML report (Italian): KPI cards, inline SVG charts, sleep stages, workouts, correlations, coverage; CSP `default-src 'none'`, no scripts/external URLs, HTML escaping. |

### Canonical data model

- **Metric sample**: `(source, metric, ts, value, unit)`, unique on `(source, metric, ts)`.
- **Sleep session**: `(source, startTs, endTs, stage)` with stage in `awake | rem | light | deep | unknown`,
  unique on `(source, startTs, endTs, stage)`.
- **Workout**: `(source, sport, startTs)` unique, with optional external id, end, duration,
  distance, calories, average/max heart rate and steps.

All timestamps are **local wall-clock time** (`YYYY-MM-DDTHH:MM:SS`, no offset suffix). The
watch data is interpreted in the owner's local time; naive inputs are kept as-is and
timezone-aware inputs are converted to the system local timezone. For Huawei epoch values the
UTC offset can be pinned explicitly (`tzOffsetMinutes`, e.g. `60` for CET).

Metrics recognised today (unit; aggregation): heart_rate (bpm; mean), resting_heart_rate (bpm;
mean), hrv_ms (ms; mean), spo2 (%; mean), stress (score; mean), respiratory_rate (breaths/min;
mean), steps (steps; sum), calories (kcal; sum), distance_m (m; sum), active_minutes (min; sum),
water_ml (ml; sum), sleep_minutes (min; sum), weight_kg (kg; mean), body_fat_pct (%; mean),
vo2max (mL/kg/min; mean), blood_pressure_systolic / diastolic (mmHg; mean). Derived: 
workout_minutes (min; sum), workout_count (count; sum).

### Importers

- Importers never abort on a single bad row: they skip it, increment `skipped` and append a
  warning (capped at 20 entries). Structural errors (missing CSV columns, non-directory export
  path) throw `IllegalArgumentException`.
- `HuaweiExportImporter` walks the export directory recursively for `*.json`, reads "Health
  detail" records (`samplePoints` with `key`, `value`, `startTime`, `endTime`) and "Motion path
  detail" activity records. Sleep spans duplicated across files are de-duplicated. Unrecognised
  keys are reported in warnings so contributors can extend the mapping. XLSX files are ignored.
- Re-importing the same export is idempotent thanks to the store's upsert keys.

### Analytics rules

- **Daily series**: samples are grouped by the first 10 characters of `ts` (local date).
  Additive metrics are summed, gauge metrics are averaged; `count`, `min`, `max` always reflect
  raw samples.
- **Sleep nights**: stage sessions of the same source that follow each other within 120 minutes
  are clustered into one night even across midnight; the night is keyed by the date the first
  session started. `asleepMin = light + deep + rem`, `inBedMin = asleep + awake + unknown`,
  `efficiency = asleep / inBed`. If no explicit `sleep_minutes` samples exist, daily
  `sleep_minutes` is derived from the nights.
- **Workouts**: listed newest first; daily `workout_minutes` and `workout_count` are derived.
- **Correlations**: Pearson r between every pair of daily series with at least 5 common days,
  sorted by `|r|` descending. Association only, never causal or medical claims.

### Backup layer

`BackupCodec` exports a logical JSON snapshot (see [docs/backup-format.md](docs/backup-format.md));
`BackupCrypto` encrypts those bytes into a `.lwb` file. Both are platform-independent Kotlin/JVM
and are reused unchanged by the Android app.

## Privacy gate

`core/src/test/kotlin/org/localwatch/core/PrivacyGateTest.kt` scans all core sources and fails
the build if they import or reference network-capable APIs (`java.net.*`, `javax.net.*`,
`okhttp`, `retrofit`, ...). Additional gates for the Android app (merged manifest without
`INTERNET`/`AD_ID`, no analytics SDKs, `allowBackup=false`) are specified in
[docs/android-app.md](docs/android-app.md) and will be added to CI with the app module.

## Build and tooling

- Kotlin 2.5.0, JVM toolchain 21, Gradle 9.9.4 (wrapper committed), JUnit 6.1.3 (tests only).
- Android app: AGP 9.5.3 with built-in Kotlin, `compileSdk = 37` + `compileSdkMinor = 2`
  (platform android-37.2), Compose BOM 2026.12.00, Material 3, SQLCipher for Android 4.22.0,
  AndroidX DocumentFile, coroutines; minSdk 26, targetSdk 37. Room 3 and Vico are candidates
  for later milestones but are not dependencies today.
- CI: GitHub Actions. Job `core`: `:core:test` on `ubuntu-latest` and `windows-latest`.
  Job `android`: `:core:test :app:assembleDebug :app:lintDebug`, merged-manifest privacy gate,
  debug APK artifact (ubuntu-latest).
