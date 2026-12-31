package org.localwatch.core.importer

import org.localwatch.core.HealthStore
import org.localwatch.core.ImportResult
import org.localwatch.core.MetricSample
import org.localwatch.core.Metrics
import org.localwatch.core.SleepSession
import org.localwatch.core.SleepStage
import org.localwatch.core.TimeUtil
import org.localwatch.core.Workout
import org.localwatch.core.backup.JsonParseException
import org.localwatch.core.backup.JsonValue
import org.localwatch.core.backup.MiniJson
import org.localwatch.core.backup.asArr
import org.localwatch.core.backup.asNum
import org.localwatch.core.backup.asObj
import org.localwatch.core.backup.asStr
import org.localwatch.core.backup.field
import org.localwatch.core.backup.isNull
import java.io.File
import java.io.IOException
import java.time.DateTimeException

/**
 * Importer for the official Huawei Health personal data export.
 *
 * You request the export from your HUAWEI ID (Privacy centre -> Request your
 * data); Huawei mails a download link that stays valid for 21 days. After
 * unzipping you get a folder with JSON files (and possibly XLSX files, which
 * this adapter ignores).
 *
 * This adapter reads the JSON files best-effort and is based on the format the
 * community reverse-engineered from real exports:
 *
 * * "Health detail" files: a JSON array of records, each with a `samplePoints`
 *   list. A sample point has `key`, `value`, `startTime` and `endTime`;
 *   timestamps are epoch seconds or milliseconds and some values are small
 *   JSON objects encoded as strings (e.g. stress).
 * * "Motion path detail" files: a JSON array of activity objects with
 *   `sportType`, `startTime`, `endTime`, `totalDistance`, `totalCalories`,
 *   `totalSteps`, `avgHeartRate`, `maxHeartRate`.
 *
 * The format is undocumented and varies across app versions and regions, so
 * anything not recognised is skipped and listed in the warnings. Timestamps
 * are stored as local wall-clock time; pass [tzOffsetMinutes] (e.g. 60 for
 * CET) to pin the UTC offset used to convert Huawei epoch values. When null,
 * the system timezone is used.
 */
object HuaweiExportImporter {
    private val HEART_RATE_KEYS = setOf("DATA_POINT_DYNAMIC_HEARTRATE", "DYNAMIC_HEART_RATE")
    private val RESTING_HR_KEYS = setOf(
        "DATA_POINT_NEW_REST_HEARTRATE",
        "RESTING_HEART_RATE",
        "DATA_POINT_REST_HEARTRATE",
    )
    private val STRESS_KEYS = setOf("STRESS_DATA", "STRESS")
    private val SPO2_KEYS = setOf("BLOOD_OXYGEN_SATURATION")
    private val WATER_KEYS = setOf("DRINK_WATER")

    /** Huawei sleep stage keys -> canonical stages. NOON (a nap) is stored as light sleep. */
    private val SLEEP_KEYS: Map<String, SleepStage> = mapOf(
        "PROFESSIONAL_SLEEP_SHALLOW" to SleepStage.LIGHT,
        "PROFESSIONAL_SLEEP_DEEP" to SleepStage.DEEP,
        "PROFESSIONAL_SLEEP_DREAM" to SleepStage.REM,
        "PROFESSIONAL_SLEEP_WAKE" to SleepStage.AWAKE,
        "PROFESSIONAL_SLEEP_NOON" to SleepStage.LIGHT,
    )

    /** Keys whose value is an embedded JSON object: which field holds the number. */
    private val JSON_VALUE_FIELD = mapOf(
        "STRESS_DATA" to "score",
        "STRESS" to "stressScore",
        "DRINK_WATER" to "drinkWater",
        "BLOOD_OXYGEN_SATURATION" to "avgSaturation",
    )

    private val KEY_TO_METRIC: Map<String, String> = buildMap {
        HEART_RATE_KEYS.forEach { put(it, "heart_rate") }
        RESTING_HR_KEYS.forEach { put(it, "resting_heart_rate") }
        STRESS_KEYS.forEach { put(it, "stress") }
        SPO2_KEYS.forEach { put(it, "spo2") }
        WATER_KEYS.forEach { put(it, "water_ml") }
    }

