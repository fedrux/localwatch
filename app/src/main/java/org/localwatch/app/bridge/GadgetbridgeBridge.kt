package org.localwatch.app.bridge

import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.DailyTotals
import nodomain.freeyourgadget.gadgetbridge.util.SleepRangeUtils
import org.localwatch.core.HealthStore
import org.localwatch.core.MetricSample
import org.localwatch.core.SleepSession
import org.localwatch.core.SleepStage
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.GregorianCalendar

/**
 * Bridge between Gadgetbridge's on-device database (the data synced from the watch
 * over Bluetooth) and the canonical LocalWatch store.
 *
 * Everything stays on the phone: Gadgetbridge syncs the watch, this bridge copies
 * recent samples into the encrypted LocalWatch database when the user opens the
 * LocalWatch screen. No network access is involved.
 */
object GadgetbridgeBridge {
    private const val DEFAULT_DAYS = 30
    private const val SOURCE_PREFIX = "gadgetbridge"
    private val FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")

    /**
     * Copy the last [days] days of data from every known Gadgetbridge device into [store].
     * Returns a short user-facing notice, or null when there is nothing to say.
     */
    fun sync(store: HealthStore, days: Int = DEFAULT_DAYS): String? {
        var metrics = 0
        var sleeps = 0
        var devicesWithData = 0
        var lastError: String? = null
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val fromDate = today.minusDays((days - 1).toLong())
        val fromSec = fromDate.atStartOfDay(zone).toEpochSecond()
        val toSec = today.plusDays(1).atStartOfDay(zone).toEpochSecond()
        val fromMs = fromSec * 1000L
        val toMs = toSec * 1000L

        GBApplication.acquireDbReadOnly().use { db ->
            val devices = GBApplication.app().deviceManager.devices
            for (device in devices) {
                val coordinator = device.deviceCoordinator
                val source = "$SOURCE_PREFIX:${device.address}"
                var deviceCount = 0
                var deviceSleeps = 0
                try {
                    // Daily totals from Gadgetbridge: steps and distance (cm -> metres).
                    var date = fromDate
                    while (!date.isAfter(today)) {
                        val calendar = GregorianCalendar.from(date.atTime(LocalTime.NOON).atZone(zone))
                        val totals = DailyTotals.getDailyTotalsForDevice(device, calendar, db)
                        val ts = "${date}T23:59:00"
                        if (totals.steps > 0) {
                            store.upsertMetric(MetricSample(source, "steps", ts, totals.steps.toDouble(), "steps"))
                            deviceCount++
                        }
                        if (totals.distance > 0) {
                            store.upsertMetric(MetricSample(source, "distance_m", ts, totals.distance * 0.01, "m"))
                            deviceCount++
                        }
                        date = date.plusDays(1)
                    }

                    // Heart rate samples (ActivitySample timestamps are epoch seconds).
                    val provider = coordinator.getSampleProvider(device, db.daoSession)
                    if (provider != null) {
                        for (sample in provider.getAllActivitySamples(fromSec.toInt(), toSec.toInt())) {
                            val heartRate = sample.heartRate
                            if (heartRate in 25..250) {
                                store.upsertMetric(
                                    MetricSample(
                                        source,
                                        "heart_rate",
                                        formatSeconds(sample.timestamp.toLong(), zone),
                                        heartRate.toDouble(),
                                        "bpm",
                                    ),
                                )
                                deviceCount++
                            }
                        }
                    }

                    // Resting heart rate (TimeSample timestamps are epoch milliseconds).
                    coordinator.getHeartRateRestingSampleProvider(device, db.daoSession)
                        ?.getAllSamples(fromMs, toMs)
                        ?.forEach { sample ->
                            val heartRate = sample.heartRate
                            if (heartRate in 25..250) {
                                store.upsertMetric(
                                    MetricSample(source, "resting_heart_rate", formatMillis(sample.timestamp, zone), heartRate.toDouble(), "bpm"),
                                )
                                deviceCount++
                            }
                        }

                    // Blood oxygen (SpO2).
                    coordinator.getSpo2SampleProvider(device, db.daoSession)
                        ?.getAllSamples(fromMs, toMs)
                        ?.forEach { sample ->
                            val value = sample.spo2
                            if (value in 50..100) {
                                store.upsertMetric(
                                    MetricSample(source, "spo2", formatMillis(sample.timestamp, zone), value.toDouble(), "%"),
                                )
                                deviceCount++
                            }
                        }

                    // Stress score.
                    coordinator.getStressSampleProvider(device, db.daoSession)
                        ?.getAllSamples(fromMs, toMs)
                        ?.forEach { sample ->
                            val value = sample.stress
                            if (value in 1..100) {
                                store.upsertMetric(
                                    MetricSample(source, "stress", formatMillis(sample.timestamp, zone), value.toDouble(), "score"),
                                )
                                deviceCount++
                            }
                        }

                    // Sleep: convert each sleep session into stage spans.
                    val sleepProvider = coordinator.getSleepSessionProvider(device, db.daoSession)
                    val seen = HashSet<Triple<String, String, SleepStage>>()
                    date = fromDate
                    while (!date.isAfter(today)) {
                        val dayEnd = date.atTime(LocalTime.MAX).atZone(zone).toEpochSecond().toInt()
                        val range = SleepRangeUtils.getSleepRange(dayEnd)
                        for (session in sleepProvider.getSleepSessionsCenteredIn(range[0], range[1])) {
                            for (stage in session.stages) {
                                val mapped = mapStage(stage.kind) ?: continue
                                if (stage.endTime <= stage.startTime) continue
                                val startTs = formatMillis(stage.startTime, zone)
                                val endTs = formatMillis(stage.endTime, zone)
                                if (!seen.add(Triple(startTs, endTs, mapped))) continue
                                store.upsertSleep(SleepSession(source, startTs, endTs, mapped))
                                deviceSleeps++
                            }
                        }
                        date = date.plusDays(1)
                    }
                } catch (error: Exception) {
                    lastError = error.message ?: error.javaClass.simpleName
                }
                metrics += deviceCount
                sleeps += deviceSleeps
                if (deviceCount > 0 || deviceSleeps > 0) devicesWithData++
            }
        }

        if (metrics == 0 && sleeps == 0) {
            return lastError?.let { "Gadgetbridge: nessun dato letto ($it)" }
        }
        return buildString {
            append("Da Gadgetbridge ($devicesWithData dispositivi): $metrics campioni, $sleeps fasi di sonno")
            if (lastError != null) append(" · avviso: $lastError")
        }
    }

    private fun mapStage(kind: ActivityKind): SleepStage? = when (kind) {
        ActivityKind.DEEP_SLEEP -> SleepStage.DEEP
        ActivityKind.LIGHT_SLEEP, ActivityKind.SLEEP_ANY -> SleepStage.LIGHT
        ActivityKind.REM_SLEEP -> SleepStage.REM
        ActivityKind.AWAKE_SLEEP -> SleepStage.AWAKE
        else -> null
    }

    private fun formatSeconds(epochSeconds: Long, zone: ZoneId): String =
        Instant.ofEpochSecond(epochSeconds).atZone(zone).toLocalDateTime().format(FORMAT)

    private fun formatMillis(epochMillis: Long, zone: ZoneId): String =
        Instant.ofEpochMilli(epochMillis).atZone(zone).toLocalDateTime().format(FORMAT)
}
