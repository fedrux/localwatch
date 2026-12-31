# LocalWatch

**Il tuo orologio. I tuoi dati. Il tuo telefono.**

[![CI](https://github.com/fedrux/localwatch/actions/workflows/ci.yml/badge.svg)](https://github.com/fedrux/localwatch/actions/workflows/ci.yml)
[![License: AGPL-3.0-or-later](https://img.shields.io/badge/license-AGPL--3.0--or-later-blue.svg)](LICENSE)

LocalWatch è un hub dei dati salute per smartwatch improntato alla privacy e **completamente
locale**. L'obiettivo è un'app Android che parla **direttamente con l'orologio via Bluetooth**
(partendo dallo Huawei Watch 4 Pro), salva ogni dato in un database cifrato sul telefono, lo
analizza sul dispositivo e permette di fare backup come file cifrato con password, da salvare
dove vuoi (anche in una cartella Google Drive), perché il file è già cifrato prima di uscire
dall'app.

Nessun account. Nessun cloud. Nessuna telemetria. Nessun permesso `INTERNET`.

> **Stato: v0.1.0 - libreria `core` pronta, app Android come prossimo passo.**
> Il modulo `core` Kotlin senza dipendenze è implementato e testato: schema metriche canonico,
> importatore dell'export ufficiale Huawei Health, importatore CSV generico, analisi di sonno e
> allenamenti, correlazioni e backup portatili cifrati (`.lwb`). L'app Android, costruita come
> downstream di [Gadgetbridge](https://gadgetbridge.org/), è la prossima milestone - vedi
> [ROADMAP.md](ROADMAP.md) e [docs/android-app.md](docs/android-app.md).

English version: [README.md](README.md).

## Perché

I produttori di smartwatch raccolgono i dati salute nei propri cloud. Huawei Health non offre
nemmeno una sincronizzazione ufficiale con Health Connect di Android. LocalWatch fa il contrario:

- **sincronizzazione diretta** dall'orologio al telefono, riusando lo stack Bluetooth
  Huawei/Honor di Gadgetbridge invece di dipendere dall'app del produttore;
- **tutto sul dispositivo**: archiviazione, analisi, grafici e report girano sul telefono;
- **backup portatili e cifrati**: cambi telefono senza account e senza consegnare a nessuno
  le tue cartelle cliniche;
- **privacy verificabile**: le garanzie sono imposte da test, non solo promesse.

## Privacy per costruzione

| Garanzia | Come è imposta |
|---|---|
| Il core non tocca mai la rete | `core` ha **zero dipendenze runtime** oltre alla libreria standard Kotlin; `PrivacyGateTest` fa fallire la CI se compaiono API di rete nei sorgenti |
| I backup sono cifrati prima di uscire dal dispositivo | `.lwb` = AES-256-GCM + PBKDF2-HMAC-SHA256 (600 000 iterazioni), solo crypto di piattaforma JDK/Android - vedi [docs/backup-format.md](docs/backup-format.md) |
| Niente cloud, account o telemetria | Non esiste alcun componente server |
| L'app Android non può accedere a internet | Previsto: nessun permesso `INTERNET` (Gadgetbridge mainline è già senza) e un controllo CI che fallisce se il manifest mergiato aggiunge `INTERNET` o `AD_ID` |
| Nessuno script nei report | Report HTML offline con Content-Security-Policy `default-src 'none'` |
| Backup cloud di Android disattivato | Previsto: `allowBackup=false` + `dataExtractionRules`, così i dati salute non finiscono silenziosamente nel backup Google |

Vedi [PRIVACY.md](PRIVACY.md) per il modello di minaccia completo, incluso ciò che LocalWatch
non può controllare (ad esempio: l'app del produttore continua a caricare dati finché non
scolleghi l'orologio da essa).

## Struttura della repo

```
core/                     libreria Kotlin/JVM, zero dipendenze runtime, testabile sul PC
  src/main/kotlin/org/localwatch/core/
    Metrics.kt            registro canonico delle metriche
    Model.kt              MetricSample, SleepSession, Workout, ImportResult
    HealthStore.kt        contratto di archiviazione + InMemoryHealthStore (l'app userà Room/SQLCipher)
    TimeUtil.kt           normalizzazione timestamp + conversione epoch
    importer/             CsvImporter, HuaweiExportImporter
    analytics/            aggregazione giornaliera, notti di sonno, correlazioni di Pearson
    backup/               MiniJson, BackupCodec (payload .lwb), BackupCrypto (AES-GCM + PBKDF2)
docs/                     architettura, design app Android, sorgenti dati, formato backup, gate Fase 0
.github/workflows/ci.yml  test su Linux e Windows, Java 21
```

## Avvio rapido (contributori)

Il PC serve **solo per build e test**; il prodotto è l'app Android.

Requisiti: JDK 21 (il wrapper Gradle scarica Gradle da solo).

```bash
./gradlew :core:test          # Linux / macOS
gradlew.bat :core:test        # Windows
```

La suite include il privacy gate, i test degli importatori, le analisi e i backup.

## Sorgenti dati

- **Export ufficiale Huawei Health** - richiedi i tuoi dati dal Privacy centre dell'HUAWEI ID
  (Privacy centre -> Request your data), scompatta lo ZIP e importa la cartella con
  `HuaweiExportImporter`. L'adapter legge in modo best-effort il formato JSON ricavato dalla
  community e segnala le chiavi non riconosciute come warning. Vedi [docs/data-sources.md](docs/data-sources.md).
- **CSV generico** - `metric,ts,value[,unit]`, ad esempio `heart_rate,2026-12-01T08:00:00,72,bpm`.
  Utile per altre sorgenti o per dati sintetici di test.
- **Sincronizzazione Bluetooth diretta dall'orologio** - prevista tramite integrazione
  downstream di Gadgetbridge; vedi [docs/android-app.md](docs/android-app.md) e il gate di
  validazione in [docs/phase-0-validation.md](docs/phase-0-validation.md).

## Documentazione

- [ARCHITECTURE.md](ARCHITECTURE.md) - moduli, flusso dati, schema canonico, regole di analisi
- [docs/android-app.md](docs/android-app.md) - design app Android (downstream Gadgetbridge, Room/SQLCipher, cifratura, backup SAF)
- [docs/backup-format.md](docs/backup-format.md) - specifica del formato backup cifrato `.lwb`
- [docs/data-sources.md](docs/data-sources.md) - export Huawei, formato CSV, note Gadgetbridge
- [docs/phase-0-validation.md](docs/phase-0-validation.md) - gate di validazione di 30 giorni su Huawei Watch 4 Pro reale
- [PRIVACY.md](PRIVACY.md) - garanzie privacy e modello di minaccia
- [ROADMAP.md](ROADMAP.md) - milestone e criteri di stop
- [CONTRIBUTING.md](CONTRIBUTING.md) - come contribuire in sicurezza

## Disclaimer

LocalWatch è un progetto open source indipendente, non affiliato né approvato da Huawei o dal
progetto Gadgetbridge. È uno strumento di benessere, **non un dispositivo medico**, e nulla di
ciò che mostra costituisce consiglio medico. Le correlazioni descrivono associazioni, non
rapporti di causa-effetto.

## Licenza

[AGPL-3.0-or-later](LICENSE). Mantiene LocalWatch compatibile con l'ecosistema Gadgetbridge
(anch'esso AGPL-3.0-or-later): se migliori LocalWatch e lo distribuisci, condividi il sorgente.
