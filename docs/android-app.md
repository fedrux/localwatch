# Android app design (next milestone)

Goal: a single Android app that pairs **directly** with the watch over Bluetooth, syncs health
data automatically, stores it encrypted on the phone, analyses it on-device and offers encrypted
portable backups - with no `INTERNET` permission and no vendor app in the loop.

## Implemented on branch `gadgetbridge`: integrated app (v0.4.0)

The branch `gadgetbridge` is the downstream integration described below, in a first working
form:

- tree = upstream Gadgetbridge `2026.12.0` + `:core` + `org.localwatch.app` (Compose UI, same
  files as the standalone app); the app is named **LocalWatch** with its own applicationId
  `org.localwatch.app` and a **single launcher icon**. The embedded Gadgetbridge device/sync
  screen is opened from the LocalWatch button "Orologio e sincronizzazione";
- `org.localwatch.app.bridge.GadgetbridgeBridge` reads Gadgetbridge's on-device database
  (through its `SampleProvider`s, `DailyTotals` and `SleepSessionProvider`) for the last 30
  days and copies steps, distance, heart rate, resting heart rate, SpO2, stress and sleep
  stages into the encrypted LocalWatch store. It runs when the LocalWatch screen resumes;
- the privacy gate (`scripts/check_merged_manifest.py`) inspects the **merged** mainline
  manifest: `android.permission.INTERNET` is removed by upstream and forbidden by the gate,
  `AD_ID` is forbidden, sensitive upstream permissions not needed for watch sync/health
  analysis (SMS, call log, phone state, calls, contacts, calendar, location, camera, overlays,
  media content control) are stripped with `tools:node="remove"` and forbidden, and every
  remaining permission must be in the reduced allowlist;
- known gap for the next iteration: workouts are not bridged yet, and the Watch 4 Pro pairing /
  sync has not been verified on physical hardware yet.

## Implemented in v0.3.0 (branch `main`): standalone slice

`app/` in this repository already ships the LocalWatch data and UI layer **without Bluetooth
sync**: Jetpack Compose dashboard, SAF import of the Huawei export folder / CSV, SQLCipher
database with a Keystore-wrapped key, `.lwb` encrypted backup/restore, offline HTML report
export (no scripts, CSP `default-src 'none'`), no permissions at all (see the root README and
CHANGELOG). It is built and checked by CI (assemble + lint + merged manifest gate).

This slice is the "LocalWatch layer" that the downstream integration below will reuse as-is:
the only missing piece for direct watch sync is the Gadgetbridge sync engine feeding the same
`HealthStore`. If Phase 0 fails, this standalone app remains the companion/import tool.

The rest of this document describes the **downstream integration design**, not yet shipped.

## Why a downstream of Gadgetbridge

The Bluetooth protocol of Huawei/Honor watches is undocumented. Gadgetbridge (AGPL-3.0-or-later,
Java + Kotlin, Android) already implements it, including the Huawei Watch 4 Pro:

- Watch 4 Pro support exists since 2024 (PR #3754, Gadgetbridge 0.81.0); the project lists the
  model as "mostly supported / experimental".
- Health data sync was reworked via a second RFCOMM channel in PR #6448 (merged August 2026,
  included in Gadgetbridge 0.93.0), which explicitly mentions the Watch 4 Pro. Latest release
  checked for this design: 2026.12.0 (25 December 2026).
- Heart rate, SpO2, stress, sleep and workouts depend on device/firmware capabilities; sleep
  stages (TruSleep) need the watch firmware to provide them. HR/SpO2 "force" flags exist.
- Mainline **already ships without the `INTERNET` permission** (`BuildConfig.INTERNET_ACCESS=false`);
  optional internet features are provided by a separate helper app via AIDL. Only the BangleJS
  flavour adds `INTERNET`.
- The Huawei subsystem is large (~398 files) and coupled to Gadgetbridge app classes
  (`HuaweiSupportProvider`, `GBApplication`, `GBDevice`, DAOs). Extracting it into a standalone
  library is high-risk; a **downstream fork with isolated LocalWatch modules** is the pragmatic
  route.

Alternatives considered:

| Option | Verdict |
|---|---|
| **A. Downstream of Gadgetbridge + isolated LocalWatch modules** | **Chosen.** Direct real-time sync, one app, reuses the tested protocol stack. Cost: periodic rebase on an active upstream. |
| B. Companion app: Gadgetbridge syncs, auto-exports its database; LocalWatch imports it and analyses | Fallback if the fork becomes unmaintainable, or if the Phase 0 device test fails. Cost: two apps, setup, export latency. |
| C. Extract the Huawei protocol into an own library | Only with a dedicated protocol team; high effort and maintenance. |
| D. Write the protocol from scratch | Rejected. |

## Architecture inside the fork

```
localwatch/ (downstream repository)
├── app/                      Gadgetbridge app (upstream) + LocalWatch integration
│   └── src/main/java/.../localwatch/     our isolated additions only
│       ├── ui/               Compose screens: dashboard, trends, sleep, workouts, backup
│       ├── data/             Room 3 + SQLCipher database implementing :core HealthStore
│       ├── backup/           SAF export/import of .lwb, password dialogs
│       ├── report/           offline HTML report generator (Kotlin port of the core analytics)
│       └── sync/             hooks into Gadgetbridge sync events to refresh analytics
├── core/                     this repository's pure Kotlin/JVM module (no Android deps)
├── docs/                     specs and validation docs
└── .github/workflows/        core tests + Android build + manifest privacy gate
```

