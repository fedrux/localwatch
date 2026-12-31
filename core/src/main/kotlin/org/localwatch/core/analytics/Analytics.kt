package org.localwatch.core.analytics

import org.localwatch.core.Aggregation
import org.localwatch.core.HealthStore
import org.localwatch.core.Metrics
import org.localwatch.core.SleepSession
import org.localwatch.core.SleepStage
import org.localwatch.core.TimeUtil
import org.localwatch.core.Workout
import kotlin.math.abs
import kotlin.math.sqrt

/** Aggregated value of one metric on one day. */
data class DayValue(
    val date: String,
    val value: Double,
    val count: Int,
    val min: Double,
    val max: Double,
)

/** Sleep stages grouped by the date the night started. */
data class SleepNight(
    val date: String,
    var lightMin: Double = 0.0,
    var deepMin: Double = 0.0,
    var remMin: Double = 0.0,
    var awakeMin: Double = 0.0,
    var unknownMin: Double = 0.0,
) {
    val asleepMin: Double get() = lightMin + deepMin + remMin

    val inBedMin: Double get() = asleepMin + awakeMin + unknownMin

    /** Time asleep divided by total recorded time (0..1). */
    val efficiency: Double get() = if (inBedMin > 0) asleepMin / inBedMin else 0.0
}

/**
 * Pairwise Pearson correlation between daily metric series.
 *
 * Correlation describes association, not causation: results are exploratory
 * hints, never medical advice.
 */
data class Correlation(val metricA: String, val metricB: String, val r: Double, val n: Int) {
    val strength: String
        get() {
            val magnitude = abs(r)
            val label = when {
                magnitude >= 0.7 -> "strong"
                magnitude >= 0.4 -> "moderate"
                magnitude >= 0.2 -> "weak"
                else -> "very weak"
            }
            return label + if (r >= 0) " positive" else " negative"
        }
}

data class Summary(
    val daily: Map<String, Map<String, Double>>,
    val dailyStats: Map<String, Map<String, DayValue>>,
    val sleepNights: List<SleepNight>,
    val workouts: List<Workout>,
    val firstDate: String?,
    val lastDate: String?,
)

object Analytics {
    const val DEFAULT_MIN_PAIRS = 5

    /** Sessions separated by more than this gap start a new sleep night. */
    const val MAX_SESSION_GAP_MINUTES = 120L

    /**
     * Aggregate metric samples per local day: additive metrics are summed,
     * gauge metrics are averaged. min/max always reflect the raw samples.
     */
    fun dailySeries(store: HealthStore): Map<String, Map<String, DayValue>> {
        val buckets = HashMap<String, HashMap<String, MutableList<Double>>>()
        for (sample in store.metricSamples()) {
            val date = sample.ts.take(10)
            buckets.getOrPut(sample.metric) { HashMap() }.getOrPut(date) { mutableListOf() }.add(sample.value)
        }
        val series = LinkedHashMap<String, Map<String, DayValue>>()
        for ((metric, byDate) in buckets.toSortedMap()) {
            val additive = Metrics.find(metric)?.aggregation == Aggregation.SUM
            val days = sortedMapOf<String, DayValue>()
            for ((date, values) in byDate.toSortedMap()) {
                val value = if (additive) values.sum() else values.average()
                days[date] = DayValue(date, value, values.size, values.min(), values.max())
            }
            series[metric] = days
        }
        return series
    }

