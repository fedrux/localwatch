package org.localwatch.core.report

import org.localwatch.core.Metrics
import org.localwatch.core.analytics.Correlation
import org.localwatch.core.analytics.Summary
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/**
 * Generates a self-contained offline HTML report from the analytics summary.
 *
 * Privacy guarantees of the output:
 *
 * * no `<script>` at all, no event handlers, no external CSS, fonts, images or links;
 * * a Content-Security-Policy meta tag (`default-src 'none'; style-src 'unsafe-inline'`)
 *   that makes the browser refuse to load any remote resource;
 * * charts are plain inline SVG generated here;
 * * every dynamic string is HTML-escaped.
 */
object ReportBuilder {
    const val CSP = "default-src 'none'; style-src 'unsafe-inline'"
    private const val CHART_LIMIT = 90

    private data class ChartSpec(
        val metric: String,
        val kind: String,
        val title: String,
        val color: String,
        val digits: Int,
    )

    private val CHART_SPECS = listOf(
        ChartSpec("steps", "bars", "Passi per giorno", "#2563eb", 0),
        ChartSpec("resting_heart_rate", "line", "Frequenza cardiaca a riposo", "#dc2626", 0),
        ChartSpec("heart_rate", "line", "Frequenza cardiaca (media giornaliera)", "#ea580c", 0),
        ChartSpec("spo2", "line", "Ossigeno nel sangue (SpO2)", "#0d9488", 1),
        ChartSpec("stress", "line", "Punteggio stress", "#db2777", 0),
        ChartSpec("calories", "bars", "Calorie per giorno", "#ea580c", 0),
        ChartSpec("active_minutes", "line", "Minuti attivi", "#16a34a", 0),
        ChartSpec("hrv_ms", "line", "HRV (RMSSD)", "#7c3aed", 0),
        ChartSpec("weight_kg", "line", "Peso", "#475569", 1),
    )

    fun build(
        summary: Summary,
        correlations: List<Correlation>,
        title: String = "LocalWatch — Report locale",
        generatedAt: String = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")),
    ): String {
        val hasData = summary.daily.isNotEmpty() || summary.workouts.isNotEmpty() || summary.sleepNights.isNotEmpty()
        val body = if (!hasData) {
            "<section><h2>Nessun dato</h2><p class=\"empty\">Importa un export o un CSV nell'app, poi esporta di nuovo il report.</p></section>"
        } else {
            buildString {
                append(cards(summary))
                append(trends(summary))
                append(sleep(summary))
                append(workouts(summary))
                append(correlationsTable(correlations))
                append(coverage(summary))
            }
        }
        return buildString {
            append("<!DOCTYPE html>\n<html lang=\"it\">\n<head>\n<meta charset=\"utf-8\">\n")
            append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n")
            append("<meta http-equiv=\"Content-Security-Policy\" content=\"").append(CSP).append("\">\n")
            append("<title>").append(esc(title)).append("</title>\n")
            append("<style>").append(CSS).append("</style>\n</head>\n<body>\n<div class=\"wrap\">\n<header>\n")
            append("<h1>").append(esc(title)).append("</h1>\n")
            append("<p>Generato localmente il ").append(esc(generatedAt)).append(" · LocalWatch</p>\n")
            append("<span class=\"badge\">100% locale · nessun permesso INTERNET · nessuno script</span>\n")
            append("</header>\n").append(body)
            append("<footer>Questo file è stato generato da LocalWatch. Non contiene script e non può caricare risorse remote.</footer>\n")
            append("</div>\n</body>\n</html>\n")
        }
    }

    // ---------------------------------------------------------------- sections