Rules to keep rebases manageable:

- LocalWatch code lives in its **own package** (`.../localwatch/`) and its own Gradle module where
  possible; changes to upstream files are minimal and documented in `docs/upstream-changes.md`.
- Upstream is tracked via a git remote; LocalWatch changes are kept as a small, linear set of
  commits on top of upstream release tags.
- Bug fixes for the Watch 4 Pro protocol are contributed **upstream** to Gadgetbridge first.

## Technology choices

Versions verified against Maven metadata on 31 December 2026.

| Concern | Choice | Notes |
|---|---|---|
| Language / UI | Kotlin 2.5.0, Jetpack Compose, Material 3 | Compose BOM 2026.12.00; AGP 9.5.x; Gradle 9.9.x; JDK 21; compileSdk 37 |
| Local database (upstream app) | Gadgetbridge's existing Room/SQLite | untouched |
| LocalWatch analytics storage | **Room 3.0.3** + **SQLCipher for Android 4.22.0** (BSD) | SQLCipher 4.22.0 supports Room 3 via `SQLCipherDriver`; do not use the 5.0.0 release candidate. Bug fixes for WAL/blocking reads are in ≥4.21.0 |
| DB key management | Random 256-bit DB key, wrapped by a non-exportable **Android Keystore** AES-GCM key, only the wrapped blob is stored | SQLCipher does not use the Keystore key directly; the key lives in RAM while the DB is open. Losing the Keystore (factory reset/uninstall) makes the local DB unrecoverable - by design, backups are the recovery path |
| Backup crypto | `javax.crypto`: AES-256-GCM + PBKDF2-HMAC-SHA256 | Same implementation as `core/`; zero extra dependencies. Tink is not needed since it has no password KDF |
| Charts | **Vico 3.4.0** (Apache-2.0, Compose) | Alternative: MPAndroidChart 4.0.1 (Apache-2.0, JitPack) |
| File import/export | Storage Access Framework (`ACTION_OPEN_DOCUMENT`, `ACTION_CREATE_DOCUMENT`) | No storage permission, no network permission. The user may choose a Google Drive folder: Drive's app uploads the already-encrypted `.lwb` |
| HTML report | Static HTML + inline SVG, no `<script>`, CSP `default-src 'none'; style-src 'unsafe-inline'` | Generated on-device; shared via SAF or Android share sheet as a plain file |

## Implemented `:core` reuse

`core` already provides: metric registry, importers (Huawei export, CSV), analytics (daily
aggregation, sleep nights, correlations), `HealthStore` contract, `.lwb` JSON payload and crypto.
The app adds an Android `HealthStore` implementation backed by Room 3 + SQLCipher, and an
importer registry that also understands Gadgetbridge data (via `Health Connect` or its database,
to be defined during Phase 2).

## Privacy requirements (enforced in CI)

- No `INTERNET` permission and no `AD_ID` in the **merged** manifest. CI fails otherwise
  (`processDebugMainManifest` + script check).
- No advertising/analytics SDKs.
- `android:allowBackup="false"`, `android:dataExtractionRules` excluding `cloud-backup` and
  `device-transfer`, `android:fullBackupContent` for Android < 12.
- Permissions limited to Bluetooth (and optionally notifications).
- No network-capable APIs in the LocalWatch packages (same AST/regex gate as the core).
- `PRIVACY.md` kept in sync with what the app actually does.

## Phases

**Phase 0 - real-device gate (before investing in UI)** - see
[docs/phase-0-validation.md](phase-0-validation.md). Protocol: Huawei Watch 4 Pro + Android
phone, watch unpaired from Huawei Health after an official export, paired with Gadgetbridge.
Pass criterion: ≥95% of days over 30 days with steps, heart rate and sleep synced.

**Phase 1 - bootstrap downstream**: fork Gadgetbridge as a git remote; add `:core` module to the
build; wire CI (core tests on Linux/Windows, Android assemble + lint); merged-manifest gate.
Deliverable: installable APK equal to upstream plus the privacy gate.

**Phase 2 - data layer and import**: Room 3 + SQLCipher store implementing `HealthStore`;
SAF import of the Huawei export and CSV; sync-triggered analytics refresh; local `.lwb`
backup/restore with password.

**Phase 3 - app UI**: Compose permission flow for Bluetooth, sync status, dashboard cards
(steps, sleep, resting HR, SpO2, stress, workouts), trend charts with Vico, correlations,
workout list, backup/restore screens.

**Phase 4 - report and polish**: offline HTML report from on-device data; export/share;
accessibility; localisation (English + Italian first); F-Droid metadata.

## Known risks and open questions

- **Watch 4 Pro experimental support**: some metrics may be missing depending on firmware
  (e.g. sleep stages via TruSleep). The Phase 0 test measures this before UI work.
- **Upstream rebases**: Gadgetbridge is very active. Mitigation: isolated package, documented
  upstream diffs, contribute fixes upstream.
- **Unpairing from Huawei Health**: one watch can be connected to one phone/app at a time.
  Existing cloud history is preserved only via the official export; after pairing with the app,
  new readings no longer reach Huawei. Users must be told clearly during onboarding.
- **SQLCipher and Keystore edge cases** (device lock changes, StrongBox quirks): start without
  `setUserAuthenticationRequired`; document backup-first onboarding.
- **Trademark**: "Huawei" and "Gadgetbridge" are used only descriptively; no logos, no
  endorsement claims.
- **Licence**: AGPL-3.0-or-later; the fork's source is published, including our modifications.
