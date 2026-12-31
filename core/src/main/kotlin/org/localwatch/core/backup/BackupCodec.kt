package org.localwatch.core.backup

import org.localwatch.core.HealthStore
import org.localwatch.core.MetricSample
import org.localwatch.core.SleepSession
import org.localwatch.core.SleepStage
import org.localwatch.core.TimeUtil
import org.localwatch.core.Workout
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.floor

/**
 * Portable, versioned JSON snapshot of the LocalWatch data.
 *
 * The JSON is a *logical* export (not raw database pages), so it can be
 * restored into any LocalWatch version and merged into an existing database.
 * It is normally encrypted with [BackupCrypto] into a `.lwb` file before
 * leaving the device.
 */
object BackupCodec {
    const val FORMAT = "localwatch-backup"
    const val FORMAT_VERSION = 1

    data class ImportCounts(val metricSamples: Int, val sleepSessions: Int, val workouts: Int)

    fun exportJson(
        store: HealthStore,
        exportedAt: String = OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS).toString(),
    ): String {
        val samples = store.metricSamples()
            .sortedWith(compareBy({ it.source }, { it.metric }, { it.ts }))
            .map { sample ->
                jsonObject(
                    "source" to JsonValue.Str(sample.source),
                    "metric" to JsonValue.Str(sample.metric),
                    "ts" to JsonValue.Str(sample.ts),
                    "value" to JsonValue.Num(sample.value),
                    "unit" to JsonValue.Str(sample.unit),
                )
            }
        val sleeps = store.sleepSessions()
            .sortedWith(compareBy({ it.source }, { it.startTs }, { it.endTs }, { it.stage.wire }))
            .map { session ->
                jsonObject(
                    "source" to JsonValue.Str(session.source),
                    "start_ts" to JsonValue.Str(session.startTs),
                    "end_ts" to JsonValue.Str(session.endTs),
                    "stage" to JsonValue.Str(session.stage.wire),
                )
            }
        val workouts = store.workouts()
            .sortedWith(compareBy({ it.source }, { it.startTs }, { it.sport }))
            .map { workout ->
                jsonObject(
                    "source" to JsonValue.Str(workout.source),
                    "external_id" to (workout.externalId?.let { JsonValue.Str(it) } ?: JsonValue.Null),
                    "sport" to JsonValue.Str(workout.sport),
                    "start_ts" to JsonValue.Str(workout.startTs),
                    "end_ts" to JsonValue.Str(workout.endTs),
                    "duration_s" to (workout.durationS?.let { JsonValue.Num(it.toDouble()) } ?: JsonValue.Null),
                    "distance_m" to (workout.distanceM?.let { JsonValue.Num(it) } ?: JsonValue.Null),
                    "calories_kcal" to (workout.caloriesKcal?.let { JsonValue.Num(it) } ?: JsonValue.Null),
                    "avg_hr" to (workout.avgHr?.let { JsonValue.Num(it) } ?: JsonValue.Null),
                    "max_hr" to (workout.maxHr?.let { JsonValue.Num(it) } ?: JsonValue.Null),
                    "steps" to (workout.steps?.let { JsonValue.Num(it.toDouble()) } ?: JsonValue.Null),
                )
            }
        val payload = jsonObject(
            "format" to JsonValue.Str(FORMAT),
            "format_version" to JsonValue.Num(FORMAT_VERSION.toDouble()),
            "exported_at" to JsonValue.Str(exportedAt),
            "metric_samples" to JsonValue.Arr(samples),
            "sleep_sessions" to JsonValue.Arr(sleeps),
            "workouts" to JsonValue.Arr(workouts),
        )
        return MiniJson.stringify(payload)
    }

    fun importJson(store: HealthStore, json: String): ImportCounts {
        val root = try {
            MiniJson.parse(json)
        } catch (error: JsonParseException) {
            throw IllegalArgumentException("not a valid LocalWatch backup: ${error.message}")
        }
        val payload = root.asObj() ?: throw IllegalArgumentException("not a valid LocalWatch backup")
        if (payload.field("format").asStr() != FORMAT) {
            throw IllegalArgumentException("not a LocalWatch backup")
        }
        val version = payload.field("format_version").asNum()
            ?: throw IllegalArgumentException("missing backup format version")
        if (version != FORMAT_VERSION.toDouble()) {
            throw IllegalArgumentException("unsupported backup format version: ${version.toInt()}")
        }

        var metrics = 0
        var sleeps = 0
        var workouts = 0

        val metricItems = payload.field("metric_samples").asArr()?.items ?: emptyList()
        for ((index, item) in metricItems.withIndex()) {
            val context = "metric_samples[$index]"
            val row = item.asObj() ?: throw IllegalArgumentException("$context must be an object")
            val sample = MetricSample(
                source = row.requiredString("source", context),
                metric = row.requiredString("metric", context),
                ts = TimeUtil.normalizeTs(row.requiredString("ts", context)),
                value = row.optionalNumber("value", context)
                    ?: throw IllegalArgumentException("$context.value must be a number"),
                unit = row.requiredString("unit", context),
            )
            store.upsertMetric(sample)
            metrics++
        }

        val sleepItems = payload.field("sleep_sessions").asArr()?.items ?: emptyList()
        for ((index, item) in sleepItems.withIndex()) {
            val context = "sleep_sessions[$index]"
            val row = item.asObj() ?: throw IllegalArgumentException("$context must be an object")
            val session = SleepSession(
                source = row.requiredString("source", context),
                startTs = TimeUtil.normalizeTs(row.requiredString("start_ts", context)),
                endTs = TimeUtil.normalizeTs(row.requiredString("end_ts", context)),
                stage = try {
                    SleepStage.fromWire(row.requiredString("stage", context))
                } catch (error: IllegalArgumentException) {
                    throw IllegalArgumentException("$context: ${error.message}")
                },
            )
            store.upsertSleep(session)
            sleeps++
        }

        val workoutItems = payload.field("workouts").asArr()?.items ?: emptyList()
        for ((index, item) in workoutItems.withIndex()) {
            val context = "workouts[$index]"
            val row = item.asObj() ?: throw IllegalArgumentException("$context must be an object")
            val workout = Workout(
                source = row.requiredString("source", context),
                externalId = row.optionalString("external_id", context),
                sport = row.requiredString("sport", context),
                startTs = TimeUtil.normalizeTs(row.requiredString("start_ts", context)),
                endTs = TimeUtil.normalizeTs(row.requiredString("end_ts", context)),
                durationS = row.optionalLong("duration_s", context),
                distanceM = row.optionalNumber("distance_m", context),
                caloriesKcal = row.optionalNumber("calories_kcal", context),
                avgHr = row.optionalNumber("avg_hr", context),
                maxHr = row.optionalNumber("max_hr", context),
                steps = row.optionalLong("steps", context)?.toInt(),
            )
            store.upsertWorkout(workout)
            workouts++
        }
        return ImportCounts(metrics, sleeps, workouts)
    }

    private fun jsonObject(vararg pairs: Pair<String, JsonValue>): JsonValue.Obj =
        JsonValue.Obj(linkedMapOf(*pairs))

    private fun JsonValue.Obj.requiredString(name: String, context: String): String =
        fields[name].asStr() ?: throw IllegalArgumentException("$context.$name must be a string")

    private fun JsonValue.Obj.optionalString(name: String, context: String): String? {
        val value = fields[name] ?: return null
        if (value is JsonValue.Null) return null
        return (value as? JsonValue.Str)?.value
            ?: throw IllegalArgumentException("$context.$name must be a string or null")
    }

    private fun JsonValue.Obj.optionalNumber(name: String, context: String): Double? {
        val value = fields[name] ?: return null
        if (value is JsonValue.Null) return null
        val number = (value as? JsonValue.Num)?.value
            ?: throw IllegalArgumentException("$context.$name must be a number or null")
        if (!number.isFinite()) throw IllegalArgumentException("$context.$name must be finite")
        return number
    }

    private fun JsonValue.Obj.optionalLong(name: String, context: String): Long? {
        val number = optionalNumber(name, context) ?: return null
        if (number != floor(number) || abs(number) > 9.0e15) {
            throw IllegalArgumentException("$context.$name must be an integer")
        }
        return number.toLong()
    }
}
