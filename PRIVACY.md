# Privacy

LocalWatch exists because health data deserves better than a vendor cloud. This document states
what LocalWatch guarantees, how those guarantees are enforced, and what is outside its control.

## Principles

1. **Local by default, local by construction.** There is no server, no account and no
   telemetry. The app and the core library contain no code that can upload data.
2. **The user is the only one who moves data.** Exports (`.lwb` backups, HTML reports) are
   explicit, user-initiated actions. Backups are encrypted before they leave the app.
3. **Verifiable, not promised.** Every technical claim below maps to code or a test in this
   repository. Anyone can audit it and re-run the checks.
4. **Data minimisation.** Only health metrics needed for the features are stored. No contacts,
   no location history beyond workout metadata, no advertising identifiers, no analytics SDKs.

## Guarantees in this repository (v0.2.0)

| Claim | Enforcement |
|---|---|
| `core` never performs network access | No runtime dependencies besides the Kotlin standard library. `PrivacyGateTest` scans every core source file and fails if network APIs such as `java.net.*`, `javax.net.*`, `okhttp`, `retrofit` appear. |
| Backups are confidential and integrity-protected | `BackupCrypto`: AES-256-GCM (128-bit tag, 96-bit random nonce), key derived with PBKDF2-HMAC-SHA256, 600 000 iterations by default, random 16-byte salt per backup, full header authenticated as AAD. Tampering, truncation and wrong passwords fail closed. |
| Backups are portable and mergeable | `.lwb` payload is a versioned logical JSON snapshot (`BackupCodec`), not raw database pages, so restoring on a new device or merging into an existing database works. |
| No hidden network dependencies | The only test dependency is JUnit; the build uses the Kotlin Gradle plugin. The dependency set is small enough to review. |

## Guarantees in the Android app (`app/`, v0.3.0)

- **No permissions at all in the manifest**: no `INTERNET`, no storage, no location. Android
  denies network sockets to the app at the OS level; file import/export goes through the system
  file picker (Storage Access Framework), which needs no permission.
- **Merged-manifest CI gate**: `scripts/check_merged_manifest.py` inspects the manifest after
  dependency merging and fails on `INTERNET`, `AD_ID`, network state, location, storage, any
  unexpected third-party permission, `allowBackup != false`, or missing extraction rules.
- **No ads or analytics SDKs.**
- **`allowBackup=false`** plus `dataExtractionRules` and `fullBackupContent` excluding
  everything from `cloud-backup` and `device-transfer`.
- **SQLCipher 4.22.0** encryption of the local database; a random 256-bit database key is
  wrapped by a non-exportable Android Keystore key (`DbKeyManager`). The Keystore-wrapped key
  never leaves the device, which is why portable backups are re-encrypted under a user password.
- **Backup/restore through the Storage Access Framework**: the user picks the destination (for
  example a Google Drive folder); the app writes only the already-encrypted `.lwb` file. The
  plaintext JSON exists only in memory.
- **No automatic uploads, no background network work**: there is no network code in the app.
- **Offline HTML report**: built on-device by `ReportBuilder` as a single static file - inline
  CSS and inline SVG charts, no `<script>`, no `src=`/`href=`, no external URLs, CSP meta
  `default-src 'none'; style-src 'unsafe-inline'`, every dynamic string HTML-escaped (tested).
  The user chooses where to save it through the system document picker. **The report is in
  clear text**: treat it like any other health document.

Planned with the Bluetooth sync milestone (see [docs/android-app.md](docs/android-app.md)):
`BLUETOOTH_CONNECT`/`BLUETOOTH_SCAN` permissions (and nothing else) and an updated allowlist in
the manifest gate.

## Threat model

**Protected against**

- Vendor cloud collection of new data: once the watch is paired with the LocalWatch app (and no
  longer with the vendor app), readings stay on the phone.
- Someone reading backups stored in a cloud drive, on a USB stick or in an e-mail: the `.lwb`
  file reveals only its size and roughly when it was created.
- Silent tampering of a backup file: GCM authentication rejects it.
- Accidental inclusion of telemetry: the privacy tests fail the build.
- Casual extraction of the local database: SQLCipher + Keystore (once the app ships).

**Not protected against (be honest with yourself)**

- **A compromised phone**: malware, a rooted device or someone who knows your unlock code can
  read data while the app is unlocked. LocalWatch does not protect against a hostile OS.
- **The vendor apps before pairing**: Huawei Health keeps whatever it already uploaded. Request
  an official export and ask Huawei to delete your account data if you want to remove it.
- **Google Drive metadata**: Google sees that a file named e.g. `localwatch-2026-12-31.lwb` was
  uploaded, its size and timestamps - not its content.
- **A weak backup password**: PBKDF2 slows down guessing but cannot save `12345678`. Use a
  long passphrase or a password manager. **If you lose the password, the backup is
  unrecoverable.** There is no recovery mechanism, by design.
- **Traffic analysis of the Bluetooth link**: not in scope.
- **Reports**: an HTML report you export is plaintext. Share it carefully; treat it like any
  other health document.
- **Legal compulsion**: whoever holds your decrypted phone or a plaintext report can be forced
  to hand it over.

## Permissions and data the app requests

Today (v0.2.0): **none**. File import/export uses the system file picker (SAF).

With the Bluetooth sync milestone:
- **Bluetooth** (connect/scan): to talk to the watch.
- **Notifications** (optional): sync status and reminders.
- Still no location, no contacts, no internet, no storage permissions.

## Health data and the law

Running entirely on the user's device minimises the personal-data footprint: LocalWatch has no
processing infrastructure and no user accounts. If you export a report or a backup to a cloud
service, that service's terms apply to the (encrypted, for `.lwb`) file. LocalWatch is a
wellness tool and **not a medical device**; nothing it computes is medical advice.

## How to verify

```bash
./gradlew :core:test                      # includes PrivacyGateTest and crypto tests
grep -rE "java\.net|javax\.net|okhttp|retrofit|http://|https://" core/src/main/kotlin
```

The grep should return no matches. Use the app with the phone in airplane mode: everything
except Bluetooth must keep working.

## Reporting a privacy issue

Please open a private security advisory on GitHub (see [SECURITY.md](SECURITY.md)). Do not
attach real health data to public issues.