    fun import(
        store: HealthStore,
        exportDir: File,
        source: String = "huawei-export",
        tzOffsetMinutes: Int? = null,
    ): ImportResult {
        if (!exportDir.isDirectory) {
            throw IllegalArgumentException(
                "${exportDir.path} is not a directory. Unzip the Huawei export and pass the folder path.",
            )
        }
        val jsonFiles = exportDir.walkTopDown()
            .filter { it.isFile && it.extension.equals("json", ignoreCase = true) }
            .sortedBy { it.path }
            .toList()
        if (jsonFiles.isEmpty()) {
            val result = ImportResult(adapter = "huawei", source = source)
            result.warn("no .json files found in the export directory")
            return result
        }
        // Read files here; a null text marks an unreadable file (reported as a warning).
        val documents = jsonFiles.map { file ->
            val text = try {
                file.readText(Charsets.UTF_8).removePrefix("\uFEFF")
            } catch (error: IOException) {
                null
            }
            file.name to text
        }
        return importDocuments(store, documents, source = source, tzOffsetMinutes = tzOffsetMinutes)
    }

    /**
     * Import JSON documents already read from the export (for example through
     * Android's Storage Access Framework). Each pair is `(display name, json text)`;
     * a null text marks an unreadable document and produces a warning.
     */
    fun importDocuments(
        store: HealthStore,
        documents: List<Pair<String, String?>>,
        source: String = "huawei-export",
        tzOffsetMinutes: Int? = null,
    ): ImportResult {
        val result = ImportResult(adapter = "huawei", source = source)
        if (documents.isEmpty()) {
            result.warn("no .json files found in the export directory")
            return result
        }

        val seenSleepSpans = HashSet<Triple<String, String, String>>()
        val seenWorkouts = HashSet<Pair<String, String>>()
        val unrecognized = LinkedHashMap<String, Int>()

        for ((documentName, documentText) in documents) {
            if (documentText == null) {
                result.skipped++
                result.warn("$documentName: cannot be read")
                continue
            }
            val root: JsonValue = try {
                MiniJson.parse(documentText)
            } catch (error: JsonParseException) {
                result.skipped++
                result.warn("$documentName: not valid JSON (${error.message})")
                continue
            }
            val records = root.asArr()?.items ?: continue

            for (recordValue in records) {
                val record = recordValue.asObj() ?: continue

                val samplePoints = record.field("samplePoints").asArr()
                if (samplePoints != null) {
                    for (pointValue in samplePoints.items) {
                        val point = pointValue.asObj() ?: continue
                        val key = point.field("key").asStr().orEmpty()
                        val start = point.field("startTime").asNum()
                        val end = point.field("endTime").asNum()
                        if (start == null) {
                            result.skipped++
                            continue
                        }

                        val sleepStage = SLEEP_KEYS[key]
                        if (sleepStage != null) {
                            if (end == null) {
                                result.skipped++
                                continue
                            }
                            val span = Triple(key, numberKey(start), numberKey(end))
                            if (!seenSleepSpans.add(span)) {
                                // The same span appears in several "Health detail" files.
                                continue
                            }
                            val startDt = try {
                                TimeUtil.epochToDateTime(start, tzOffsetMinutes)
                            } catch (error: DateTimeException) {
                                result.skipped++
                                continue
                            }
                            val endDt = try {
                                TimeUtil.epochToDateTime(end, tzOffsetMinutes)
                            } catch (error: DateTimeException) {
                                result.skipped++
                                continue
                            }
                            if (!endDt.isAfter(startDt)) {
                                result.skipped++
                                continue
                            }
                            store.upsertSleep(
                                SleepSession(source, TimeUtil.format(startDt), TimeUtil.format(endDt), sleepStage),
                            )
                            result.sleepSessions++
                            continue
                        }

                        val metric = KEY_TO_METRIC[key]
                        if (metric == null) {
                            val label = key.ifEmpty { "<missing key>" }
                            unrecognized[label] = (unrecognized[label] ?: 0) + 1
                            continue
                        }
                        val value = extractNumber(key, point.field("value"))
                        if (value == null) {
                            result.skipped++
                            continue
                        }
                        try {
                            val ts = TimeUtil.epochToTs(start, tzOffsetMinutes)
                            store.upsertMetric(
                                MetricSample(source, metric, ts, value, Metrics.requireImported(metric).unit),
                            )
                            result.metrics++
                        } catch (error: DateTimeException) {
                            result.skipped++
                        }
                    }
                    continue
                }

                // Activity record ("Motion path detail data" files).
                if (!record.field("sportType").isNull() && !record.field("startTime").isNull()) {
                    val start = record.field("startTime").asNum()
                    if (start == null) {
                        result.skipped++
                        continue
                    }
                    val end = record.field("endTime").asNum()
                    if (end == null) {
                        result.skipped++
                        continue
                    }
                    val startDt = try {
                        TimeUtil.epochToDateTime(start, tzOffsetMinutes)
                    } catch (error: DateTimeException) {
                        result.skipped++
                        continue
                    }
                    val endDt = try {
                        TimeUtil.epochToDateTime(end, tzOffsetMinutes)
                    } catch (error: DateTimeException) {
                        result.skipped++
                        continue
                    }
                    if (!endDt.isAfter(startDt)) {
                        result.skipped++
                        continue
                    }
                    val sport = record.field("sportType").asStr()?.trim()?.ifEmpty { null } ?: "unknown"
                    val startTs = TimeUtil.format(startDt)
                    if (!seenWorkouts.add(sport to startTs)) continue
                    val stepsValue = record.field("totalSteps").asNum()
                    val externalId = record.field("activityId").asStr() ?: record.field("id").asStr()
                    store.upsertWorkout(
                        Workout(
                            source = source,
                            externalId = externalId,
                            sport = sport,
                            startTs = startTs,
                            endTs = TimeUtil.format(endDt),
                            durationS = java.time.Duration.between(startDt, endDt).seconds,
                            distanceM = record.field("totalDistance").asNum(),
                            caloriesKcal = record.field("totalCalories").asNum(),
                            avgHr = record.field("avgHeartRate").asNum(),
                            maxHr = record.field("maxHeartRate").asNum(),
                            steps = stepsValue?.takeIf { it >= 0 && it <= Int.MAX_VALUE }?.toInt(),
                        ),
                    )
                    result.workouts++
                }
            }
        }

        if (unrecognized.isNotEmpty()) {
            val total = unrecognized.values.sum()
            val top = unrecognized.entries.sortedByDescending { it.value }.take(10)
                .joinToString(", ") { "${it.key} (${it.value})" }
            result.warn(
                "$total sample point(s) with keys this adapter does not understand yet were skipped: $top",
            )
        }
        return result
    }

    private fun numberKey(value: Double): String =
        if (value == Math.floor(value) && Math.abs(value) < 1e15) value.toLong().toString() else value.toString()

    private fun extractNumber(key: String, raw: JsonValue?): Double? {
        if (raw == null || raw is JsonValue.Null) return null
        if (raw is JsonValue.Num) return raw.value
        if (raw is JsonValue.Str) {
            val text = raw.value.trim()
            text.toDoubleOrNull()?.takeIf { it.isFinite() }?.let { return it }
            val decoded = try {
                MiniJson.parse(text)
            } catch (error: JsonParseException) {
                return null
            }
            if (decoded is JsonValue.Obj) {
                val fieldName = JSON_VALUE_FIELD[key] ?: return null
                return decoded.field(fieldName).asNum()
            }
            return (decoded as? JsonValue.Num)?.value
        }
        if (raw is JsonValue.Obj) {
            val fieldName = JSON_VALUE_FIELD[key] ?: return null
            return raw.field(fieldName).asNum()
        }
        return null
    }
}
