package com.menglimi.xingyuan

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class SecureTokenStore(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun get(name: String): String {
        val encrypted = prefs.stringCompat(secureName(name))
        if (encrypted.isNotBlank()) {
            return decrypt(encrypted) ?: run {
                prefs.edit().remove(secureName(name)).apply()
                ""
            }
        }
        val legacy = prefs.stringCompat(name)
        if (legacy.isBlank()) return ""
        put(name, legacy)
        return legacy.takeIf { prefs.contains(secureName(name)) }.orEmpty()
    }

    @Synchronized
    fun put(name: String, value: String) {
        val normalized = value.trim()
        if (normalized.isBlank()) {
            prefs.edit().remove(name).remove(secureName(name)).apply()
            return
        }
        val encrypted = encrypt(normalized)
        if (encrypted == null) {
            prefs.edit().remove(name).remove(secureName(name)).apply()
            return
        }
        prefs.edit()
            .putString(secureName(name), encrypted)
            .remove(name)
            .apply()
    }

    private fun encrypt(value: String): String? = runCatching {
        val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val payload = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        listOf(
            FORMAT_VERSION,
            Base64.encodeToString(cipher.iv, Base64.NO_WRAP),
            Base64.encodeToString(payload, Base64.NO_WRAP),
        ).joinToString(":")
    }.getOrNull()

    private fun decrypt(value: String): String? = runCatching {
        val parts = value.split(':', limit = 3)
        require(parts.size == 3 && parts[0] == FORMAT_VERSION)
        val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
        val iv = Base64.decode(parts[1], Base64.NO_WRAP)
        val payload = Base64.decode(parts[2], Base64.NO_WRAP)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
        cipher.doFinal(payload).toString(Charsets.UTF_8)
    }.getOrNull()

    private fun secretKey(): SecretKey = synchronized(KEY_LOCK) {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return@synchronized it }
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER).run {
            init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setRandomizedEncryptionRequired(true)
                    .build(),
            )
            generateKey()
        }
    }

    private fun secureName(name: String): String = "secure_$name"

    companion object {
        private const val PREFS_NAME = "companion_mobile"
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "xingyuan_companion_mobile_tokens_v1"
        private const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val FORMAT_VERSION = "v1"
        private val KEY_LOCK = Any()
    }
}
