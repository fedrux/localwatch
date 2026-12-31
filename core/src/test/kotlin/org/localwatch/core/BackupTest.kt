package org.localwatch.core

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.localwatch.core.backup.BackupCodec
import org.localwatch.core.backup.BackupCrypto

class BackupTest {
    private fun populatedStore(): InMemoryHealthStore {
        val store = InMemoryHealthStore()
        store.upsertMetric(MetricSample("demo", "steps", "2026-12-01T21:00:00", 8432.0, "steps"))
        store.upsertMetric(MetricSample("demo", "heart_rate", "2026-12-01T08:00:00", 72.0, "bpm"))
        store.upsertSleep(SleepSession("demo", "2026-12-01T23:00:00", "2026-12-01T23:30:00", SleepStage.LIGHT))
        store.upsertSleep(SleepSession("demo", "2026-12-01T23:30:00", "2026-12-02T00:30:00", SleepStage.DEEP))
        store.upsertWorkout(
            Workout(
                source = "demo",
                externalId = "abc",
                sport = "OUTDOOR_RUN",
                startTs = "2026-12-01T18:00:00",
                endTs = "2026-12-01T18:45:00",
                durationS = 2700L,
                distanceM = 7400.0,
                caloriesKcal = 520.0,
                avgHr = 148.0,
                maxHr = 172.0,
                steps = 5200,
            ),
        )
        return store
    }

    @Test
    fun `json round trip preserves all data`() {
        val original = populatedStore()
        val json = BackupCodec.exportJson(original, exportedAt = "2026-12-31T10:00:00+01:00")
        val restored = InMemoryHealthStore()

        val counts = BackupCodec.importJson(restored, json)

        assertEquals(2, counts.metricSamples)
        assertEquals(2, counts.sleepSessions)
        assertEquals(1, counts.workouts)
        assertEquals(original.metricSamples().toSet(), restored.metricSamples().toSet())
        assertEquals(original.sleepSessions().toSet(), restored.sleepSessions().toSet())
        assertEquals(original.workouts().toSet(), restored.workouts().toSet())
        assertTrue(json.contains("\"format\":\"localwatch-backup\""))
        assertTrue(json.contains("\"format_version\":1"))
        assertFalse(json.contains("NaN"))
    }

    @Test
    fun `import merges into an existing store idempotently`() {
        val target = InMemoryHealthStore()
        target.upsertMetric(MetricSample("other", "weight_kg", "2026-11-01T07:00:00", 80.5, "kg"))
        val json = BackupCodec.exportJson(populatedStore())

        BackupCodec.importJson(target, json)
        val sizesAfterFirst = Triple(target.metricSamples().size, target.sleepSessions().size, target.workouts().size)
        BackupCodec.importJson(target, json)

        assertEquals(Triple(3, 2, 1), sizesAfterFirst)
        assertEquals(sizesAfterFirst, Triple(target.metricSamples().size, target.sleepSessions().size, target.workouts().size))
        assertTrue(target.metricSamples().any { it.source == "other" && it.metric == "weight_kg" })
    }

    @Test
    fun `rejects foreign, malformed or future payloads`() {
        assertThrows(IllegalArgumentException::class.java) {
            BackupCodec.importJson(InMemoryHealthStore(), "{}")
        }
        assertThrows(IllegalArgumentException::class.java) {
            BackupCodec.importJson(InMemoryHealthStore(), """{"format":"localwatch-backup","format_version":99}""")
        }
        assertThrows(IllegalArgumentException::class.java) {
            BackupCodec.importJson(InMemoryHealthStore(), "not json")
        }
        assertThrows(IllegalArgumentException::class.java) {
            BackupCodec.importJson(
                InMemoryHealthStore(),
                """{"format":"localwatch-backup","format_version":1,"metric_samples":[{"source":"x","metric":"steps","ts":"2026-12-01","value":"oops","unit":"steps"}]}""",
            )
        }
    }

    @Test
    fun `encryption round trip hides plaintext and decrypts`() {
        val plaintext = BackupCodec.exportJson(populatedStore()).toByteArray(Charsets.UTF_8)
        val password = "correct horse battery staple".toCharArray()

        val blob = BackupCrypto.encrypt(plaintext, password, iterations = BackupCrypto.MIN_ITERATIONS)

        assertTrue(blob.size > plaintext.size + 40)
        val raw = String(blob, Charsets.ISO_8859_1)
        assertFalse(raw.contains("OUTDOOR_RUN"))
        assertFalse(raw.contains("localwatch-backup"))
        assertArrayEquals(plaintext, BackupCrypto.decrypt(blob, password))
    }

    @Test
    fun `encryption uses a fresh nonce and salt every time`() {
        val plaintext = "same plaintext".toByteArray()
        val password = "password-123".toCharArray()
        val first = BackupCrypto.encrypt(plaintext, password, iterations = BackupCrypto.MIN_ITERATIONS)
        val second = BackupCrypto.encrypt(plaintext, password, iterations = BackupCrypto.MIN_ITERATIONS)
        assertFalse(first.contentEquals(second))
    }

    @Test
    fun `wrong password fails closed`() {
        val blob = BackupCrypto.encrypt("secret".toByteArray(), "right-password".toCharArray(), iterations = BackupCrypto.MIN_ITERATIONS)
        assertThrows(BackupCrypto.CryptoException::class.java) {
            BackupCrypto.decrypt(blob, "wrong-password".toCharArray())
        }
    }

    @Test
    fun `tampering, truncation and foreign files are detected`() {
        val password = "password-123".toCharArray()
        val blob = BackupCrypto.encrypt("hello localwatch".toByteArray(), password, iterations = BackupCrypto.MIN_ITERATIONS)

        val tamperedCiphertext = blob.copyOf()
        tamperedCiphertext[tamperedCiphertext.lastIndex] =
            (tamperedCiphertext[tamperedCiphertext.lastIndex].toInt() xor 0x01).toByte()
        assertThrows(BackupCrypto.CryptoException::class.java) { BackupCrypto.decrypt(tamperedCiphertext, password) }

        val tamperedHeader = blob.copyOf()
        tamperedHeader[10] = (tamperedHeader[10].toInt() xor 0x01).toByte()
        assertThrows(BackupCrypto.CryptoException::class.java) { BackupCrypto.decrypt(tamperedHeader, password) }

        assertThrows(BackupCrypto.CryptoException::class.java) { BackupCrypto.decrypt(blob.copyOf(20), password) }
        assertThrows(BackupCrypto.CryptoException::class.java) {
            BackupCrypto.decrypt("this is definitely not a localwatch backup file".toByteArray(), password)
        }
        assertThrows(BackupCrypto.CryptoException::class.java) { BackupCrypto.decrypt(blob.copyOf(0), password) }
    }

    @Test
    fun `default pbkdf2 iterations meet the owasp minimum`() {
        assertTrue(BackupCrypto.DEFAULT_ITERATIONS >= 600_000)
        assertThrows(IllegalArgumentException::class.java) {
            BackupCrypto.encrypt("x".toByteArray(), "password-123".toCharArray(), iterations = 1000)
        }
    }
}
