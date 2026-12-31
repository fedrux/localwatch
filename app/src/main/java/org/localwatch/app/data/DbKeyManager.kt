package org.localwatch.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Manages the random 256-bit SQLCipher database key.
 *
 * The key itself never leaves the app in clear: it is stored wrapped (AES-256-GCM)
 * by a non-exportable Android Keystore key. Losing the Keystore (factory reset,
 * uninstall) makes the local database unrecoverable; the `.lwb` backup is the
 * supported recovery path.
 */
class DbKeyManager(private val context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getOrCreateDatabaseKey(): ByteArray {
        val wrapped = prefs.getString(KEY_WRAPPED, null)
        val iv = prefs.getString(KEY_IV, null)
        if (wrapped != null && iv != null) {
            return unwrap(
                Base64.decode(wrapped, Base64.NO_WRAP),
                Base64.decode(iv, Base64.NO_WRAP),
            )
        }
        val key = ByteArray(KEY_BYTES).also { SecureRandom().nextBytes(it) }
        val (ciphertext, ivBytes) = wrap(key)
        prefs.edit()
            .putString(KEY_WRAPPED, Base64.encodeToString(ciphertext, Base64.NO_WRAP))
            .putString(KEY_IV, Base64.encodeToString(ivBytes, Base64.NO_WRAP))
            .apply()
        return key
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        val existing = keyStore.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private fun wrap(plain: ByteArray): Pair<ByteArray, ByteArray> {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        return cipher.doFinal(plain) to cipher.iv
    }

    private fun unwrap(ciphertext: ByteArray, iv: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(TAG_BITS, iv))
        return cipher.doFinal(ciphertext)
    }

    private companion object {
        const val PREFS_NAME = "localwatch_db_key"
        const val KEY_WRAPPED = "wrapped_key"
        const val KEY_IV = "key_iv"
        const val ALIAS = "localwatch_db_wrapping_key"
        const val KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val TAG_BITS = 128
        const val KEY_BYTES = 32
    }
}
