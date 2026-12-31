# Phase 0 - real-device validation gate (Huawei Watch 4 Pro)

Before investing in the Android UI on top of Gadgetbridge, we must prove that the upstream
Gadgetbridge sync is reliable enough on a **real Huawei Watch 4 Pro**. This is the stop/go gate
for the downstream-fork plan (option A). If it fails, fall back to the companion approach
(option B) or contribute fixes upstream instead of forking.

## Success criteria

- **≥95% of days over 30 days** with steps, heart rate and sleep (at least start/end) synced.
- No permanent loss after a phone reboot or a watch disconnect; reconnect works reliably.
- Battery impact acceptable for daily use.
- At least one workout with heart rate synced correctly.

Record results in a simple table (date, steps Y/N, heart rate Y/N, sleep Y/N, workout Y/N,
notes) or as a GitHub issue using the "device report" template (no real health values - just
Y/N and firmware version).

## Procedure

### 0. Rescue your history first (one-time, before unpairing)

1. Request your official Huawei Health export (HUAWEI ID -> Privacy centre -> Request your data)
   and keep the ZIP. LocalWatch can already import it (`HuaweiExportImporter`).
2. Note your watch firmware: Settings -> About on the watch. Sleep stages (TruSleep) are
   reported to need HarmonyOS 5 or newer; record your version.
3. Optional: keep Huawei Health installed; you can always go back, but re-pairing may reset the
   watch. Do not unpair until the export download works.

### 1. Install Gadgetbridge upstream

1. Install the latest Gadgetbridge release (2026.12.0 or newer) from the official site
   (gadgetbridge.org) or F-Droid. Verify the package signature/source.
2. Unpair the watch from Huawei Health and from Android Bluetooth settings (forget device).
3. In Gadgetbridge: add device -> pair the watch. Follow the upstream pairing guidance for
   Huawei/Honor (some models require a factory reset of the watch; the watch keeps its own
   local history for days/weeks).
4. Grant the permissions Gadgetbridge asks for (Bluetooth, notifications). Do **not** install
   the optional Internet Helper.
5. Enable heart rate / SpO2 "force" options if present for Huawei devices, and make sure the
   watch has continuous HR and sleep monitoring (TruSleep) enabled.
6. Sync once and confirm data appears in Gadgetbridge (activity, heart rate, sleep, SpO2,
   stress).

### 2. Daily use for 30 days

- Use the watch normally; open Gadgetbridge at least once a day (or enable auto-export) to sync.
- Each day note whether steps, heart rate and sleep synced; note any disconnect pattern.
- Once, reboot the phone and check reconnection.
- Once, record a workout and check its heart rate syncs.
- Once, export Gadgetbridge's database (Data management -> Export zip) and keep it as a
  fallback dataset.

### 3. Decision

| Result | Decision |
|---|---|
| Pass (≥95% days, no permanent loss) | **GO** to Phase 1: bootstrap the downstream fork and add `:core` + CI privacy gates. |
| Partial (e.g. HR fine, sleep missing, or <95%) | Investigate upstream issues/PRs first; if a fix is small, contribute it upstream. Otherwise start Phase 1 with the metrics that work and keep the companion fallback. |
| Fail (unreliable sync, data loss, unusable battery) | **STOP the fork.** Switch to the companion approach: Gadgetbridge syncs and auto-exports; LocalWatch imports its data (or Health Connect export) for analysis, `.lwb` backup and offline report. |

## What this repository can already do for the gate

- Parse the official Huawei export and CSV into the canonical model (done, tested).
- Produce `.lwb` encrypted backups of whatever data is imported (done, tested).
- The offline HTML report and Android UI are not built yet; they follow only after the gate.