    private fun cards(summary: Summary): String {
        val daily = summary.daily
        val dates = daily.values.flatMap { it.keys }.toSet()
        val distanceKm = summary.workouts.sumOf { it.distanceM ?: 0.0 } / 1000.0
        val cards = listOf(
            Triple("Giorni con dati", dates.size.toString(), "giorni con almeno un valore"),
            Triple("Passi", if (meanLast(daily, "steps") == null) "—" else fmt(meanLast(daily, "steps"), 0), "media giornaliera, ultimi 7 giorni"),
            Triple("Sonno", sleepAverage(summary), "ore dormite, ultime 7 notti"),
            Triple("FC a riposo", withUnit(fmt(meanLast(daily, "resting_heart_rate"), 0), "bpm"), "media, ultimi 7 giorni"),
            Triple("Ossigeno nel sangue", withUnit(fmt(meanLast(daily, "spo2"), 1), "%"), "media, ultimi 7 giorni"),
            Triple("Allenamenti", summary.workouts.size.toString(), String.format(Locale.ITALY, "%.1f km totali", distanceKm)),
        )
        return buildString {
            append("<div class=\"grid\">")
            for ((label, value, subtitle) in cards) {
                append("<div class=\"card\"><div class=\"card-label\">").append(esc(label)).append("</div>")
                append("<div class=\"card-value\">").append(esc(value)).append("</div>")
                append("<div class=\"card-sub\">").append(esc(subtitle)).append("</div></div>")
            }
            append("</div>")
        }
    }

    private fun trends(summary: Summary): String {
        val charts = buildString {
            for (spec in CHART_SPECS) {
                val series = summary.daily[spec.metric] ?: continue
                val points = series.entries.sortedBy { it.key }.takeLast(CHART_LIMIT).map { it.key to it.value }
                val svg = if (spec.kind == "bars") {
                    svgBars(points, Metrics.unit(spec.metric), spec.digits, spec.color)
                } else {
                    svgLine(points, Metrics.unit(spec.metric), spec.digits, spec.color)
                }
                append("<div class=\"chart\"><h3>").append(esc(spec.title)).append("</h3>")
                append("<div class=\"meta\">valore giornaliero · unità: ").append(esc(Metrics.unit(spec.metric)))
                append(" · ultimi ").append(points.size).append(" giorni</div>").append(svg).append("</div>")
            }
        }
        if (charts.isEmpty()) return ""
        return "<section><h2>Andamento</h2>$charts</section>"
    }

    private fun sleep(summary: Summary): String {
        val nights = summary.sleepNights
        if (nights.isEmpty()) return ""
        val total = nights.sumOf { it.inBedMin }.coerceAtLeast(1.0)
        val stages = listOf(
            Triple("Profondo", nights.sumOf { it.deepMin } / total, "#1d4ed8"),
            Triple("REM", nights.sumOf { it.remMin } / total, "#7c3aed"),
            Triple("Leggero", nights.sumOf { it.lightMin } / total, "#60a5fa"),
            Triple("Sveglio/altro", nights.sumOf { it.awakeMin + it.unknownMin } / total, "#f59e0b"),
        )
        val avgAsleepHours = nights.sumOf { it.asleepMin } / nights.size / 60.0
        val avgEfficiency = nights.sumOf { it.efficiency } / nights.size * 100.0
        val points = nights.takeLast(CHART_LIMIT).map { it.date to it.asleepMin / 60.0 }
        val chart = svgBars(points, "h", 1, "#7c3aed")
        return buildString {
            append("<section><h2>Sonno</h2>")
            append("<p class=\"note\">Media dormite: <strong>").append(fmt(avgAsleepHours, 1)).append(" h</strong> per notte · ")
            append("efficienza media: <strong>").append(fmt(avgEfficiency, 0)).append("%</strong> · ")
            append(nights.size).append(" notti registrate. Le percentuali si riferiscono a tutte le notti registrate.</p>")
            append("<div class=\"stack\" role=\"img\" aria-label=\"Ripartizione fasi del sonno\">")
            for ((_, ratio, color) in stages) {
                if (ratio > 0) append("<span style=\"width:").append(fmt(ratio * 100, 1)).append("%;background:").append(color).append("\"></span>")
            }
            append("</div><div class=\"legend\">")
            for ((name, ratio, color) in stages) {
                append("<span><i class=\"dot\" style=\"background:").append(color).append("\"></i>")
                append(esc(name)).append(" ").append(fmt(ratio * 100, 0)).append("%</span>")
            }
            append("</div>")
            append("<div class=\"chart\"><h3>Ore dormite per notte</h3><div class=\"meta\">ultime ").append(points.size).append(" notti</div>")
            append(chart).append("</div></section>")
        }
    }

