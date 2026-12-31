package org.localwatch.core

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Privacy gate: the core module must never reference network-capable APIs.
 * If someone tries to add an upload/telemetry call, CI fails here.
 */
class PrivacyGateTest {
    private val bannedPatterns = listOf(
        Regex("""\bimport\s+(java\.net|javax\.net|java\.rmi|javax\.rmi|okhttp3|retrofit2|org\.apache\.http)\b"""),
        Regex("""\b(java\.net\.(Socket|URL|HttpURLConnection|http)|javax\.net\.Socket|okhttp3\.|retrofit2\.)"""),
    )

    @Test
    fun `core sources never reference network APIs`() {
        val sourceRoot = File("src/main/kotlin")
        assertTrue(sourceRoot.isDirectory, "source root not found: ${sourceRoot.absolutePath}")
        val files = sourceRoot.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue(files.isNotEmpty(), "no Kotlin sources found under ${sourceRoot.absolutePath}")
        val offenders = ArrayList<String>()
        for (file in files) {
            val text = file.readText(Charsets.UTF_8)
            for (pattern in bannedPatterns) {
                if (pattern.containsMatchIn(text)) offenders.add("${file.name}: ${pattern.pattern}")
            }
        }
        assertTrue(offenders.isEmpty(), "network-capable APIs found in core: $offenders")
        assertTrue(files.size >= 8, "expected the full core module, found only ${files.size} files")
    }
}
