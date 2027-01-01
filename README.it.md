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

> **Branch `gadgetbridge` - l'app integrata: motore di sync Gadgetbridge + strato LocalWatch.**
> Questo branch è un downstream di [Gadgetbridge](https://gadgetbridge.org/) (upstream
> `2026.12.0`, AGPL-3.0-or-later, mantenuto con la sua licenza e i suoi copyright).
>
> - **Un'app, un'icona: LocalWatch** (applicationId `org.localwatch.app`, nome app "LocalWatch").
>   Dalla schermata LocalWatch il pulsante **"Orologio e sincronizzazione"** apre la schermata
>   dispositivi/sync di Gadgetbridge incorporata (nessuna icona separata). Disinstalla eventuali
>   versioni upstream di Gadgetbridge prima di installare, perché l'app dichiara la stessa
>   authority del provider Pebble.
> - **Alimentazione automatica dei dati**: all'apertura della schermata LocalWatch parte
>   `GadgetbridgeBridge`, che copia negli ultimi 30 giorni i dati sincronizzati da Gadgetbridge
>   (passi, distanza, frequenza cardiaca, FC a riposo, SpO2, stress, fasi del sonno) nel
>   database cifrato LocalWatch. Nessun export manuale dopo l'accoppiamento.
> - **Nessun permesso `INTERNET`**: Gadgetbridge mainline lo rimuove dal manifest mergiato e il
>   gate privacy (`scripts/check_merged_manifest.py`) fa fallire la build su `INTERNET`, stato
>   rete, `AD_ID` o permessi fuori dalla allowlist upstream.
> - **Permessi ridotti**: i permessi sensibili di Gadgetbridge upstream non necessari per il
>   sync dell'orologio e l'analisi salute (SMS, registro chiamate, stato telefono, chiamate,
>   contatti, calendario, posizione, fotocamera, overlay, controllo contenuti multimediali)
>   sono rimossi dal manifest mergiato (`tools:node="remove"`) e vietati dal gate. Restano
>   Bluetooth, notifiche, foreground service, boot/companion/batteria e storage legacy. È
>   rimosso anche il notification listener upstream (notifiche del telefono inoltrate
>   all'orologio) col suo servizio di monitoraggio, perché Play Protect blocca gli APK
>   sideloaded che dichiarano `NOTIFICATION_LISTENER`. Lo strato LocalWatch non ne richiede
>   alcuno.
> - Il core (`core/`, zero dipendenze runtime) è invariato rispetto a `main`: importatori,
>   analisi, crypto `.lwb` e builder del report offline.
>
> Il branch `main` mantiene l'app LocalWatch standalone (import da file picker, senza sync
> Bluetooth). APK debug: artifact `localwatch-sync-debug-apk` dell'ultimo job *Gadgetbridge +
> LocalWatch* nella scheda Actions. Vedi [docs/android-app.md](docs/android-app.md).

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
| L'app Android non può accedere a internet | L'app non dichiara **nessun permesso** (niente `INTERNET`, storage o posizione); la CI costruisce l'APK e `scripts/check_merged_manifest.py` fallisce se il manifest **mergiato** introduce `INTERNET`, `AD_ID`, posizione, storage o permessi di terze parti inattesi |
| Database locale Android cifrato | SQLCipher 4.22.0; una chiave casuale da 256 bit è avvolta da una chiave Android Keystore non esportabile (`DbKeyManager`) |
| Backup cloud di Android disattivato | `allowBackup=false` + `dataExtractionRules` + `fullBackupContent` escludono tutto, verificato dal gate sul manifest |
| Nessuno script nei report | `ReportBuilder` produce un unico file HTML statico: CSS inline + grafici SVG inline, niente `<script>`, niente `src=`/`href=`, nessun URL esterno, CSP `default-src 'none'; style-src 'unsafe-inline'`; i test verificano tutto ciò e che le stringhe importate non fidate siano escaped |

Vedi [PRIVACY.md](PRIVACY.md) per il modello di minaccia completo, incluso ciò che LocalWatch
non può controllare (ad esempio: l'app del produttore continua a caricare dati finché non
scolleghi l'orologio da essa).

## Struttura della repo

```
core/                     libreria Kotlin/JVM, zero dipendenze runtime, testabile sul PC
  src/main/kotlin/org/localwatch/core/
    Metrics.kt            registro canonico delle metriche
    Model.kt              MetricSample, SleepSession, Workout, ImportResult
    HealthStore.kt        contratto di archiviazione + InMemoryHealthStore
    TimeUtil.kt           normalizzazione timestamp + conversione epoch
    importer/             CsvImporter, HuaweiExportImporter
    analytics/            aggregazione giornaliera, notti di sonno, correlazioni di Pearson
    backup/               MiniJson, BackupCodec (payload .lwb), BackupCrypto (AES-GCM + PBKDF2)
    report/               ReportBuilder: report HTML offline autocontenuto (CSS/SVG inline, CSP)
app/                      app Android (Compose): dashboard, import SAF, backup/ripristino .lwb, report HTML
  src/main/java/org/localwatch/app/
    MainActivity.kt       entry point Compose
    LocalWatchViewModel.kt  stato import/backup/dashboard (coroutine, dispatcher IO)
    data/                 DbKeyManager (Android Keystore), SqlCipherHealthStore (HealthStore)
    ui/LocalWatchApp.kt   dashboard, card, mini grafici, dialog password, UI italiana
scripts/check_merged_manifest.py   gate privacy sul manifest Android mergiato
docs/                     architettura, design app Android, sorgenti dati, formato backup, gate Fase 0
.github/workflows/ci.yml  test core (Linux/Windows) + build Android, lint, gate manifest, APK debug
```

## Avvio rapido (contributori)

Il PC serve **solo per build e test**; il prodotto è l'app Android.

Requisiti: JDK 21 (il wrapper Gradle scarica Gradle da solo). Per l'app Android serve anche
l'Android SDK con platform `android-37.2` e build-tools `37.0.0` (Android Studio o command-line
tools).

```bash
./gradlew :core:test                              # test core, nessun Android SDK necessario
./gradlew :app:assembleDebug                      # APK debug -> app/build/outputs/apk/debug/
./gradlew :app:lintDebug
python3 scripts/check_merged_manifest.py          # gate privacy sul manifest mergiato
```

Su Windows usa `gradlew.bat`. La suite del core include il privacy gate, i test degli
importatori, le analisi e i backup.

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
