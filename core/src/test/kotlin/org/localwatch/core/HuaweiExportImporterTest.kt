package org.localwatch.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.localwatch.core.importer.HuaweiExportImporter
import java.io.File
import java.time.Instant

class HuaweiExportImporterTest {
    @TempDir
    lateinit var tempDir: File

    private fun epoch(iso: String): Long = Instant.parse(iso).epochSecond

    private fun writeExport(): File {
        val exportDir = File(tempDir, "export").also { it.mkdirs() }
        val hr = epoch("2026-12-01T08:00:00Z")
        val stress = epoch("2026-12-01T15:00:00Z")
        val spo2 = epoch("2026-12-01T03:00:00Z")
        val water = epoch("2026-12-01T12:00:00Z")
        val rhr = epoch("2026-12-01T07:00:00Z")
        val sleepLightStart = epoch("2026-12-01T23:00:00Z")
        val sleepDeepStart = epoch("2026-12-01T23:30:00Z")
        val sleepDeepEnd = epoch("2026-12-02T00:00:00Z")

        val health = """[
          {"samplePoints": [
            {"key": "DATA_POINT_DYNAMIC_HEARTRATE", "value": "72", "startTime": ${hr}000, "endTime": ${hr}000},
            {"key": "STRESS_DATA", "value": "{\"score\": 42}", "startTime": $stress, "endTime": $stress},
            {"key": "BLOOD_OXYGEN_SATURATION", "value": {"avgSaturation": 97}, "startTime": $spo2, "endTime": $spo2},
            {"key": "DRINK_WATER", "value": "{\"drinkWater\": 250}", "startTime": $water, "endTime": $water},
            {"key": "RESTING_HEART_RATE", "value": 58, "startTime": $rhr, "endTime": $rhr},
            {"key": "PROFESSIONAL_SLEEP_SHALLOW", "value": "", "startTime": $sleepLightStart, "endTime": $sleepDeepStart},
            {"key": "PROFESSIONAL_SLEEP_DEEP", "value": "", "startTime": $sleepDeepStart, "endTime": $sleepDeepEnd},
            {"key": "SLEEP_RECORD", "value": "{}", "startTime": $sleepLightStart, "endTime": $sleepDeepEnd}
          ]}
        ]"""
        File(exportDir, "Health detail data 2026-12-01.json").writeText(health)
        // The same "Health detail" content also appears in other files of a real export.
        File(exportDir, "Health detail data 2026-12-02.json").writeText("\uFEFF$health")

        val runStart = epoch("2026-12-01T18:00:00Z")
        val runEnd = epoch("2026-12-01T18:45:00Z")
        val motion = """[
          {"sportType": "OUTDOOR_RUN", "startTime": $runStart, "endTime": $runEnd,
           "totalDistance": 7400, "totalCalories": 520, "totalSteps": 5200,
           "avgHeartRate": 148, "maxHeartRate": 172, "activityId": "abc"}
        ]"""
        File(exportDir, "Motion path detail data.json").writeText(motion)

        File(exportDir, "broken.json").writeText("{not json")
        File(exportDir, "ignored.xlsx").writeText("not a json file")

        val nested = File(exportDir, "nested").also { it.mkdirs() }
        File(nested, "Motion path detail data copy.json").writeText(motion)
        return exportDir
    }

