package org.localwatch.app.data

import android.content.Context
import net.zetetic.database.sqlcipher.SQLiteDatabase
import org.localwatch.core.HealthStore
import org.localwatch.core.MetricSample
import org.localwatch.core.Metrics
import org.localwatch.core.SleepSession
import org.localwatch.core.SleepStage
import org.localwatch.core.Workout
import java.io.Closeable

/**
 * On-device [HealthStore] backed by an SQLCipher-encrypted SQLite database.
 *
 * The canonical tables mirror the core data model; upserts are idempotent on
 * the same keys used by [org.localwatch.core.InMemoryHealthStore].
 */
class SqlCipherHealthStore(context: Context) : HealthStore, Closeable {
    private val database: SQLiteDatabase

    init {
        System.loadLibrary("sqlcipher")
        val databaseFile = context.getDatabasePath(DATABASE_NAME)
        databaseFile.parentFile?.mkdirs()
        val key = DbKeyManager(context).getOrCreateDatabaseKey()
        val passphrase = key.joinToString(separator = "") { "%02x".format(it.toInt() and 0xFF) }
        key.fill(0)
        database = SQLiteDatabase.openOrCreateDatabase(databaseFile, passphrase, null, null, null)
        database.execSQL("PRAGMA foreign_keys = ON")
        createSchema()
    }

    private fun createSchema() {
        database.execSQL(
            "CREATE TABLE IF NOT EXISTS metric_samples (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "source TEXT NOT NULL, metric TEXT NOT NULL, ts TEXT NOT NULL, " +
                "value REAL NOT NULL, unit TEXT NOT NULL, " +
                "UNIQUE (source, metric, ts))",
        )
        database.execSQL(
            "CREATE TABLE IF NOT EXISTS sleep_sessions (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "source TEXT NOT NULL, start_ts TEXT NOT NULL, end_ts TEXT NOT NULL, stage TEXT NOT NULL, " +
                "UNIQUE (source, start_ts, end_ts, stage))",
        )
        database.execSQL(
            "CREATE TABLE IF NOT EXISTS workouts (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "source TEXT NOT NULL, external_id TEXT, sport TEXT NOT NULL, " +
                "start_ts TEXT NOT NULL, end_ts TEXT NOT NULL, duration_s INTEGER, " +
                "distance_m REAL, calories_kcal REAL, avg_hr REAL, max_hr REAL, steps INTEGER, " +
                "UNIQUE (source, sport, start_ts))",
        )
    }

    override fun upsertMetric(sample: MetricSample) {
        val spec = Metrics.requireImported(sample.metric)
        require(sample.unit == spec.unit) {
            "unit mismatch for ${sample.metric}: got '${sample.unit}', expected '${spec.unit}'"
        }
        require(sample.value.isFinite()) { "value for ${sample.metric} must be finite" }
        database.execSQL(
            "INSERT INTO metric_samples (source, metric, ts, value, unit) VALUES (?, ?, ?, ?, ?) " +
                "ON CONFLICT(source, metric, ts) DO UPDATE SET value = excluded.value, unit = excluded.unit",
            arrayOf<Any?>(sample.source, sample.metric, sample.ts, sample.value, sample.unit),
        )
    }

    override fun upsertSleep(session: SleepSession) {
        database.execSQL(
            "INSERT INTO sleep_sessions (source, start_ts, end_ts, stage) VALUES (?, ?, ?, ?) " +
                "ON CONFLICT(source, start_ts, end_ts, stage) DO UPDATE SET stage = excluded.stage",
            arrayOf<Any?>(session.source, session.startTs, session.endTs, session.stage.wire),
        )
    }

    override fun upsertWorkout(workout: Workout) {
        database.execSQL(
            "INSERT INTO workouts (source, external_id, sport, start_ts, end_ts, duration_s, " +
                "distance_m, calories_kcal, avg_hr, max_hr, steps) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) " +
                "ON CONFLICT(source, sport, start_ts) DO UPDATE SET " +
                "external_id = excluded.external_id, end_ts = excluded.end_ts, " +
                "duration_s = excluded.duration_s, distance_m = excluded.distance_m, " +
                "calories_kcal = excluded.calories_kcal, avg_hr = excluded.avg_hr, " +
                "max_hr = excluded.max_hr, steps = excluded.steps",
            arrayOf<Any?>(
                workout.source,
                workout.externalId,
                workout.sport,
                workout.startTs,
                workout.endTs,
                workout.durationS,
                workout.distanceM,
                workout.caloriesKcal,
                workout.avgHr,
                workout.maxHr,
                workout.steps,
            ),
        )
    }

    override fun metricSamples(): List<MetricSample> {
        val result = ArrayList<MetricSample>()
        database.rawQuery("SELECT source, metric, ts, value, unit FROM metric_samples", null).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(
                    MetricSample(
                        source = cursor.getString(0),
                        metric = cursor.getString(1),
                        ts = cursor.getString(2),
                        value = cursor.getDouble(3),
                        unit = cursor.getString(4),
                    ),
                )
            }
        }
        return result
    }

    override fun sleepSessions(): List<SleepSession> {
        val result = ArrayList<SleepSession>()
        database.rawQuery("SELECT source, start_ts, end_ts, stage FROM sleep_sessions", null).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(
                    SleepSession(
                        source = cursor.getString(0),
                        startTs = cursor.getString(1),
                        endTs = cursor.getString(2),
                        stage = SleepStage.fromWire(cursor.getString(3)),
                    ),
                )
            }
        }
        return result
    }

    override fun workouts(): List<Workout> {
        val result = ArrayList<Workout>()
        database.rawQuery(
            "SELECT source, external_id, sport, start_ts, end_ts, duration_s, distance_m, " +
                "calories_kcal, avg_hr, max_hr, steps FROM workouts",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(
                    Workout(
                        source = cursor.getString(0),
                        externalId = cursor.stringOrNull(1),
                        sport = cursor.getString(2),
                        startTs = cursor.getString(3),
                        endTs = cursor.getString(4),
                        durationS = cursor.longOrNull(5),
                        distanceM = cursor.doubleOrNull(6),
                        caloriesKcal = cursor.doubleOrNull(7),
                        avgHr = cursor.doubleOrNull(8),
                        maxHr = cursor.doubleOrNull(9),
                        steps = cursor.longOrNull(10)?.toInt(),
                    ),
                )
            }
        }
        return result
    }

    override fun close() {
        if (database.isOpen) database.close()
    }

    private fun android.database.Cursor.stringOrNull(index: Int): String? =
        if (isNull(index)) null else getString(index)

    private fun android.database.Cursor.longOrNull(index: Int): Long? =
        if (isNull(index)) null else getLong(index)

    private fun android.database.Cursor.doubleOrNull(index: Int): Double? =
        if (isNull(index)) null else getDouble(index)

    private companion object {
        const val DATABASE_NAME = "localwatch.db"
    }
}
