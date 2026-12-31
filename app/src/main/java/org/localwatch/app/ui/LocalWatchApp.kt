package org.localwatch.app.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.localwatch.app.LocalWatchViewModel
import org.localwatch.core.Metrics
import org.localwatch.core.analytics.Correlation
import org.localwatch.core.analytics.Summary
import java.time.LocalDate
import java.util.Locale
import kotlin.math.abs

private sealed interface PendingBackup {
    data class Export(val uri: Uri) : PendingBackup

    data class Import(val uri: Uri) : PendingBackup
}

@Composable
fun LocalWatchTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    MaterialTheme(
        colorScheme = if (dark) {
            darkColorScheme(primary = Color(0xFF60A5FA))
        } else {
            lightColorScheme(primary = Color(0xFF2563EB))
        },
        content = content,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocalWatchApp(viewModel: LocalWatchViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var pendingBackup by remember { mutableStateOf<PendingBackup?>(null) }

    // Refresh (and pull new data from Gadgetbridge) every time the screen comes back to the foreground.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.refresh()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val openCsv = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importCsv(uri)
    }
    val openTree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) viewModel.importHuaweiTree(uri)
    }
    val createBackup = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        if (uri != null) pendingBackup = PendingBackup.Export(uri)
    }
    val openBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) pendingBackup = PendingBackup.Import(uri)
    }
    val createReport = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/html"),
    ) { uri ->
        if (uri != null) viewModel.exportReport(uri)
    }

    LocalWatchTheme {
        Scaffold(
            topBar = {
                TopAppBar(title = { Text("LocalWatch", fontWeight = FontWeight.Bold) })
            },
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    "100% locale · nessun permesso INTERNET · niente cloud",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                ) {
                    Button(
                        onClick = {
                            // Opens the embedded Gadgetbridge device/sync screen (same app, no separate launcher icon).
                            val intent = Intent().setClassName(
                                context.packageName,
                                "nodomain.freeyourgadget.gadgetbridge.activities.ControlCenterv2",
                            )
                            runCatching { context.startActivity(intent) }
                        },
                        enabled = !state.loading,
                    ) {
                        Text("Orologio e sincronizzazione")
                    }
                    OutlinedButton(onClick = { openTree.launch(null) }, enabled = !state.loading) {
                        Text("Importa export Huawei")
                    }
                    OutlinedButton(onClick = { openCsv.launch(arrayOf("*/*")) }, enabled = !state.loading) {
                        Text("Importa CSV")
                    }
                    OutlinedButton(
                        onClick = { createBackup.launch("localwatch-backup-${LocalDate.now()}.lwb") },
                        enabled = !state.loading,
                    ) {
                        Text("Backup .lwb")
                    }
                    OutlinedButton(onClick = { openBackup.launch(arrayOf("*/*")) }, enabled = !state.loading) {
                        Text("Ripristina .lwb")
                    }
                    OutlinedButton(
                        onClick = { createReport.launch("localwatch-report-${LocalDate.now()}.html") },
                        enabled = !state.loading,
                    ) {
                        Text("Esporta report HTML")
                    }
                }

                if (state.loading) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                state.error?.let { NoticeCard(text = it, isError = true, onDismiss = viewModel::clearNotice) }
                state.message?.let { NoticeCard(text = it, isError = false, onDismiss = viewModel::clearNotice) }

                val summary = state.summary
                if (summary == null || (summary.daily.isEmpty() && summary.workouts.isEmpty() && summary.sleepNights.isEmpty())) {
                    if (!state.loading) {
                        Text(
                            "Nessun dato ancora. Importa la cartella dell'export ufficiale Huawei (scompattata), " +
                                "un file CSV oppure ripristina un backup .lwb.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                } else {
                    Dashboard(summary, state.correlations)
                }

                Text(
                    "I dati restano su questo telefono nel database cifrato dell'app. Escono solo se li salvi tu: " +
                        "il backup .lwb è cifrato con la tua password, il report HTML è in chiaro.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(16.dp))
            }
        }

        pendingBackup?.let { pending ->
            PasswordDialog(
                pending = pending,
                onDismiss = { pendingBackup = null },
                onConfirm = { password ->
                    when (pending) {
                        is PendingBackup.Export -> viewModel.exportBackup(pending.uri, password)
                        is PendingBackup.Import -> viewModel.importBackup(pending.uri, password)
                    }
                    pendingBackup = null
                },
            )
        }
    }
}

