# Changelog

All notable changes to this project are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and the project uses
[Semantic Versioning](https://semver.org/).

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
