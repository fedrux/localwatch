# `.lwb` encrypted backup format (v1)

A `.lwb` file is a password-encrypted, versioned snapshot of LocalWatch data, designed to be
stored anywhere (USB stick, e-mail attachment, Google Drive folder, ...) without exposing health
data. Implemented in `core/src/main/kotlin/org/localwatch/core/backup/BackupCrypto.kt`
(encryption) and `BackupCodec.kt` (payload).

## Binary layout

All integers are big-endian. Header = 40 bytes.

| Offset | Size | Field | Value |
|---:|---:|---|---|
| 0 | 8 | Magic | ASCII `LWBAK1` followed by two `0x00` bytes |
| 8 | 16 | Salt | random bytes, fresh for every backup |
| 24 | 12 | Nonce | random bytes, fresh for every backup (never reused with the same key) |
| 36 | 4 | Iterations | uint32 PBKDF2 iteration count, allowed range 100 000 - 10 000 000 |
| 40 | n | Ciphertext | AES-256-GCM ciphertext of the payload |
| 40+n | 16 | Tag | AES-256-GCM authentication tag (128 bits) |

- **Key derivation**: PBKDF2-HMAC-SHA256, password encoded as UTF-8 by the platform
  `PBEKeySpec` (characters), 256-bit key.
- **Encryption**: AES-256-GCM (`AES/GCM/NoPadding`, 128-bit tag). The **entire 40-byte header**
  (including iterations) is passed as Additional Authenticated Data, so any change to the
  header, ciphertext or tag makes decryption fail.
- **Default iterations**: 600 000 (OWASP 2023+ recommendation), configurable by the writer and
  stored in the header so old backups remain readable if the default is raised later.
- **Limits**: single-shot GCM is used, which is safe up to 2^36 bytes (~64 GiB) of plaintext;
  backups are expected to be orders of magnitude smaller. If streaming ever becomes necessary,
  a new magic/version with chunked AEAD will be introduced.

## Failure behaviour

`BackupCrypto.decrypt` throws `BackupCrypto.CryptoException` on:

- wrong magic, truncated file or length below 56 bytes;
- iteration count outside the allowed range (corrupted or malicious header);
- authentication tag mismatch: wrong password, modified ciphertext or modified header.

The message is deliberately identical for wrong password and corruption ("wrong password or
corrupted backup") so nothing about the key is leaked.

## Payload (decrypted bytes)

UTF-8 JSON, format name `localwatch-backup`, `format_version: 1`.

```json
{
  "format": "localwatch-backup",
  "format_version": 1,
  "exported_at": "2026-12-31T10:00:00+01:00",
  "metric_samples": [
    {"source": "huawei-export", "metric": "steps", "ts": "2026-12-01T21:00:00", "value": 8432, "unit": "steps"}
  ],
  "sleep_sessions": [
    {"source": "huawei-export", "start_ts": "2026-12-01T23:00:00", "end_ts": "2026-12-01T23:30:00", "stage": "light"}
  ],
  "workouts": [
    {"source": "huawei-export", "external_id": "abc", "sport": "OUTDOOR_RUN",
     "start_ts": "2026-12-01T18:00:00", "end_ts": "2026-12-01T18:45:00",
     "duration_s": 2700, "distance_m": 7400, "calories_kcal": 520,
     "avg_hr": 148, "max_hr": 172, "steps": 5200}
  ]
}
```

Field rules:

- Timestamps are local wall-clock time `YYYY-MM-DDTHH:MM:SS`; imports are normalized with the
  same rules as the CSV importer.
- `metric` must be a canonical metric (see `Metrics.kt`), `unit` must match its canonical unit.
- `stage` is one of `awake`, `rem`, `light`, `deep`, `unknown`.
- Workout optional fields may be `null` or omitted (`external_id`, `duration_s`, `distance_m`,
  `calories_kcal`, `avg_hr`, `max_hr`, `steps`).
- Unknown extra fields are ignored; unknown format or format_version are rejected.

Import is a **merge** using the same idempotency keys as the store:
`(source, metric, ts)`, `(source, start_ts, end_ts, stage)`, `(source, sport, start_ts)`.
Importing the same backup twice changes nothing.

## Security notes

- **There is no password recovery.** Losing the password means losing the backup.
- Use a long passphrase (4-6 random words) or a password manager. PBKDF2 slows guessing but does
  not make a weak password safe.
- The backup password is independent from the on-device SQLCipher key (planned for the app):
  the local database key never leaves the Android Keystore, so backups must be re-encrypted
  under a user password to be portable.
- The exported JSON is **plaintext** and must never be written to disk as `.lwb` without
  encryption. In the app, encryption happens in memory before the file is handed to the system
  file picker.
- `exported_at` is metadata inside the encrypted payload only (not visible in the header).