@Composable
private fun PasswordDialog(
    pending: PendingBackup,
    onDismiss: () -> Unit,
    onConfirm: (CharArray) -> Unit,
) {
    var password by rememberSaveable { mutableStateOf("") }
    var confirm by rememberSaveable { mutableStateOf("") }
    val isExport = pending is PendingBackup.Export
    val valid = password.length >= 8 && (!isExport || password == confirm)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isExport) "Cifra il backup" else "Sblocca il backup") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (isExport) {
                        "Scegli una password di almeno 8 caratteri. Se la perdi, il backup è irrecuperabile. " +
                            "Il file viene cifrato sul telefono (AES-256-GCM) prima di essere salvato, quindi può " +
                            "stare anche in una cartella cloud."
                    } else {
                        "Inserisci la password usata per cifrare il backup."
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Password") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (isExport) {
                    OutlinedTextField(
                        value = confirm,
                        onValueChange = { confirm = it },
                        label = { Text("Ripeti password") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (password.isNotEmpty() && password.length < 8) {
                        Text(
                            "Minimo 8 caratteri",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (confirm.isNotEmpty() && password != confirm) {
                        Text(
                            "Le password non coincidono",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(password.toCharArray()) }, enabled = valid) {
                Text(if (isExport) "Cifra e salva" else "Ripristina")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Annulla") }
        },
    )
}

@Composable
private fun NoticeCard(text: String, isError: Boolean, onDismiss: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (isError) {
                MaterialTheme.colorScheme.errorContainer
            } else {
                MaterialTheme.colorScheme.secondaryContainer
            },
        ),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text,
                style = MaterialTheme.typography.bodySmall,
                color = if (isError) {
                    MaterialTheme.colorScheme.onErrorContainer
                } else {
                    MaterialTheme.colorScheme.onSecondaryContainer
                },
            )
            TextButton(onClick = onDismiss) { Text("Chiudi") }
        }
    }
}

@Composable
private fun Dashboard(summary: Summary, correlations: List<Correlation>) {
    val daily = summary.daily
    val distanceKm = summary.workouts.sumOf { it.distanceM ?: 0.0 } / 1000.0
    val cards = listOf(
        Triple("Giorni con dati", distinctDays(daily).toString(), "giorni con almeno un valore"),
        Triple("Passi", format0(meanLast(daily, "steps")), "media giornaliera, ultimi 7 giorni"),
        Triple("Sonno", sleepAverage(summary), "ore dormite, ultime 7 notti"),
        Triple("FC a riposo", withUnit(format0(meanLast(daily, "resting_heart_rate")), "bpm"), "media, ultimi 7 giorni"),
        Triple("SpO2", withUnit(oneDecimal(meanLast(daily, "spo2")), "%"), "media, ultimi 7 giorni"),
        Triple("Allenamenti", summary.workouts.size.toString(), String.format(Locale.ITALY, "%.1f km totali", distanceKm)),
    )

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        cards.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                row.forEach { (label, value, subtitle) ->
                    StatCard(label, value, subtitle, Modifier.weight(1f))
                }
            }
        }
    }

    val steps = daily["steps"]?.entries?.sortedBy { it.key }?.map { it.value }?.takeLast(30).orEmpty()
    if (steps.isNotEmpty()) {
        Section("Passi per giorno (ultimi ${steps.size} giorni)") {
            MiniBars(steps, MaterialTheme.colorScheme.primary)
            TrendCaption(steps)
        }
    }

    if (summary.sleepNights.isNotEmpty()) {
        SleepSection(summary)
    }

    val heartRate = daily["heart_rate"]?.entries?.sortedBy { it.key }?.map { it.value }?.takeLast(30).orEmpty()
    if (heartRate.isNotEmpty()) {
        Section("Frequenza cardiaca media (ultimi ${heartRate.size} giorni)") {
            MiniBars(heartRate, Color(0xFFEA580C))
            TrendCaption(heartRate)
        }
    }

    if (correlations.isNotEmpty()) {
        CorrelationsSection(correlations)
    }
    if (summary.workouts.isNotEmpty()) {
        WorkoutsSection(summary)
    }
    CoverageSection(summary)
}

@Composable
private fun StatCard(label: String, value: String, subtitle: String, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                label.uppercase(Locale.ITALY),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
private fun MiniBars(values: List<Double>, color: Color) {
    if (values.isEmpty()) return
    val maxValue = values.max().coerceAtLeast(1e-9)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(72.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        values.forEach { value ->
            val fraction = (value / maxValue).toFloat().coerceIn(0.02f, 1f)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(fraction)
                    .background(color, RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp)),
            )
        }
    }
}