    @Test
    fun `imports health detail, sleep stages and workouts`() {
        val exportDir = writeExport()
        val store = InMemoryHealthStore()

        val result = HuaweiExportImporter.import(store, exportDir, tzOffsetMinutes = 0)

        assertEquals("huawei", result.adapter)
        assertEquals("huawei-export", result.source)

        val samples = store.metricSamples().associateBy { it.metric }
        assertEquals(5, samples.size)
        assertEquals(72.0, samples.getValue("heart_rate").value)
        assertEquals("2026-12-01T08:00:00", samples.getValue("heart_rate").ts)
        assertEquals(42.0, samples.getValue("stress").value)
        assertEquals(97.0, samples.getValue("spo2").value)
        assertEquals(250.0, samples.getValue("water_ml").value)
        assertEquals(58.0, samples.getValue("resting_heart_rate").value)
        assertEquals("bpm", samples.getValue("heart_rate").unit)
        assertEquals("score", samples.getValue("stress").unit)

        val sleeps = store.sleepSessions().sortedBy { it.startTs }
        assertEquals(2, sleeps.size)
        assertEquals(SleepStage.LIGHT, sleeps[0].stage)
        assertEquals("2026-12-01T23:00:00", sleeps[0].startTs)
        assertEquals("2026-12-01T23:30:00", sleeps[0].endTs)
        assertEquals(SleepStage.DEEP, sleeps[1].stage)
        assertEquals("2026-12-02T00:00:00", sleeps[1].endTs)

        val workout = store.workouts().single()
        assertEquals("OUTDOOR_RUN", workout.sport)
        assertEquals("abc", workout.externalId)
        assertEquals("2026-12-01T18:00:00", workout.startTs)
        assertEquals("2026-12-01T18:45:00", workout.endTs)
        assertEquals(2700L, workout.durationS)
        assertEquals(7400.0, workout.distanceM)
        assertEquals(520.0, workout.caloriesKcal)
        assertEquals(148.0, workout.avgHr)
        assertEquals(172.0, workout.maxHr)
        assertEquals(5200, workout.steps)

        assertEquals(1, result.skipped)
        assertTrue(result.warnings.any { "broken.json" in it })
        assertTrue(result.warnings.any { "SLEEP_RECORD" in it })
        assertNotNull(result.summaryLine())
    }

    @Test
    fun `is idempotent when the same export is imported twice`() {
        val exportDir = writeExport()
        val store = InMemoryHealthStore()

        HuaweiExportImporter.import(store, exportDir, tzOffsetMinutes = 0)
        val sizes = Triple(store.metricSamples().size, store.sleepSessions().size, store.workouts().size)
        HuaweiExportImporter.import(store, exportDir, tzOffsetMinutes = 0)

        assertEquals(sizes, Triple(store.metricSamples().size, store.sleepSessions().size, store.workouts().size))
        assertEquals(5, sizes.first)
        assertEquals(2, sizes.second)
        assertEquals(1, sizes.third)
    }

    @Test
    fun `applies the timezone offset to epoch timestamps`() {
        val exportDir = writeExport()
        val store = InMemoryHealthStore()

        HuaweiExportImporter.import(store, exportDir, tzOffsetMinutes = 60)

        val heartRate = store.metricSamples().first { it.metric == "heart_rate" }
        assertEquals("2026-12-01T09:00:00", heartRate.ts)
        val deepSleep = store.sleepSessions().first { it.stage == SleepStage.DEEP }
        assertEquals("2026-12-02T00:30:00", deepSleep.startTs)
        assertEquals("2026-12-02T01:00:00", deepSleep.endTs)
    }

    @Test
    fun `imports documents provided in memory and reports unreadable ones`() {
        val store = InMemoryHealthStore()
        val hr = epoch("2026-12-01T08:00:00Z")
        val health = """[{"samplePoints": [{"key": "DYNAMIC_HEART_RATE", "value": 71, "startTime": $hr, "endTime": $hr}]}]"""

        val result = HuaweiExportImporter.importDocuments(
            store,
            listOf("health.json" to health, "unreadable.json" to null, "bad.json" to "{"),
            tzOffsetMinutes = 0,
        )

        assertEquals(1, result.metrics)
        assertEquals(2, result.skipped)
        assertTrue(result.warnings.any { "unreadable.json" in it && "cannot be read" in it })
        assertTrue(result.warnings.any { "bad.json" in it && "not valid JSON" in it })
        assertEquals(71.0, store.metricSamples().single().value)
        assertEquals("2026-12-01T08:00:00", store.metricSamples().single().ts)

        val empty = HuaweiExportImporter.importDocuments(InMemoryHealthStore(), emptyList())
        assertTrue(empty.warnings.any { "no .json files" in it })
    }

    @Test
    fun `warns on an empty export directory and rejects non-directories`() {
        val emptyDir = File(tempDir, "empty").also { it.mkdirs() }
        val result = HuaweiExportImporter.import(InMemoryHealthStore(), emptyDir)
        assertEquals(0, result.metrics)
        assertTrue(result.warnings.any { "no .json files" in it })

        val notADir = File(tempDir, "file.json").also { it.writeText("[]") }
        assertThrows(IllegalArgumentException::class.java) {
            HuaweiExportImporter.import(InMemoryHealthStore(), notADir)
        }
    }
}
