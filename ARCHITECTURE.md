# Architecture

## Overview

LocalWatch is split into a pure Kotlin/JVM **core** (this repository, ready today) and the
**Android app** (next milestone, see [docs/android-app.md](docs/android-app.md)). The core holds
all domain logic and has no runtime dependencies, so it can be tested on a PC without an
emulator or a device.

```
                     ┌────────────────────────── Android app (planned) ──────────────────────────┐
 watch ── Bluetooth ─┤ Gadgetbridge sync engine (downstream, AGPL)                                  │
                     │        │                                                                   │
                     │        ▼                                                                   │
 Huawei export ──────┤ Room + SQLCipher database  ◄── HealthStore impl ──┐                         │
 CSV / other files ──┤ SAF import ─► :core importers ───────────────────┤                         │
                     │                                                     ▼                         │
                     │ Compose UI (Vico charts) ◄── :core analytics ◄── HealthStore             │
                     │        │                                                                   │
                     │        ├──► offline HTML report (no scripts, CSP default-src 'none')      │
                     │        └──► .lwb encrypted backup  ◄── :core backup (AES-256-GCM+PBKDF2)  │
                     └───────────────────────────────────────────────────────────────────────────┘
```

The PC is used only to build and test (`./gradlew :core:test`, CI). There is no desktop app.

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
- CI: GitHub Actions, `:core:test` on `ubuntu-latest` and `windows-latest`.
- Planned Android toolchain (from community research, Dec 2026): AGP 9.5.x, compileSdk 37,
  Room 3.0.x, SQLCipher for Android 4.22.0, Vico 3.4.0 - see [docs/android-app.md](docs/android-app.md).
