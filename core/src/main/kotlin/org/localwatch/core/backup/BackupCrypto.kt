package org.localwatch.core.backup

import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Password-based encryption for portable `.lwb` backups.
 *
 * File layout (all integers big-endian):
 *
 * ```
 * magic "LWBAK1\0\0" (8) | salt (16) | nonce (12) | iterations (4) | ciphertext + GCM tag (16)
 * ```
 *
 * * Key derivation: PBKDF2-HMAC-SHA256, 256-bit key, iteration count stored in the header.
 * * Encryption: AES-256-GCM, 128-bit tag; the whole 40-byte header is authenticated as AAD.
 * * Everything uses `javax.crypto` from the JDK/Android platform: no third-party dependency.
 *
 * A wrong password, a modified header or corrupted ciphertext fails closed with [CryptoException].
 */
object BackupCrypto {
    class CryptoException(message: String) : Exception(message)

    private val MAGIC = byteArrayOf(
        'L'.code.toByte(), 'W'.code.toByte(), 'B'.code.toByte(), 'A'.code.toByte(),
        'K'.code.toByte(), '1'.code.toByte(), 0, 0,
    )
    private const val SALT_LENGTH = 16
    private const val NONCE_LENGTH = 12
    private const val ITERATIONS_LENGTH = 4
    private const val HEADER_LENGTH = 8 + SALT_LENGTH + NONCE_LENGTH + ITERATIONS_LENGTH
    private const val TAG_BYTES = 16
    private const val KEY_BITS = 256
    private const val TAG_BITS = 128

    const val DEFAULT_ITERATIONS = 600_000
    const val MIN_ITERATIONS = 100_000
    const val MAX_ITERATIONS = 10_000_000

    fun encrypt(plaintext: ByteArray, password: CharArray, iterations: Int = DEFAULT_ITERATIONS): ByteArray {
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) {
            "iterations must be between $MIN_ITERATIONS and $MAX_ITERATIONS"
        }
        val random = SecureRandom()
        val salt = ByteArray(SALT_LENGTH).also(random::nextBytes)
        val nonce = ByteArray(NONCE_LENGTH).also(random::nextBytes)
        val header = ByteBuffer.allocate(HEADER_LENGTH)
            .put(MAGIC)
            .put(salt)
            .put(nonce)
            .putInt(iterations)
            .array()
        val key = deriveKey(password, salt, iterations)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
            cipher.updateAAD(header)
            val ciphertext = cipher.doFinal(plaintext)
            return header + ciphertext
        } finally {
            key.fill(0)
        }
    }

    fun decrypt(blob: ByteArray, password: CharArray): ByteArray {
        if (blob.size < HEADER_LENGTH + TAG_BYTES) {
            throw CryptoException("not a LocalWatch backup file or file is truncated")
        }
        for (index in MAGIC.indices) {
            if (blob[index] != MAGIC[index]) {
                throw CryptoException("not a LocalWatch backup file or file is truncated")
            }
        }
        val header = blob.copyOfRange(0, HEADER_LENGTH)
        val buffer = ByteBuffer.wrap(blob, 8, SALT_LENGTH + NONCE_LENGTH + ITERATIONS_LENGTH)
        val salt = ByteArray(SALT_LENGTH).also { buffer.get(it) }
        val nonce = ByteArray(NONCE_LENGTH).also { buffer.get(it) }
        val iterations = buffer.int
        if (iterations !in MIN_ITERATIONS..MAX_ITERATIONS) {
            throw CryptoException("unsupported or corrupted backup header")
        }
        val key = deriveKey(password, salt, iterations)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
            cipher.updateAAD(header)
            return cipher.doFinal(blob, HEADER_LENGTH, blob.size - HEADER_LENGTH)
        } catch (error: AEADBadTagException) {
            throw CryptoException("wrong password or corrupted backup")
        } catch (error: GeneralSecurityException) {
            throw CryptoException("cannot decrypt backup: ${error.javaClass.simpleName}")
        } finally {
            key.fill(0)
        }
    }

    private fun deriveKey(password: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(password, salt, iterations, KEY_BITS)
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}