    private fun workouts(summary: Summary): String {
        if (summary.workouts.isEmpty()) return ""
        return buildString {
            append("<section><h2>Allenamenti</h2><div class=\"table-wrap\"><table><thead><tr>")
            append("<th>Inizio</th><th>Sport</th><th class=\"num\">Durata</th><th class=\"num\">Distanza (km)</th>")
            append("<th class=\"num\">FC media</th><th class=\"num\">FC max</th><th class=\"num\">kcal</th></tr></thead><tbody>")
            for (workout in summary.workouts) {
                val durationText = workout.durationS?.let { seconds ->
                    val minutes = seconds / 60
                    if (minutes >= 60) "${minutes / 60}h ${minutes % 60}m" else "$minutes min"
                } ?: "—"
                append("<tr>")
                append("<td>").append(esc(workout.startTs.replace('T', ' ').take(16))).append("</td>")
                append("<td>").append(esc(prettySport(workout.sport))).append("</td>")
                append("<td class=\"num\">").append(esc(durationText)).append("</td>")
                append("<td class=\"num\">").append(fmt(workout.distanceM?.let { it / 1000.0 }, 2)).append("</td>")
                append("<td class=\"num\">").append(fmt(workout.avgHr, 0)).append("</td>")
                append("<td class=\"num\">").append(fmt(workout.maxHr, 0)).append("</td>")
                append("<td class=\"num\">").append(fmt(workout.caloriesKcal, 0)).append("</td>")
                append("</tr>")
            }
            append("</tbody></table></div></section>")
        }
    }

    private fun correlationsTable(items: List<Correlation>): String {
        if (items.isEmpty()) return ""
        return buildString {
            append("<section><h2>Correlazioni tra metriche giornaliere</h2>")
            append("<div class=\"table-wrap\"><table><thead><tr><th>Metrica A</th><th>Metrica B</th>")
            append("<th class=\"num\">r di Pearson</th><th class=\"num\">Giorni</th><th>Forza</th></tr></thead><tbody>")
            for (item in items.take(20)) {
                append("<tr>")
                append("<td>").append(esc(Metrics.label(item.metricA))).append("</td>")
                append("<td>").append(esc(Metrics.label(item.metricB))).append("</td>")
                append("<td class=\"num\">").append(String.format(Locale.ITALY, "%+.2f", item.r)).append("</td>")
                append("<td class=\"num\">").append(item.n).append("</td>")
                append("<td>").append(esc(strengthIt(item.r))).append("</td>")
                append("</tr>")
            }
            append("</tbody></table></div>")
            append("<p class=\"note\">Correlazione di Pearson sui valori giornalieri (somma per le metriche additive, media altrimenti), ")
            append("ordinate per forza decrescente. La correlazione descrive un'associazione, non una causa, e non è un consiglio medico.</p></section>")
        }
    }

