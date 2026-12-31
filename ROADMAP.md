# Roadmap

The PC is used only for building and testing; the product is the Android app.

## v0.1.0 - Core library (done, 31 December 2026)

- Canonical metric registry, timestamps, `HealthStore` contract + in-memory store.
- Importers: official Huawei Health export (JSON, best-effort, warnings for unknown keys),
  generic CSV.
- Analytics: daily aggregation (sum/mean), sleep nights across midnight, derived workout
  metrics, Pearson correlations.
- Backup: versioned logical snapshot (`BackupCodec`) + `.lwb` encryption with AES-256-GCM and
  PBKDF2-HMAC-SHA256 600k iterations (`BackupCrypto`), zero runtime dependencies.
- Tests: JUnit + privacy gate. CI on Linux and Windows (Java 21).

## v0.2.0 - First Android app slice, standalone (done, 31 December 2026)

Works without Bluetooth sync: useful as a local, encrypted viewer/backup tool while the
Gadgetbridge integration is validated.

- `app/` module (Kotlin, Jetpack Compose, Material 3):
  - dashboard with cards (days, steps, sleep, resting HR, SpO2, workouts), mini bar charts for
    steps / sleep / heart rate, sleep stage split, correlations, workout list, data coverage;
  - import of an unzipped Huawei export folder (`ACTION_OPEN_DOCUMENT_TREE`) and CSV
    (`ACTION_OPEN_DOCUMENT`) through the Storage Access Framework;
  - `.lwb` encrypted backup export and restore (`ACTION_CREATE_DOCUMENT` / `ACTION_OPEN_DOCUMENT`)
    with password dialog, same format as the core;
  - SQLCipher 4.22.0 database implementing `HealthStore`; 256-bit key wrapped by a
    non-exportable Android Keystore key.
- Privacy enforced in CI: **no permissions at all** in the manifest (no `INTERNET`),
  `allowBackup=false` + data extraction rules, merged-manifest gate
  (`scripts/check_merged_manifest.py`), lint, debug APK artifact.
- Local verification: `:core:test`, `:app:assembleDebug`, `:app:lintDebug` and the manifest gate
  passed; CI builds the APK on `ubuntu-latest`.

Not in v0.2.0: Bluetooth sync, offline HTML report, Vico charts, signed release APK, F-Droid.

## v0.3.0 - Offline HTML report (done, 31 December 2026)

- Core `report/ReportBuilder.kt`: single static HTML report in Italian (KPI cards, inline SVG
  charts, sleep stages, workouts, correlations, coverage) with CSP `default-src 'none'`,
  no scripts, no external URLs, full HTML escaping. Tested (34 core tests).
- App: "Esporta report HTML" via the system document picker.

## Phase 0 - Real-device validation gate (needs a physical Watch 4 Pro)

Protocol in [docs/phase-0-validation.md](docs/phase-0-validation.md).

- Request the official Huawei export (rescue history before unpairing).
- Install Gadgetbridge upstream, pair the Watch 4 Pro, sync for 30 days.
- Pass: ≥95% of days with steps + heart rate + sleep synced, reliable reconnect.
- Fail: stop the fork plan and keep the companion/import approach.

## Phase 1 - Android downstream bootstrap (Bluetooth sync) - first version on branch `gadgetbridge` (v0.4.0)

Done: Gadgetbridge 2026.12.0 tree merged under LocalWatch (core + Compose UI as second
launcher), `GadgetbridgeBridge` feeding the encrypted LocalWatch store from Gadgetbridge's
on-device data (steps, distance, heart rate, resting HR, SpO2, stress, sleep stages), CI build
of the mainline debug APK with merged-manifest privacy gate.

Next: verify pairing and sync on a real Huawei Watch 4 Pro, bridge workouts, consider wiring
the LocalWatch dashboard into Gadgetbridge's navigation.

Original plan:


- Add the Gadgetbridge sync engine as the base of the app (downstream repository/merge, tracked
  upstream remote, isolated LocalWatch package), reusing `:core` unchanged.
- Add `BLUETOOTH_CONNECT` / `BLUETOOTH_SCAN` to the permission allowlist of the manifest gate
  (still no `INTERNET`, no location).
- Sync-triggered refresh of the analytics from Gadgetbridge data.
- Deliverable: installable APK that pairs with the Watch 4 Pro directly, plus the gates.

## v0.4 - App polish

- Vico charts for trends (tap/detail); English + Italian UI; accessibility.
- Signed release APK, reproducible build notes, F-Droid metadata.
- Report sharing via Android share sheet.

## v0.5 - More sources

- Health Connect reader (Wear OS, Garmin, Samsung, ... local sync to Health Connect).
- Gadgetbridge database / auto-export adapter (fallback and non-Huawei devices).
- FIT, GPX/TCX (workouts), Apple Health export (XML) as community adapters.
- More Huawei keys and metrics as the community shares synthetic samples.

## Explicitly not in scope

- Desktop application (PC only for tests/CI).
- Accounts, cloud sync, telemetry, crash reporting.
- Vendor cloud APIs (Huawei Health Kit) - they send health data to Huawei servers.

## Stop / pivot criteria

- Phase 0 fails on real hardware → companion approach instead of the fork (the standalone app
  already covers import, analysis and encrypted backup).
- Backup `.lwb` fails any of: lost phone restore, corrupted file, wrong password (must fail
  closed) → fix before any release.
- Gadgetbridge or another local project ships the same encrypted portable backup + offline
  report → contribute there instead of duplicating.
- Fewer than 100 active users after 6 months and no external contributor → reassess and
  contribute to Gadgetbridge/OpenVitals rather than maintaining a fork.
