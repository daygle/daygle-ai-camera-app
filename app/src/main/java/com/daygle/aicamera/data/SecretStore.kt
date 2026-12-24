package com.daygle.aicamera.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import java.nio.ByteBuffer
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val SECURE_PREFS_NAME = "connection_secrets"
// Keep the existing alias so previously encrypted Cloudflare credentials remain readable.
private const val KEY_ALIAS = "daygle_cf_access_key"
private const val GCM_TAG_LENGTH_BITS = 128

/** Small Android Keystore-backed store for secrets that must not be kept in plaintext. */
internal class SecretStore(context: Context) {
    private val preferences = context.getSharedPreferences(SECURE_PREFS_NAME, Context.MODE_PRIVATE)

    fun read(key: String): String? = preferences.getString(key, null)?.let(::decrypt)

    fun write(key: String, value: String) {
        // Secret writes are small and must be durable before legacy plaintext
        // values are removed during migration.
        preferences.edit(commit = true) {
            putString(key, encrypt(value))
        }
    }

    /** [write] a value, or [remove] the key when it is blank. */
    fun writeOrRemove(key: String, value: String) {
        if (value.isBlank()) remove(key) else write(key, value)
    }

    fun remove(key: String) {
        preferences.edit(commit = true) {
            remove(key)
        }
    }

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val payload = ByteBuffer.allocate(4 + cipher.iv.size + encrypted.size)
            .putInt(cipher.iv.size)
            .put(cipher.iv)
            .put(encrypted)
            .array()
        return Base64.encodeToString(payload, Base64.NO_WRAP)
    }

    private fun decrypt(value: String): String? = runCatching {
        val payload = Base64.decode(value, Base64.NO_WRAP)
        val buffer = ByteBuffer.wrap(payload)
        val ivSize = buffer.int
        // Sanity bound: our writes are always a 12-byte GCM IV. A corrupted
        // length prefix must fail fast, not attempt a huge array allocation.
        if (ivSize !in 12..255) return null
        val iv = ByteArray(ivSize).also { buffer.get(it) }
        val encrypted = ByteArray(buffer.remaining()).also { buffer.get(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
        String(cipher.doFinal(encrypted), Charsets.UTF_8)
    }.getOrNull()

    private fun secretKey(): SecretKey =
        cachedKey ?: synchronized(keyLock) {
            cachedKey ?: loadOrCreateKey().also { cachedKey = it }
        }

    private fun loadOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance("AES", "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setUserAuthenticationRequired(false)
                    .build(),
            )
        }.generateKey()
    }

    private companion object {
        /**
         * Process-wide, because every store shares [KEY_ALIAS]: two instances
         * creating the key at the same time would replace each other's, and
         * whatever the first one encrypted could never be read again.
         */
        private val keyLock = Any()

        /**
         * Loading the Keystore is a binder round-trip; every secret read/write
         * needs the key, so resolve it once and reuse it.
         */
        @Volatile
        private var cachedKey: SecretKey? = null
    }
}