    private fun coverage(summary: Summary): String {
        if (summary.dailyStats.isEmpty()) return ""
        return buildString {
            append("<section><h2>Copertura dei dati</h2><div class=\"table-wrap\"><table><thead><tr>")
            append("<th>Metrica</th><th>Unità</th><th class=\"num\">Giorni</th><th class=\"num\">Campioni</th>")
            append("<th>Primo giorno</th><th>Ultimo giorno</th></tr></thead><tbody>")
            for ((metric, days) in summary.dailyStats.entries.sortedBy { Metrics.label(it.key) }) {
                val dates = days.keys.sorted()
                if (dates.isEmpty()) continue
                val samples = days.values.sumOf { it.count }
                append("<tr>")
                append("<td>").append(esc(Metrics.label(metric))).append("</td>")
                append("<td>").append(esc(Metrics.unit(metric))).append("</td>")
                append("<td class=\"num\">").append(dates.size).append("</td>")
                append("<td class=\"num\">").append(samples).append("</td>")
                append("<td>").append(esc(dates.first())).append("</td>")
                append("<td>").append(esc(dates.last())).append("</td>")
                append("</tr>")
            }
            append("</tbody></table></div></section>")
        }
    }

    // ---------------------------------------------------------------- SVG charts

    private fun labelIndices(count: Int): List<Int> = when {
        count <= 0 -> emptyList()
        count <= 6 -> (0 until count).toList()
        else -> listOf(0, count / 4, count / 2, 3 * count / 4, count - 1).distinct().sorted()
    }

    private fun svgBars(points: List<Pair<String, Double>>, unit: String, digits: Int, color: String): String {
        if (points.isEmpty()) return ""
        val width = 760.0
        val height = 190.0
        val padL = 52.0
        val padR = 10.0
        val padT = 12.0
        val padB = 24.0
        val plotW = width - padL - padR
        val plotH = height - padT - padB
        val vmax = points.maxOf { it.second }
        val top = if (vmax > 0) vmax * 1.15 else 1.0
        val slot = plotW / points.size
        val barW = maxOf(1.2, slot * 0.7)
        val svg = StringBuilder()
        svg.append("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 ${width.toInt()} ${height.toInt()}\" width=\"100%\" height=\"${height.toInt()}\" role=\"img\" aria-label=\"Grafico a barre\">")
        for (fraction in listOf(0.0, 0.5, 1.0)) {
            val y = padT + plotH * (1 - fraction)
            svg.append("<line x1=\"").append(fmt1(padL)).append("\" y1=\"").append(fmt1(y)).append("\" x2=\"").append(fmt1(width - padR)).append("\" y2=\"").append(fmt1(y)).append("\" stroke=\"currentColor\" stroke-opacity=\"0.15\" stroke-width=\"1\"/>")
            svg.append("<text x=\"").append(fmt1(padL - 6)).append("\" y=\"").append(fmt1(y + 4)).append("\" text-anchor=\"end\" class=\"axis\">").append(esc(fmt(top * fraction, digits))).append("</text>")
        }
        points.forEachIndexed { index, (date, value) ->
            val barH = maxOf(0.0, value) / top * plotH
            val x = padL + index * slot + (slot - barW) / 2
            val y = padT + plotH - barH
            svg.append("<rect x=\"").append(fmt2(x)).append("\" y=\"").append(fmt2(y)).append("\" width=\"").append(fmt2(barW)).append("\" height=\"").append(fmt2(barH)).append("\" rx=\"1\" fill=\"").append(color).append("\"><title>").append(esc(date)).append(": ").append(esc(fmt(value, digits))).append(" ").append(esc(unit)).append("</title></rect>")
        }
        for (index in labelIndices(points.size)) {
            val x = padL + index * slot + slot / 2
            svg.append("<text x=\"").append(fmt1(x)).append("\" y=\"").append(fmt1(height - 6)).append("\" text-anchor=\"middle\" class=\"axis\">").append(esc(points[index].first.drop(5))).append("</text>")
        }
        svg.append("</svg>")
        return svg.toString()
    }

