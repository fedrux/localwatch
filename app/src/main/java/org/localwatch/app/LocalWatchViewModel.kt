package org.localwatch.app

import android.app.Application
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.localwatch.app.bridge.GadgetbridgeBridge
import org.localwatch.app.data.SqlCipherHealthStore
import org.localwatch.core.ImportResult
import org.localwatch.core.analytics.Analytics
import org.localwatch.core.analytics.Correlation
import org.localwatch.core.analytics.Summary
import org.localwatch.core.backup.BackupCodec
import org.localwatch.core.backup.BackupCrypto
import org.localwatch.core.importer.CsvImporter
import org.localwatch.core.importer.HuaweiExportImporter
import org.localwatch.core.report.ReportBuilder
import java.io.ByteArrayOutputStream

class LocalWatchViewModel(application: Application) : AndroidViewModel(application) {
    private val io = Dispatchers.IO.limitedParallelism(1)
    private var store: SqlCipherHealthStore? = null

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    data class UiState(
        val loading: Boolean = true,
        val message: String? = null,
        val error: String? = null,
        val summary: Summary? = null,
        val correlations: List<Correlation> = emptyList(),
    )

    init {
        refresh()
    }

    fun clearNotice() = _state.update { it.copy(message = null, error = null) }

    fun refresh() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            try {
                val outcome = withContext(io) {
                    val current = openStore()
                    val bridgeNote = try {
                        GadgetbridgeBridge.sync(current, days = 30)
                    } catch (error: Exception) {
                        null
                    }
                    val summary = Analytics.buildSummary(current)
                    Triple(summary, Analytics.correlations(summary.daily), bridgeNote)
                }
                _state.update {
                    it.copy(
                        loading = false,
                        summary = outcome.first,
                        correlations = outcome.second,
                        message = outcome.third ?: it.message,
                    )
                }
            } catch (error: Exception) {
                _state.update { it.copy(loading = false, error = describe("Errore nel database locale", error)) }
            }
        }
    }

    /** Import a CSV file chosen through the system file picker. */
    fun importCsv(uri: Uri) = runImport("CSV") { current ->
        val text = readText(uri)
        CsvImporter.import(current, text)
    }

    /** Import an unzipped Huawei Health export folder chosen through the system folder picker. */
    fun importHuaweiTree(treeUri: Uri) = runImport("export Huawei") { current ->
        val root = DocumentFile.fromTreeUri(getApplication(), treeUri)
            ?: throw IllegalArgumentException("Cartella non accessibile")
        val documents = ArrayList<Pair<String, String?>>()
        collectJsonDocuments(root, "", documents)
        HuaweiExportImporter.importDocuments(current, documents)
    }

    /** Encrypt a logical snapshot of the local database with [password] and write it to [uri]. */
    fun exportBackup(uri: Uri, password: CharArray) {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, message = null, error = null) }
            try {
                val size = withContext(io) {
                    val current = openStore()
                    val json = BackupCodec.exportJson(current).toByteArray(Charsets.UTF_8)
                    val blob = BackupCrypto.encrypt(json, password)
                    val resolver = getApplication<Application>().contentResolver
                    val output = resolver.openOutputStream(uri, "wt")
                        ?: throw IllegalArgumentException("Destinazione non scrivibile")
                    output.use { it.write(blob) }
                    blob.size
                }
                _state.update {
                    it.copy(
                        loading = false,
                        message = "Backup cifrato salvato ($size byte). Solo chi conosce la password può leggerlo.",
                    )
                }
            } catch (error: Exception) {
                _state.update { it.copy(loading = false, error = describe("Backup non riuscito", error)) }
            } finally {
                password.fill('\u0000')
            }
        }
    }

    /** Build the self-contained offline HTML report and write it to [uri] in clear text. */
    fun exportReport(uri: Uri) {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, message = null, error = null) }
            try {
                val size = withContext(io) {
                    val current = openStore()
                    val summary = Analytics.buildSummary(current)
                    val html = ReportBuilder.build(summary, Analytics.correlations(summary.daily))
                    val bytes = html.toByteArray(Charsets.UTF_8)
                    val resolver = getApplication<Application>().contentResolver
                    val output = resolver.openOutputStream(uri, "wt")
                        ?: throw IllegalArgumentException("Destinazione non scrivibile")
                    output.use { it.write(bytes) }
                    bytes.size
                }
                _state.update {
                    it.copy(
                        loading = false,
                        message = "Report HTML salvato ($size byte). Attenzione: il report è in chiaro " +
                            "(nessuno script, nessuna risorsa remota): condividilo con prudenza.",
                    )
                }
            } catch (error: Exception) {
                _state.update { it.copy(loading = false, error = describe("Esportazione report non riuscita", error)) }
            }
        }
    }

    /** Decrypt a `.lwb` backup from [uri] and merge it into the local database. */
    fun importBackup(uri: Uri, password: CharArray) {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, message = null, error = null) }
            try {
                val outcome = withContext(io) {
                    val blob = readBytes(uri)
                    val plain = BackupCrypto.decrypt(blob, password).toString(Charsets.UTF_8)
                    val current = openStore()
                    val counts = BackupCodec.importJson(current, plain)
                    val summary = Analytics.buildSummary(current)
                    Triple(counts, summary, Analytics.correlations(summary.daily))
                }
                val counts = outcome.first
                _state.update {
                    it.copy(
                        loading = false,
                        summary = outcome.second,
                        correlations = outcome.third,
                        message = "Backup ripristinato: ${counts.metricSamples} campioni, " +
                            "${counts.sleepSessions} fasi sonno, ${counts.workouts} allenamenti.",
                    )
                }
            } catch (error: Exception) {
                _state.update { it.copy(loading = false, error = describe("Ripristino non riuscito", error)) }
            } finally {
                password.fill('\u0000')
            }
        }
    }

    private fun runImport(label: String, block: (SqlCipherHealthStore) -> ImportResult) {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, message = null, error = null) }
            try {
                val outcome = withContext(io) {
                    val current = openStore()
                    val result = block(current)
                    val summary = Analytics.buildSummary(current)
                    Triple(result, summary, Analytics.correlations(summary.daily))
                }
                val result = outcome.first
                _state.update {
                    it.copy(
                        loading = false,
                        summary = outcome.second,
                        correlations = outcome.third,
                        message = notice(result.summaryLine(), result.warnings),
                    )
                }
            } catch (error: Exception) {
                _state.update { it.copy(loading = false, error = describe("Import $label non riuscito", error)) }
            }
        }
    }

    private fun openStore(): SqlCipherHealthStore =
        store ?: SqlCipherHealthStore(getApplication()).also { store = it }

    private fun collectJsonDocuments(
        dir: DocumentFile,
        prefix: String,
        out: MutableList<Pair<String, String?>>,
    ) {
        for (child in dir.listFiles()) {
            val name = child.name ?: continue
            val path = if (prefix.isEmpty()) name else "$prefix/$name"
            when {
                child.isDirectory -> collectJsonDocuments(child, path, out)
                name.endsWith(".json", ignoreCase = true) -> {
                    val text = try {
                        readText(child.uri)
                    } catch (error: Exception) {
                        null
                    }
                    out.add(path to text)
                }
            }
        }
    }

    private fun readText(uri: Uri): String {
        val resolver = getApplication<Application>().contentResolver
        return resolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            ?: throw IllegalArgumentException("File non leggibile")
    }

    private fun readBytes(uri: Uri): ByteArray {
        val resolver = getApplication<Application>().contentResolver
        val input = resolver.openInputStream(uri) ?: throw IllegalArgumentException("File non leggibile")
        return input.use { stream ->
            val buffer = ByteArrayOutputStream()
            val chunk = ByteArray(64 * 1024)
            var total = 0
            while (true) {
                val read = stream.read(chunk)
                if (read < 0) break
                total += read
                if (total > MAX_BACKUP_BYTES) throw IllegalArgumentException("File troppo grande per un backup")
                buffer.write(chunk, 0, read)
            }
            buffer.toByteArray()
        }
    }

    private fun describe(prefix: String, error: Exception): String =
        "$prefix: ${error.message ?: error.javaClass.simpleName}"

    private fun notice(message: String, warnings: List<String>): String = buildString {
        append(message)
        if (warnings.isNotEmpty()) {
            append("\nAvvisi:\n")
            append(warnings.take(5).joinToString("\n") { "• $it" })
            if (warnings.size > 5) append("\n• …")
        }
    }

    private companion object {
        const val MAX_BACKUP_BYTES = 512 * 1024 * 1024
    }
}
