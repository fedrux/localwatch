# Contributing to LocalWatch

Thanks for helping make health data local! Please read the privacy rules first - they are not
negotiable.

## Ground rules

1. **No network code.** The core must never import or reference networking APIs. The
   `PrivacyGateTest` enforces this and CI runs it. Do not add runtime dependencies to `:core`
   without a strong, documented reason (currently: none beyond the Kotlin standard library).
2. **No real health data.** Never commit or attach real exports, real backups, screenshots with
   real values or personal identifiers. Use **synthetic fixtures** only. For Huawei format
   questions, describe the structure with fake numbers.
3. **License.** By contributing you agree that your contribution is licensed under
   AGPL-3.0-or-later (inbound = outbound). Only contribute code you wrote or code whose licence
   is compatible (AGPL-3.0-or-later, or permissive code that can be combined with AGPL; note
   that Gadgetbridge is AGPL-3.0-or-later too).
4. **Not medical advice.** Never add diagnostic claims or features that present correlations as
   causes. Keep the wellness disclaimer visible.
5. **Keep changes focused.** Small pull requests with tests are reviewed faster.

## Development setup

Requirements: JDK 21. No Android SDK is needed for the core. The Android app additionally needs
the Android SDK with platform `android-37.2` and build-tools `37.0.0` (Android Studio or
command-line tools) and the `ANDROID_HOME` environment variable.

```bash
./gradlew :core:test                              # Linux / macOS, no Android SDK needed
./gradlew :app:assembleDebug                      # debug APK
./gradlew :app:lintDebug
python3 scripts/check_merged_manifest.py          # privacy gate on the merged manifest
gradlew.bat :core:test                            # Windows
```

The Gradle wrapper downloads Gradle 9.9.4. Tests run on JUnit 6 (Jupiter). CI also runs the
same steps on Linux and Windows.

## Project layout

See [ARCHITECTURE.md](ARCHITECTURE.md). In short:

- `core/` - pure Kotlin/JVM library: metrics, importers, analytics, backup.
- `docs/` - specifications; update them when behaviour changes (especially
  `docs/backup-format.md` and `docs/data-sources.md`).

## How to add an importer or a metric

1. **Metric**: add a `MetricSpec` to `Metrics.imported` (name, canonical unit, label,
   aggregation). Update `ARCHITECTURE.md` and `docs/data-sources.md`.
2. **Importer**: add a file under `core/src/main/kotlin/org/localwatch/core/importer/`. Never
   abort on one bad row: increment `result.skipped` and call `result.warn(...)`. Structural
   problems throw `IllegalArgumentException`. Imports must be **idempotent** through the store's
   upsert keys.
3. **Huawei keys**: add the key mapping and a synthetic fixture in
   `HuaweiExportImporterTest`. Unknown keys must keep being reported in warnings.
4. **Tests**: JUnit 6, synthetic data only, no network, deterministic (pin `tzOffsetMinutes`).

## How to add a backup field

The `.lwb` payload is versioned (`BackupCodec.FORMAT_VERSION`). Additive optional fields can be
introduced in v1 only if old readers ignore them safely and new readers tolerate missing fields.
Breaking changes require a new format version and a migration note in `docs/backup-format.md`,
plus tests for: round trip, wrong password, corrupted/truncated file, merge idempotency.

## Commit and PR style

- Imperative, concise commit subjects (e.g. `Add resting heart rate mapping for Huawei key X`).
- One logical change per PR; describe what and why, and list the tests you ran.
- CI must be green: core tests on Linux and Windows incl. the privacy gate.

## Reporting device findings

If you own a Huawei/Honor (or other) watch and want to help the direct-sync milestone, see
[docs/phase-0-validation.md](docs/phase-0-validation.md). Report Y/N results and firmware
versions only - no health values.

## Code of conduct

Be respectful, assume good faith, no harassment. Privacy of contributors and users comes first:
do not ask for personal health data.