    private fun svgLine(points: List<Pair<String, Double>>, unit: String, digits: Int, color: String): String {
        if (points.isEmpty()) return ""
        val width = 760.0
        val height = 190.0
        val padL = 52.0
        val padR = 10.0
        val padT = 12.0
        val padB = 24.0
        val plotW = width - padL - padR
        val plotH = height - padT - padB
        val values = points.map { it.second }
        val vmin = values.min()
        val vmax = values.max()
        var span = vmax - vmin
        if (span == 0.0) span = maxOf(abs(vmax), 1.0) * 0.1
        val bottom = vmin - span * 0.12
        val top = vmax + span * 0.12
        val slot = plotW / points.size
        fun xOf(index: Int): Double = padL + (index + 0.5) * slot
        fun yOf(value: Double): Double = padT + plotH * (1 - (value - bottom) / (top - bottom))

        val svg = StringBuilder()
        svg.append("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 ${width.toInt()} ${height.toInt()}\" width=\"100%\" height=\"${height.toInt()}\" role=\"img\" aria-label=\"Grafico a linee\">")
        for (fraction in listOf(0.0, 0.5, 1.0)) {
            val y = padT + plotH * (1 - fraction)
            svg.append("<line x1=\"").append(fmt1(padL)).append("\" y1=\"").append(fmt1(y)).append("\" x2=\"").append(fmt1(width - padR)).append("\" y2=\"").append(fmt1(y)).append("\" stroke=\"currentColor\" stroke-opacity=\"0.15\" stroke-width=\"1\"/>")
            svg.append("<text x=\"").append(fmt1(padL - 6)).append("\" y=\"").append(fmt1(y + 4)).append("\" text-anchor=\"end\" class=\"axis\">").append(esc(fmt(bottom + (top - bottom) * fraction, digits))).append("</text>")
        }
        svg.append("<polyline points=\"")
        points.forEachIndexed { index, (_, value) ->
            if (index > 0) svg.append(' ')
            svg.append(fmt1(xOf(index))).append(',').append(fmt1(yOf(value)))
        }
        svg.append("\" fill=\"none\" stroke=\"").append(color).append("\" stroke-width=\"1.8\" stroke-linejoin=\"round\" stroke-linecap=\"round\"/>")
        val radius = if (points.size <= 45) "2.4" else "0"
        points.forEachIndexed { index, (date, value) ->
            svg.append("<circle cx=\"").append(fmt1(xOf(index))).append("\" cy=\"").append(fmt1(yOf(value))).append("\" r=\"").append(radius).append("\" fill=\"").append(color).append("\"><title>").append(esc(date)).append(": ").append(esc(fmt(value, digits))).append(" ").append(esc(unit)).append("</title></circle>")
        }
        for (index in labelIndices(points.size)) {
            svg.append("<text x=\"").append(fmt1(xOf(index))).append("\" y=\"").append(fmt1(height - 6)).append("\" text-anchor=\"middle\" class=\"axis\">").append(esc(points[index].first.drop(5))).append("</text>")
        }
        svg.append("</svg>")
        return svg.toString()
    }

    // ---------------------------------------------------------------- formatting helpers

    private fun esc(value: Any?): String = value.toString()
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#39;")

    private fun fmt(value: Double?, digits: Int): String = when {
        value == null -> "—"
        digits == 0 -> String.format(Locale.ITALY, "%,.0f", value)
        else -> String.format(Locale.ITALY, "%,.${digits}f", value)
    }

    private fun fmt1(value: Double): String = String.format(Locale.ROOT, "%.1f", value)

    private fun fmt2(value: Double): String = String.format(Locale.ROOT, "%.2f", value)

    private fun withUnit(value: String, unit: String): String = if (value == "—") value else "$value $unit"

    private fun meanLast(daily: Map<String, Map<String, Double>>, metric: String, days: Int = 7): Double? {
        val series = daily[metric] ?: return null
        val recent = series.entries.sortedBy { it.key }.takeLast(days).map { it.value }
        return if (recent.isEmpty()) null else recent.average()
    }

    private fun sleepAverage(summary: Summary): String {
        if (summary.sleepNights.isEmpty()) return "—"
        val recent = summary.sleepNights.takeLast(7)
        return fmt(recent.sumOf { it.asleepMin } / recent.size / 60.0, 1) + " h"
    }

