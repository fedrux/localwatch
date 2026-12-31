# Security policy

LocalWatch handles sensitive health data on the user's device and produces encrypted backups.
Security and privacy reports are taken seriously.

## Reporting a vulnerability

- Prefer **GitHub private vulnerability reporting**: on the repository page open the
  **Security** tab -> **Report a vulnerability** (private advisory).
- Do not open a public issue for vulnerabilities, and never include real health data, passwords
  or backup files.
- Please describe the affected version/commit, impact, reproduction steps and, if possible, a
  minimal proof of concept with synthetic data.

This is a volunteer project: we aim to acknowledge reports within a few days and to release a
fix as soon as reasonably possible. There is no bug bounty.

## Scope

In scope:

- `BackupCrypto` / `.lwb` format: confidentiality, integrity, password handling, nonce/salt
  reuse, header validation, decryption failure behaviour.
- `BackupCodec`, importers and analytics: crashes, memory/DoS issues on malicious files
  (untrusted JSON/CSV), silent data loss, injection into generated reports.
- Privacy gates: bypasses of the no-network guarantee in the core, and (once shipped) the
  Android app's permission/manifest guarantees.
- Supply chain: build script or dependency issues.

Out of scope:

- Attacks requiring a compromised/rooted phone or a malicious OS.
- Weak user passwords chosen for backups (the KDF slows guessing, it cannot fix a weak secret).
- The vendor apps' own cloud collection.
- Findings in third-party projects (Gadgetbridge, Android, SQLCipher, ...): report them upstream.

## Design references

- Threat model and guarantees: [PRIVACY.md](PRIVACY.md)
- Backup format and cryptography: [docs/backup-format.md](docs/backup-format.md)
- Android app privacy requirements: [docs/android-app.md](docs/android-app.md)
