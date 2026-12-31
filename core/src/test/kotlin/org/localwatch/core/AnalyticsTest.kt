package org.localwatch.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.localwatch.core.analytics.Analytics

class AnalyticsTest {
    private val source = "test"

    private fun sample(metric: String, ts: String, value: Double): MetricSample =
        MetricSample(source, metric, ts, value, Metrics.requireImported(metric).unit)

    private fun sleep(start: String, end: String, stage: SleepStage): SleepSession =
        SleepSession(source, start, end, stage)

    @Test
    fun `aggregates additive metrics with sum and gauges with mean`() {
        val store = InMemoryHealthStore()
        store.upsertMetric(sample("steps", "2026-12-01T09:00:00", 4000.0))
        store.upsertMetric(sample("steps", "2026-12-01T21:00:00", 5000.0))
        store.upsertMetric(sample("heart_rate", "2026-12-01T08:00:00", 60.0))
        store.upsertMetric(sample("heart_rate", "2026-12-01T12:00:00", 80.0))

        val series = Analytics.dailySeries(store)

        val steps = series.getValue("steps").getValue("2026-12-01")
        assertEquals(9000.0, steps.value)
        assertEquals(2, steps.count)
        assertEquals(4000.0, steps.min)
        assertEquals(5000.0, steps.max)

        val heartRate = series.getValue("heart_rate").getValue("2026-12-01")
        assertEquals(70.0, heartRate.value)
        assertEquals(2, heartRate.count)
        assertEquals(60.0, heartRate.min)
        assertEquals(80.0, heartRate.max)
    }

    @Test
    fun `sleep nights compute stages, efficiency and derived daily sleep`() {
        val store = InMemoryHealthStore()
        store.upsertSleep(sleep("2026-12-01T23:00:00", "2026-12-01T23:30:00", SleepStage.LIGHT))
        store.upsertSleep(sleep("2026-12-01T23:30:00", "2026-12-02T00:30:00", SleepStage.DEEP))
        store.upsertSleep(sleep("2026-12-02T00:30:00", "2026-12-02T01:30:00", SleepStage.REM))
        store.upsertSleep(sleep("2026-12-02T01:30:00", "2026-12-02T02:00:00", SleepStage.AWAKE))

        val summary = Analytics.buildSummary(store)

        assertEquals(1, summary.sleepNights.size)
        val night = summary.sleepNights.single()
        assertEquals("2026-12-01", night.date)
        assertEquals(30.0, night.lightMin)
        assertEquals(60.0, night.deepMin)
        assertEquals(60.0, night.remMin)
        assertEquals(30.0, night.awakeMin)
        assertEquals(150.0, night.asleepMin)
        assertEquals(180.0, night.inBedMin)
        assertEquals(150.0 / 180.0, night.efficiency, 1e-9)
        assertEquals(150.0, summary.daily.getValue("sleep_minutes").getValue("2026-12-01"))
        assertEquals("2026-12-01", summary.firstDate)
        assertEquals("2026-12-01", summary.lastDate)
    }

    @Test
    fun `workouts become derived daily metrics and are listed newest first`() {
        val store = InMemoryHealthStore()
        store.upsertMetric(sample("steps", "2026-12-01T21:00:00", 5000.0))
        store.upsertWorkout(
            Workout(
                source = source,
                sport = "OUTDOOR_RUN",
                startTs = "2026-12-01T18:00:00",
                endTs = "2026-12-01T18:45:00",
                durationS = 2700L,
                distanceM = 7400.0,
            ),
        )
        store.upsertWorkout(
            Workout(
                source = source,
                sport = "OUTDOOR_WALK",
                startTs = "2026-12-03T09:00:00",
                endTs = "2026-12-03T10:00:00",
                durationS = 3600L,
            ),
        )

        val summary = Analytics.buildSummary(store)

        assertEquals(listOf("OUTDOOR_WALK", "OUTDOOR_RUN"), summary.workouts.map { it.sport })
        assertEquals(45.0, summary.daily.getValue("workout_minutes").getValue("2026-12-01"))
        assertEquals(60.0, summary.daily.getValue("workout_minutes").getValue("2026-12-03"))
        assertEquals(1.0, summary.daily.getValue("workout_count").getValue("2026-12-01"))
        assertEquals("2026-12-01", summary.firstDate)
        assertEquals("2026-12-03", summary.lastDate)
    }

    @Test
    fun `pearson correlation known values and edge cases`() {
        assertEquals(1.0, Analytics.pearson(listOf(1.0, 2.0, 3.0), listOf(2.0, 4.0, 6.0))!!, 1e-9)
        assertEquals(-1.0, Analytics.pearson(listOf(1.0, 2.0, 3.0), listOf(6.0, 4.0, 2.0))!!, 1e-9)
        assertNull(Analytics.pearson(listOf(1.0, 1.0, 1.0), listOf(1.0, 2.0, 3.0)))
        assertNull(Analytics.pearson(listOf(1.0), listOf(1.0)))
        assertNull(Analytics.pearson(listOf(1.0, 2.0), listOf(1.0, 2.0, 3.0)))
    }

    @Test
    fun `correlations require a minimum number of common days and are sorted by strength`() {
        val daily = mapOf(
            "a" to (1..6).associate { "2026-12-0$it" to it.toDouble() },
            "b" to (1..6).associate { "2026-12-0$it" to it.toDouble() * 2.0 + 1.0 },
            "c" to (1..6).associate { "2026-12-0$it" to 10.0 - it.toDouble() },
            "d" to mapOf(
                "2026-12-01" to 1.0,
                "2026-12-02" to 5.0,
                "2026-12-03" to 2.0,
                "2026-12-04" to 8.0,
            ),
        )

        val results = Analytics.correlations(daily, minPairs = 5)

        assertEquals(3, results.size)
        val pairNames = results.map { setOf(it.metricA, it.metricB) }.toSet()
        assertTrue(setOf("a", "d") !in pairNames, "pairs with fewer than minPairs days must be skipped")
        val ab = results.first { setOf(it.metricA, it.metricB) == setOf("a", "b") }
        assertEquals(1.0, ab.r, 1e-9)
        assertEquals(6, ab.n)
        assertEquals("strong positive", ab.strength)
        val ac = results.first { setOf(it.metricA, it.metricB) == setOf("a", "c") }
        assertEquals(-1.0, ac.r, 1e-9)
        assertEquals("strong negative", ac.strength)
        // sorted by absolute r descending: all are 1.0 here, so just check ordering is stable
        assertTrue(results.zipWithNext().all { (left, right) -> kotlin.math.abs(left.r) >= kotlin.math.abs(right.r) })
    }
}