    private fun prettySport(sport: String): String =
        sport.replace('_', ' ').lowercase(Locale.ITALY).replaceFirstChar { it.uppercase(Locale.ITALY) }

    private fun strengthIt(r: Double): String {
        val magnitude = abs(r)
        val label = when {
            magnitude >= 0.7 -> "forte"
            magnitude >= 0.4 -> "moderata"
            magnitude >= 0.2 -> "debole"
            else -> "molto debole"
        }
        return "$label ${if (r >= 0) "positiva" else "negativa"}"
    }

    private val CSS = """
* { box-sizing: border-box; }
:root { color-scheme: light dark; --bg:#f1f5f9; --card:#ffffff; --text:#0f172a; --muted:#64748b;
  --border:#e2e8f0; --accent:#2563eb; --chip:#e0e7ff; }
@media (prefers-color-scheme: dark) {
  :root { --bg:#0b1220; --card:#111a2e; --text:#e2e8f0; --muted:#94a3b8; --border:#1e293b;
    --accent:#60a5fa; --chip:#1e293b; }
}
body { margin:0; background:var(--bg); color:var(--text);
  font:15px/1.5 system-ui, -apple-system, "Segoe UI", Roboto, sans-serif; }
.wrap { max-width:1080px; margin:0 auto; padding:28px 18px 48px; }
header h1 { margin:0 0 4px; font-size:28px; letter-spacing:-0.02em; }
header p { margin:0; color:var(--muted); }
.badge { display:inline-block; margin-top:10px; padding:4px 10px; border-radius:999px;
  background:var(--chip); color:var(--accent); font-size:12px; font-weight:600; }
.grid { display:grid; grid-template-columns:repeat(auto-fit, minmax(150px, 1fr)); gap:12px; margin:22px 0; }
.card { background:var(--card); border:1px solid var(--border); border-radius:14px; padding:14px 16px; }
.card-label { font-size:12px; color:var(--muted); text-transform:uppercase; letter-spacing:.04em; }
.card-value { font-size:24px; font-weight:700; margin-top:4px; font-variant-numeric:tabular-nums; }
.card-sub { font-size:12px; color:var(--muted); }
section { background:var(--card); border:1px solid var(--border); border-radius:14px;
  padding:18px 20px; margin-top:18px; }
section h2 { margin:0 0 12px; font-size:18px; }
.chart { margin:8px 0 18px; }
.chart h3 { font-size:14px; margin:0 0 2px; font-weight:600; }
.chart .meta { color:var(--muted); font-size:12px; margin-bottom:4px; }
svg { display:block; overflow:visible; }
.axis { font-size:10px; fill:currentColor; opacity:.6; }
table { width:100%; border-collapse:collapse; font-size:13px; }
th, td { text-align:left; padding:8px 10px; border-bottom:1px solid var(--border); white-space:nowrap; }
th { color:var(--muted); font-weight:600; font-size:12px; text-transform:uppercase; letter-spacing:.03em; }
td.num, th.num { text-align:right; font-variant-numeric:tabular-nums; }
.table-wrap { overflow-x:auto; }
.note { color:var(--muted); font-size:12px; margin-top:10px; }
.stack { display:flex; height:14px; border-radius:999px; overflow:hidden; margin:6px 0 8px; }
.stack span { display:block; height:100%; }
.legend { display:flex; flex-wrap:wrap; gap:14px; font-size:12px; color:var(--muted); }
.dot { display:inline-block; width:10px; height:10px; border-radius:3px; margin-right:5px; vertical-align:-1px; }
.empty { color:var(--muted); }
footer { margin-top:26px; color:var(--muted); font-size:12px; text-align:center; }
@media print { body { background:#fff; } section, .card { break-inside:avoid; } }
""".trimIndent()
}