@Composable
private fun TrendCaption(values: List<Double>) {
    if (values.isEmpty()) return
    Text(
        "Min ${format0(values.min())} · Media ${format0(values.average())} · Max ${format0(values.max())}",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun SleepSection(summary: Summary) {
    val nights = summary.sleepNights
    val totalInBed = nights.sumOf { it.inBedMin }.coerceAtLeast(1.0)
    val stages = listOf(
        Triple("Profondo", nights.sumOf { it.deepMin } / totalInBed, Color(0xFF1D4ED8)),
        Triple("REM", nights.sumOf { it.remMin } / totalInBed, Color(0xFF7C3AED)),
        Triple("Leggero", nights.sumOf { it.lightMin } / totalInBed, Color(0xFF60A5FA)),
        Triple("Sveglio/altro", nights.sumOf { it.awakeMin + it.unknownMin } / totalInBed, Color(0xFFF59E0B)),
    )
    Section("Sonno") {
        val avgAsleepHours = nights.sumOf { it.asleepMin } / nights.size / 60.0
        val avgEfficiency = nights.sumOf { it.efficiency } / nights.size * 100.0
        Text(
            "Media: ${oneDecimal(avgAsleepHours)} h dormite · efficienza media ${format0(avgEfficiency)}% · " +
                "${nights.size} notti registrate.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(14.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(999.dp)),
        ) {
            stages.forEach { (_, ratio, color) ->
                if (ratio > 0.0) {
                    Box(
                        modifier = Modifier
                            .weight(ratio.toFloat())
                            .fillMaxHeight()
                            .background(color),
                    )
                }
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.horizontalScroll(rememberScrollState()),
        ) {
            stages.forEach { (name, ratio, color) ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(Modifier.size(10.dp).background(color, RoundedCornerShape(3.dp)))
                    Text("$name ${format0(ratio * 100)}%", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        val recent = nights.takeLast(30)
        MiniBars(recent.map { it.asleepMin / 60.0 }, Color(0xFF7C3AED))
        Text(
            "Ore dormite per notte (ultime ${recent.size})",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun CorrelationsSection(correlations: List<Correlation>) {
    Section("Correlazioni tra metriche giornaliere") {
        correlations.take(10).forEach { item ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "${Metrics.label(item.metricA)} ↔ ${Metrics.label(item.metricB)}",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "${if (item.r >= 0) "+" else ""}${oneDecimal(item.r)} · ${strengthIt(item.r)}",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.End,
                )
            }
        }
        Text(
            "La correlazione descrive un'associazione, non una causa, e non è un consiglio medico. " +
                "Calcolata su almeno 5 giorni comuni.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun WorkoutsSection(summary: Summary) {
    Section("Allenamenti (${summary.workouts.size})") {
        summary.workouts.take(15).forEach { workout ->
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "${prettyDateTime(workout.startTs)} · ${prettySport(workout.sport)}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                )
                val details = buildList {
                    workout.durationS?.let { add("${it / 60} min") }
                    workout.distanceM?.let { add(String.format(Locale.ITALY, "%.2f km", it / 1000.0)) }
                    workout.avgHr?.let { add("FC media ${format0(it)}") }
                    workout.caloriesKcal?.let { add("${format0(it)} kcal") }
                }
                if (details.isNotEmpty()) {
                    Text(
                        details.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun CoverageSection(summary: Summary) {
    if (summary.dailyStats.isEmpty()) return
    Section("Copertura dei dati") {
        summary.dailyStats.entries.sortedBy { Metrics.label(it.key) }.forEach { (metric, days) ->
            val dates = days.keys.sorted()
            if (dates.isEmpty()) return@forEach
            val samples = days.values.sumOf { it.count }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    Metrics.label(metric),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "${dates.size} gg · $samples camp. · ${dates.first()} → ${dates.last()}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.End,
                    modifier = Modifier.weight(1.3f),
                )
            }
        }
    }
}

private fun distinctDays(daily: Map<String, Map<String, Double>>): Int =
    daily.values.flatMap { it.keys }.toSet().size

private fun meanLast(daily: Map<String, Map<String, Double>>, metric: String, days: Int = 7): Double? {
    val series = daily[metric] ?: return null
    val recent = series.entries.sortedBy { it.key }.takeLast(days).map { it.value }
    return if (recent.isEmpty()) null else recent.average()
}

private fun sleepAverage(summary: Summary): String {
    if (summary.sleepNights.isEmpty()) return "—"
    val recent = summary.sleepNights.takeLast(7)
    val hours = recent.sumOf { it.asleepMin } / recent.size / 60.0
    return "${oneDecimal(hours)} h"
}

private fun format0(value: Double?): String =
    if (value == null) "—" else String.format(Locale.ITALY, "%,.0f", value)

private fun oneDecimal(value: Double?): String =
    if (value == null) "—" else String.format(Locale.ITALY, "%.1f", value)

private fun withUnit(value: String, unit: String): String =
    if (value == "—") value else "$value $unit"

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

private fun prettyDateTime(ts: String): String {
    if (ts.length < 16) return ts
    return "${ts.substring(8, 10)}/${ts.substring(5, 7)} ${ts.substring(11, 16)}"
}

private fun prettySport(sport: String): String {
    val lower = sport.replace('_', ' ').lowercase(Locale.ITALY)
    return lower.replaceFirstChar { it.uppercase(Locale.ITALY) }
}
