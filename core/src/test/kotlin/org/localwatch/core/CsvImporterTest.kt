package org.localwatch.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.localwatch.core.importer.CsvImporter

class CsvImporterTest {
    @Test
    fun `imports valid rows and skips invalid ones with warnings`() {
        val store = InMemoryHealthStore()
        val csv = """
            metric,ts,value,unit
            heart_rate,2026-12-01T08:00:00,72,bpm
            heart_rate,2026-12-01T08:05:00,"72,5",
            steps,2026-12-01,8432,
            spo2,2026-12-01 03:00:00,97,
            stress,2026-12-01T15:00:00,40,score
            nope,2026-12-01T10:00:00,1,
            spo2,2026-12-01T03:10:00,97,bpm
            steps,2026-12-01T21:00:00,abc,
            steps,not-a-date,10,
        """.trimIndent()

        val result = CsvImporter.import(store, csv)

        assertEquals(5, result.metrics)
        assertEquals(4, result.skipped)
        assertEquals(4, result.warnings.size)
        assertTrue(result.warnings.any { "unknown metric 'nope'" in it })
        assertTrue(result.warnings.any { "unit mismatch for spo2" in it })
        assertTrue(result.warnings.any { "invalid number" in it })
        assertTrue(result.warnings.any { "invalid timestamp" in it })

        val samples = store.metricSamples().associateBy { it.metric to it.ts }
        assertEquals(5, samples.size)
        assertEquals(72.0, samples.getValue("heart_rate" to "2026-12-01T08:00:00").value)
        assertEquals(72.5, samples.getValue("heart_rate" to "2026-12-01T08:05:00").value)
        assertEquals(8432.0, samples.getValue("steps" to "2026-12-01T00:00:00").value)
        assertEquals(97.0, samples.getValue("spo2" to "2026-12-01T03:00:00").value)
        assertEquals(40.0, samples.getValue("stress" to "2026-12-01T15:00:00").value)
        assertEquals("steps", samples.getValue("steps" to "2026-12-01T00:00:00").unit)
        assertEquals("localwatch-csv", samples.getValue("steps" to "2026-12-01T00:00:00").source)
    }

    @Test
    fun `is idempotent and honours BOM, CRLF and extra columns`() {
        val store = InMemoryHealthStore()
        val csv = "\uFEFFmetric,ts,value,note\r\nsteps,2026-12-01,5000,hello\r\nsteps,2026-12-01,5000,again\r\n"

        val first = CsvImporter.import(store, csv, source = "my-csv")
        val second = CsvImporter.import(store, csv, source = "my-csv")

        assertEquals(2, first.metrics)
        assertEquals(2, second.metrics)
        assertEquals(1, store.metricSamples().size)
        assertEquals("my-csv", store.metricSamples().single().source)
        assertEquals(5000.0, store.metricSamples().single().value)
    }

    @Test
    fun `throws when required columns are missing or the file is empty`() {
        assertThrows(IllegalArgumentException::class.java) {
            CsvImporter.import(InMemoryHealthStore(), "metric,ts\nsteps,2026-12-01\n")
        }
        assertThrows(IllegalArgumentException::class.java) {
            CsvImporter.import(InMemoryHealthStore(), "   \n\n")
        }
    }

    @Test
    fun `supports quoted values containing commas`() {
        val store = InMemoryHealthStore()
        val csv = "metric,ts,value\n\"weight_kg\",\"2026-12-01T07:00:00\",\"81,4\"\n"
        val result = CsvImporter.import(store, csv)
        assertEquals(1, result.metrics)
        assertEquals(81.4, store.metricSamples().single().value)
    }
}
