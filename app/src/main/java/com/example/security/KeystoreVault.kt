package com.example.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts and decrypts user-configured provider API keys using the Android Keystore
 * (AES-256-GCM with a random IV per encryption). Plaintext secrets are never persisted
 * in Room, DataStore, or logs.
 */
interface SecretVault {
    fun encrypt(plaintext: String): String
    fun decrypt(encoded: String): String
}

class KeystoreVault(
    private val keyAlias: String = DEFAULT_KEY_ALIAS
) : SecretVault {

    override fun encrypt(plaintext: String): String {
        val trimmed = plaintext.trim()
        if (trimmed.isEmpty()) return ""
        val key = getOrCreateKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(trimmed.toByteArray(StandardCharsets.UTF_8))
        val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
        val ctB64 = Base64.encodeToString(ciphertext, Base64.NO_WRAP)
        return "$VERSION_PREFIX:$ivB64:$ctB64"
    }

    override fun decrypt(encoded: String): String {
        if (encoded.isBlank()) return ""
        val parts = encoded.split(":")
        if (parts.size != 3 || parts[0] != VERSION_PREFIX) {
            throw SecurityException("Unsupported encrypted secret format.")
        }
        val iv = Base64.decode(parts[1], Base64.NO_WRAP)
        val ciphertext = Base64.decode(parts[2], Base64.NO_WRAP)
        val key = getExistingKey()
            ?: throw SecurityException("Encryption key unavailable in Android Keystore.")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val plain = cipher.doFinal(ciphertext)
        return String(plain, StandardCharsets.UTF_8)
    }

    private fun getExistingKey(): SecretKey? {
        val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        return store.getKey(keyAlias, null) as? SecretKey
    }

    private fun getOrCreateKey(): SecretKey {
        getExistingKey()?.let { return it }
        val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGen.init(spec)
        return keyGen.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val DEFAULT_KEY_ALIAS = "doctor_doom_provider_keys_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val VERSION_PREFIX = "v1"

        fun maskPreview(hasKey: Boolean, last4: String): String {
            return if (!hasKey) "Not set" else "••••••••${last4.takeLast(4)}"
        }
    }
}
