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
- Tests: 30 JUnit tests including the privacy gate. CI on Linux and Windows (Java 21).

## Phase 0 - Real-device validation gate (next; needs a physical Watch 4 Pro)

Protocol in [docs/phase-0-validation.md](docs/phase-0-validation.md).

- Request the official Huawei export (rescue history before unpairing).
- Install Gadgetbridge upstream, pair the Watch 4 Pro, sync for 30 days.
- Pass: ≥95% of days with steps + heart rate + sleep synced, reliable reconnect.
- Fail: stop the fork plan and switch to the companion approach.

## Phase 1 - Android downstream bootstrap

- Create the downstream fork of Gadgetbridge (tracked upstream remote, isolated LocalWatch
  package), add `:core` to its Gradle build.
- CI: Android assemble + lint, merged-manifest privacy gate (no `INTERNET`, no `AD_ID`),
  core tests.
- Deliverable: installable APK functionally identical to upstream plus the gates.

## v0.2 - Android app: local data and backups

- Room 3.0.3 + SQLCipher 4.22.0 `HealthStore` implementation; DB key wrapped by Android Keystore.
- SAF import of Huawei export and CSV; sync-triggered refresh of analytics from Gadgetbridge data.
- `.lwb` backup/restore UI with password prompt; export to any document provider (e.g. Drive).
- `allowBackup=false` + data extraction rules.

## v0.3 - Android app: dashboard and reports

- Compose dashboard with Vico charts: steps, sleep, resting HR, SpO2, stress, workouts.
- Trend views, sleep stage breakdown, correlations view with "association is not causation" note.
- On-device offline HTML report (no scripts, CSP `default-src 'none'`) and share/export.
- English + Italian UI.

## v0.4 - More sources

- Health Connect reader (Wear OS, Garmin, Samsung, ... local sync to Health Connect).
- Gadgetbridge database / auto-export adapter (fallback and non-Huawei devices).
- FIT, GPX/TCX (workouts), Apple Health export (XML) as community adapters.
- More Huawei keys and metrics as the community shares synthetic samples.
- F-Droid listing.

## Explicitly not in scope

- Desktop application (PC only for tests/CI).
- Accounts, cloud sync, telemetry, crash reporting.
- Vendor cloud APIs (Huawei Health Kit) - they send health data to Huawei servers.

## Stop / pivot criteria

- Phase 0 fails on real hardware → companion approach instead of the fork.
- Backup `.lwb` fails any of: lost phone restore, corrupted file, wrong password (must fail
  closed) → fix before any release.
- Gadgetbridge or another local project ships the same encrypted portable backup + offline
  report → contribute there instead of duplicating.
- Fewer than 100 active users after 6 months and no external contributor → reassess and
  contribute to Gadgetbridge/OpenVitals rather than maintaining a fork.