    /**
     * Group sleep stage sessions into nights.
     *
     * Sessions that follow each other within [MAX_SESSION_GAP_MINUTES] belong
     * to the same night even when they cross midnight; the night is keyed by
     * the date the first session started.
     */
    fun sleepByDate(store: HealthStore): Map<String, SleepNight> {
        val nights = sortedMapOf<String, SleepNight>()
        val bySource = store.sleepSessions().groupBy { it.source }
        for (sessions in bySource.values) {
            val sorted = sessions.sortedWith(compareBy({ it.startTs }, { it.endTs }))
            var clusterStart: String? = null
            var clusterEnd: java.time.LocalDateTime? = null
            val current = ArrayList<SleepSession>()

            fun flush() {
                val date = clusterStart
                if (date == null || current.isEmpty()) return
                val night = nights.getOrPut(date) { SleepNight(date) }
                for (session in current) {
                    val minutes = TimeUtil.minutesBetween(session.startTs, session.endTs)
                    if (minutes <= 0) continue
                    when (session.stage) {
                        SleepStage.LIGHT -> night.lightMin += minutes
                        SleepStage.DEEP -> night.deepMin += minutes
                        SleepStage.REM -> night.remMin += minutes
                        SleepStage.AWAKE -> night.awakeMin += minutes
                        SleepStage.UNKNOWN -> night.unknownMin += minutes
                    }
                }
            }

            for (session in sorted) {
                val start = TimeUtil.parseTs(session.startTs)
                val end = TimeUtil.parseTs(session.endTs)
                if (!end.isAfter(start)) continue
                val activeEnd = clusterEnd
                if (activeEnd != null && !start.isAfter(activeEnd.plusMinutes(MAX_SESSION_GAP_MINUTES))) {
                    current.add(session)
                    if (end.isAfter(activeEnd)) clusterEnd = end
                } else {
                    flush()
                    current.clear()
                    current.add(session)
                    clusterStart = session.startTs.take(10)
                    clusterEnd = end
                }
            }
            flush()
        }
        return nights
    }

    /** Compute everything a dashboard or report needs in one pass. */
    fun buildSummary(store: HealthStore): Summary {
        val dailyStats = dailySeries(store)
        val daily = LinkedHashMap<String, Map<String, Double>>()
        for ((metric, days) in dailyStats) {
            val values = sortedMapOf<String, Double>()
            for ((date, day) in days) values[date] = day.value
            daily[metric] = values
        }

        val nights = sleepByDate(store).values.toList()
        if (nights.isNotEmpty() && "sleep_minutes" !in daily) {
            val derivedSleep = sortedMapOf<String, Double>()
            for (night in nights) {
                if (night.asleepMin > 0) derivedSleep[night.date] = night.asleepMin
            }
            daily["sleep_minutes"] = derivedSleep
        }

        val workouts = store.workouts().sortedByDescending { it.startTs }
        if (workouts.isNotEmpty()) {
            val minutesByDay = sortedMapOf<String, Double>()
            val countByDay = sortedMapOf<String, Double>()
            for (workout in workouts) {
                val day = workout.startTs.take(10)
                minutesByDay[day] = (minutesByDay[day] ?: 0.0) + (workout.durationS ?: 0L) / 60.0
                countByDay[day] = (countByDay[day] ?: 0.0) + 1.0
            }
            if ("workout_minutes" !in daily) daily["workout_minutes"] = minutesByDay
            if ("workout_count" !in daily) daily["workout_count"] = countByDay
        }

        val allDates = daily.values.flatMap { it.keys }
        return Summary(
            daily = daily,
            dailyStats = dailyStats,
            sleepNights = nights,
            workouts = workouts,
            firstDate = allDates.minOrNull(),
            lastDate = allDates.maxOrNull(),
        )
    }

    /** Pearson correlation coefficient, or null if undefined. */
    fun pearson(xs: List<Double>, ys: List<Double>): Double? {
        if (xs.size != ys.size || xs.size < 2) return null
        val n = xs.size
        val meanX = xs.sum() / n
        val meanY = ys.sum() / n
        var sxx = 0.0
        var syy = 0.0
        var sxy = 0.0
        for (index in 0 until n) {
            val dx = xs[index] - meanX
            val dy = ys[index] - meanY
            sxx += dx * dx
            syy += dy * dy
            sxy += dx * dy
        }
        if (sxx == 0.0 || syy == 0.0) return null
        return sxy / sqrt(sxx * syy)
    }

    /** All metric pairs with at least [minPairs] common days, strongest first. */
    fun correlations(daily: Map<String, Map<String, Double>>, minPairs: Int = DEFAULT_MIN_PAIRS): List<Correlation> {
        val results = ArrayList<Correlation>()
        val names = daily.keys.sorted()
        for (i in names.indices) {
            for (j in i + 1 until names.size) {
                val metricA = names[i]
                val metricB = names[j]
                val seriesA = daily.getValue(metricA)
                val seriesB = daily.getValue(metricB)
                val common = seriesA.keys.filter { it in seriesB }.sorted()
                if (common.size < minPairs) continue
                val r = pearson(common.map { seriesA.getValue(it) }, common.map { seriesB.getValue(it) }) ?: continue
                results.add(Correlation(metricA, metricB, r, common.size))
            }
        }
        return results.sortedByDescending { abs(it.r) }
    }
}
