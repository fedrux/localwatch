package org.localwatch.core.importer

import org.localwatch.core.HealthStore
import org.localwatch.core.ImportResult
import org.localwatch.core.MetricSample
import org.localwatch.core.Metrics
import org.localwatch.core.TimeUtil

/**
 * Generic CSV importer.
 *
 * Expected header (case-insensitive, extra columns are ignored):
 * `metric,ts,value[,unit]`
 *
 * * `metric` - a canonical name from [Metrics.imported]
 * * `ts`     - `YYYY-MM-DD` or ISO-8601 date-time (naive = local time)
 * * `value`  - number (a decimal comma is accepted: `72,5`)
 * * `unit`   - optional; if present it must match the canonical unit
 *
 * Invalid rows are skipped and reported as warnings instead of aborting the
 * whole import.
 */
object CsvImporter {
    private val REQUIRED_COLUMNS = listOf("metric", "ts", "value")

    fun import(store: HealthStore, csvText: String, source: String = "localwatch-csv"): ImportResult {
        val result = ImportResult(adapter = "csv", source = source)
        val lines = csvText.removePrefix("\uFEFF").split(Regex("\r\n|\n|\r"))
        val headerLine = lines.firstOrNull { it.isNotBlank() }
            ?: throw IllegalArgumentException("CSV is empty")
        val header = parseLine(headerLine).map { it.trim().lowercase() }
        val missing = REQUIRED_COLUMNS.filter { it !in header }
        if (missing.isNotEmpty()) {
            throw IllegalArgumentException(
                "CSV is missing required column(s): ${missing.joinToString(", ")} " +
                    "(expected header: metric,ts,value[,unit])",
            )
        }
        val metricIndex = header.indexOf("metric")
        val tsIndex = header.indexOf("ts")
        val valueIndex = header.indexOf("value")
        val unitIndex = header.indexOf("unit")
        var headerSeen = false

        lines.forEachIndexed { index, line ->
            if (line.isBlank()) return@forEachIndexed
            if (!headerSeen) {
                headerSeen = true
                return@forEachIndexed
            }
            val lineNo = index + 1
            val cells = parseLine(line)
            val metric = cells.getOrNull(metricIndex)?.trim()?.lowercase().orEmpty()
            val spec = Metrics.imported.firstOrNull { it.name == metric }
            if (spec == null) {
                result.skipped++
                result.warn("line $lineNo: unknown metric '$metric'")
                return@forEachIndexed
            }
            val unit = cells.getOrNull(unitIndex)?.trim()?.ifEmpty { null } ?: spec.unit
            if (unit != spec.unit) {
                result.skipped++
                result.warn("line $lineNo: unit mismatch for $metric: got '$unit', expected '${spec.unit}'")
                return@forEachIndexed
            }
            val parsed = try {
                TimeUtil.normalizeTs(cells.getOrNull(tsIndex).orEmpty()) to parseNumber(cells.getOrNull(valueIndex).orEmpty())
            } catch (error: IllegalArgumentException) {
                result.skipped++
                result.warn("line $lineNo: ${error.message}")
                return@forEachIndexed
            }
            store.upsertMetric(MetricSample(source, metric, parsed.first, parsed.second, unit))
            result.metrics++
        }
        return result
    }

    private fun parseNumber(raw: String): Double {
        val text = raw.trim()
        if (text.isEmpty()) throw IllegalArgumentException("empty number")
        val normalized = if (',' in text && '.' !in text) text.replace(',', '.') else text
        return normalized.toDoubleOrNull()?.takeIf { it.isFinite() }
            ?: throw IllegalArgumentException("invalid number: '$raw'")
    }

    private fun parseLine(line: String): List<String> {
        val cells = ArrayList<String>()
        val current = StringBuilder()
        var inQuotes = false
        var index = 0
        while (index < line.length) {
            val ch = line[index]
            when {
                inQuotes && ch == '"' && index + 1 < line.length && line[index + 1] == '"' -> {
                    current.append('"')
                    index++
                }
                ch == '"' -> inQuotes = !inQuotes
                ch == ',' && !inQuotes -> {
                    cells.add(current.toString())
                    current.clear()
                }
                else -> current.append(ch)
            }
            index++
        }
        cells.add(current.toString())
        return cells
    }
}
