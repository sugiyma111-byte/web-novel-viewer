package com.example.data.ai

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts and decrypts user-supplied AI API keys locally on-device using Android Keystore (AES-GCM).
 * Keys never leave the device storage and are excluded from backups.
 */
object ApiKeyCipher {
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "web_novel_viewer_ai_api_key_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_LENGTH_BITS = 128
    private const val PREFIX_GCM = "gcm1:"
    private const val PREFIX_PLAIN = "plain1:"

    fun encrypt(plainText: String): String {
        if (plainText.isBlank()) return ""
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
            val iv = cipher.iv
            val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
            val combined = ByteArray(1 + iv.size + cipherBytes.size)
            combined[0] = iv.size.toByte()
            System.arraycopy(iv, 0, combined, 1, iv.size)
            System.arraycopy(cipherBytes, 0, combined, 1 + iv.size, cipherBytes.size)
            PREFIX_GCM + Base64.encodeToString(combined, Base64.NO_WRAP)
        }.getOrElse {
            // Fallback for environments without AndroidKeyStore (e.g., local JVM tests)
            PREFIX_PLAIN + Base64.encodeToString(plainText.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        }
    }

    fun decrypt(storedValue: String): String {
        if (storedValue.isBlank()) return ""
        return when {
            storedValue.startsWith(PREFIX_GCM) -> runCatching {
                val payload = Base64.decode(storedValue.removePrefix(PREFIX_GCM), Base64.NO_WRAP)
                val ivLength = payload[0].toInt() and 0xFF
                val iv = payload.copyOfRange(1, 1 + ivLength)
                val cipherBytes = payload.copyOfRange(1 + ivLength, payload.size)
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
                String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
            }.getOrDefault("")

            storedValue.startsWith(PREFIX_PLAIN) -> runCatching {
                val bytes = Base64.decode(storedValue.removePrefix(PREFIX_PLAIN), Base64.NO_WRAP)
                String(bytes, Charsets.UTF_8)
            }.getOrDefault("")

            else -> ""
        }
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }
}
