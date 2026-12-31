# Data sources

LocalWatch can ingest data today from the official Huawei Health export and from generic CSV
files. Direct Bluetooth sync (Gadgetbridge downstream) is the next milestone - see
[docs/android-app.md](android-app.md).

## 1. Huawei Health official export

Huawei does not document an export button inside Huawei Health. You request a copy of your data
through your HUAWEI ID:

1. Open Settings -> HUAWEI ID -> **Privacy centre** -> **Request your data** (on Huawei phones;
   on other Android phones look for Privacy centre under your HUAWEI ID in Huawei Health or on
   the HUAWEI ID website).
2. Verify your identity as requested. Huawei prepares a machine-readable copy; the download
   stays available for **21 days**.
3. Download and unzip it. You get a folder with JSON files (and possibly XLSX/PDF files, which
   the importer ignores).
4. Import the folder with `HuaweiExportImporter.import(store, dir, tzOffsetMinutes = 60)`
   (in the future app: pick the folder/file with the system file picker).

### What the importer reads

The format is undocumented and differs across app versions and regions. The mapping below comes
from what the community reverse-engineered from real exports (as of late 2026):

**"Health detail" files** - JSON arrays of records with a `samplePoints` list; each point has
`key`, `value`, `startTime`, `endTime` (epoch seconds or milliseconds):

| Huawei key | LocalWatch metric | Notes |
|---|---|---|
| `DATA_POINT_DYNAMIC_HEARTRATE`, `DYNAMIC_HEART_RATE` | heart_rate | value numeric or numeric string |
| `DATA_POINT_NEW_REST_HEARTRATE`, `RESTING_HEART_RATE`, `DATA_POINT_REST_HEARTRATE` | resting_heart_rate | |
| `STRESS_DATA`, `STRESS` | stress | value is a JSON object (`{"score": N}` / `{"stressScore": N}`), sometimes encoded as a string |
| `BLOOD_OXYGEN_SATURATION` | spo2 | value `{"avgSaturation": N}` |
| `DRINK_WATER` | water_ml | value `{"drinkWater": N}` |
| `PROFESSIONAL_SLEEP_SHALLOW` | sleep session, stage light | start/end define the span |
| `PROFESSIONAL_SLEEP_DEEP` | sleep session, stage deep | |
| `PROFESSIONAL_SLEEP_DREAM` | sleep session, stage rem | |
| `PROFESSIONAL_SLEEP_WAKE` | sleep session, stage awake | |
| `PROFESSIONAL_SLEEP_NOON` | sleep session, stage light | nap |

Anything else (e.g. `SLEEP_RECORD`, `DIET_RECORD`, `TRAINING_RECOVERY_TIME`, `BASAL_METABOLISM`,
`WEIGHT_BODYFAT_BROAD`, ...) is skipped and reported in the warnings so we can extend the
mapping. If you send us a **synthetic or anonymized** sample of the structure (never real
health data in a public issue), we can add new keys.

**"Motion path detail" files** - JSON arrays of activity records. Recognised fields:
`sportType`, `startTime`, `endTime`, `totalDistance` (metres), `totalCalories`,
`totalSteps`, `avgHeartRate`, `maxHeartRate`, `activityId` (or `id`).

### Notes and limitations

- **Timezone**: Huawei epoch timestamps are UTC. Pass `tzOffsetMinutes` (e.g. `60` for CET in
  winter, `120` in summer) to get local wall-clock times. If omitted, the system timezone is used.
- **Duplicates**: the same "Health detail" spans can appear in several files; sleep spans and
  workouts are de-duplicated while importing.
- **Units**: distance is assumed to be metres and calories kcal, matching community findings.
- **Idempotency**: importing the same export twice does not duplicate anything.
- **XLSX** files (e.g. `SportsHealth-Data.xls`) are not read yet.
- The official export is a **snapshot request**, not real-time sync. Real-time sync is the job of
  the planned direct Bluetooth integration.

## 2. Generic CSV

Header (case-insensitive, extra columns ignored): `metric,ts,value[,unit]`

```csv
metric,ts,value,unit
heart_rate,2026-12-01T08:00:00,72,bpm
heart_rate,2026-12-01T08:05:00,"72,5",
steps,2026-12-01,8432,
spo2,2026-12-01 03:00:00,97,
weight_kg,2026-12-01T07:00:00,81.4,kg
```

- `metric`: one of the canonical metrics listed in `ARCHITECTURE.md`.
- `ts`: `YYYY-MM-DD` (becomes midnight) or ISO date-time; a space separator is accepted; naive
  values are local time.
- `value`: number; a decimal comma is accepted when quoted (`"72,5"`).
- `unit`: optional; if present it must match the canonical unit, otherwise the row is skipped.
- Bad rows are skipped and reported as warnings; missing required columns abort the import.

## 3. Gadgetbridge and direct sync (planned)

- Gadgetbridge talks to Huawei/Honor watches directly over Bluetooth (Watch 4 Pro: mostly
  supported, experimental). Its mainline build has no `INTERNET` permission.
- LocalWatch's Android app will be built downstream of Gadgetbridge so the watch syncs directly
  into the on-device database (see [docs/android-app.md](android-app.md)).
- Until then, a **fallback** path is available for experiments: Gadgetbridge can export its
  activity database (SQLite) and auto-export it to a folder. A future adapter can read that
  database and map its device-specific tables to the canonical metrics.
- Gadgetbridge can also export to Android Health Connect; a Health Connect reader in the app
  would add support for other brands (Wear OS, Garmin, ...) that sync locally to Health Connect.
  Note: Huawei Health does not officially sync to Health Connect.

## 4. Fit / GPX / TCX / Apple Health (future)

These are natural next adapters; each is a separate, small, test-driven contribution. Fixtures
must be synthetic.
