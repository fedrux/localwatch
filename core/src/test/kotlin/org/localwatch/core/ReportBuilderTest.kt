package org.localwatch.core

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.localwatch.core.analytics.Analytics
import org.localwatch.core.report.ReportBuilder

class ReportBuilderTest {
    private fun demoStore(): InMemoryHealthStore {
        val store = InMemoryHealthStore()
        for (day in 1..10) {
            val date = "2026-12-${day.toString().padStart(2, '0')}"
            val steps = 6000.0 + day * 300
            store.upsertMetric(MetricSample("test", "steps", "${date}T21:00:00", steps, "steps"))
            store.upsertMetric(MetricSample("test", "calories", "${date}T21:00:00", steps * 0.04 + 200, "kcal"))
            store.upsertMetric(MetricSample("test", "heart_rate", "${date}T08:00:00", 60.0 + day, "bpm"))
            store.upsertMetric(MetricSample("test", "resting_heart_rate", "${date}T07:00:00", 55.0 + day * 0.2, "bpm"))
            store.upsertMetric(MetricSample("test", "spo2", "${date}T03:00:00", 96.5 + (day % 3) * 0.3, "%"))
            store.upsertMetric(MetricSample("test", "stress", "${date}T15:00:00", 50.0 - day.toDouble(), "score"))
        }
        store.upsertSleep(SleepSession("test", "2026-12-01T23:00:00", "2026-12-01T23:30:00", SleepStage.LIGHT))
        store.upsertSleep(SleepSession("test", "2026-12-01T23:30:00", "2026-12-02T00:30:00", SleepStage.DEEP))
        store.upsertSleep(SleepSession("test", "2026-12-02T00:30:00", "2026-12-02T01:30:00", SleepStage.REM))
        store.upsertSleep(SleepSession("test", "2026-12-02T01:30:00", "2026-12-02T02:00:00", SleepStage.AWAKE))
        store.upsertWorkout(
            Workout(
                source = "test",
                sport = "OUTDOOR_RUN",
                startTs = "2026-12-03T18:00:00",
                endTs = "2026-12-03T18:45:00",
                durationS = 2700L,
                distanceM = 7400.0,
                caloriesKcal = 520.0,
                avgHr = 148.0,
                maxHr = 172.0,
            ),
        )
        return store
    }

    @Test
    fun `builds a self-contained offline report with no active or remote content`() {
        val store = demoStore()
        val summary = Analytics.buildSummary(store)

        val html = ReportBuilder.build(summary, Analytics.correlations(summary.daily), generatedAt = "2026-12-31 10:00")

        assertTrue(html.startsWith("<!DOCTYPE html>"))
        assertTrue(html.contains("Content-Security-Policy"))
        assertTrue(html.contains("default-src 'none'; style-src 'unsafe-inline'"))
        assertTrue(html.contains("Report locale"))
        assertTrue(html.contains("Passi per giorno"))
        assertTrue(html.contains("<h2>Sonno</h2>"))
        assertTrue(html.contains("<h2>Allenamenti</h2>"))
        assertTrue(html.contains("Correlazioni tra metriche giornaliere"))
        assertTrue(html.contains("Copertura dei dati"))
        assertTrue(html.contains("Outdoor run"))
        assertTrue(html.contains("<svg"))

        val lower = html.lowercase()
        assertFalse(lower.contains("<script"))
        assertFalse(lower.contains("javascript:"))
        assertFalse(lower.contains("onload="))
        assertFalse(lower.contains("onerror="))
        assertFalse(html.contains("src="))
        assertFalse(html.contains("href="))
        assertFalse(html.contains("url("))
        val withoutNamespace = html.replace("http://www.w3.org/2000/svg", "")
        assertFalse(withoutNamespace.contains("http://"), "report must not reference http resources")
        assertFalse(withoutNamespace.contains("https://"), "report must not reference https resources")
    }

    @Test
    fun `escapes untrusted strings coming from imported data`() {
        val store = InMemoryHealthStore()
        store.upsertMetric(MetricSample("x", "steps", "2026-12-01T21:00:00", 1000.0, "steps"))
        store.upsertWorkout(
            Workout(
                source = "x",
                sport = "<img src=x onerror=alert(1)>",
                startTs = "2026-12-01T18:00:00",
                endTs = "2026-12-01T18:30:00",
                durationS = 1800L,
            ),
        )

        val html = ReportBuilder.build(Analytics.buildSummary(store), emptyList(), generatedAt = "2026-12-31 10:00")

        assertFalse(html.contains("<img src=x"))
        assertTrue(html.contains("&lt;img src=x onerror=alert(1)&gt;"))
    }

    @Test
    fun `handles empty data with a valid offline document`() {
        val html = ReportBuilder.build(Analytics.buildSummary(InMemoryHealthStore()), emptyList(), generatedAt = "2026-12-31 10:00")

        assertTrue(html.contains("Nessun dato"))
        assertTrue(html.contains("Content-Security-Policy"))
        assertFalse(html.lowercase().contains("<script"))
    }
}
