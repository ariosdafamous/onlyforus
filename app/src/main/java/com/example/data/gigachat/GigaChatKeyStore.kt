package com.example.data.gigachat

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores the user's GigaChat API Authorization Key (Base64) encrypted via Android Keystore (AES-256-GCM).
 * The key is NEVER bundled in the APK or committed to GitHub.
 */
class GigaChatKeyStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _isConfigured = MutableStateFlow(getAuthKey() != null)
    val isConfigured: StateFlow<Boolean> = _isConfigured.asStateFlow()

    fun saveAuthKey(rawKey: String) {
        val cleaned = normalizeAuthKey(rawKey)
        require(cleaned.isNotEmpty()) { "Ключ авторизации GigaChat не может быть пустым" }
        val encrypted = encrypt(cleaned)
        prefs.edit().putString(KEY_AUTH_ENC, encrypted).apply()
        _isConfigured.value = true
    }

    fun getAuthKey(): String? {
        val encrypted = prefs.getString(KEY_AUTH_ENC, null) ?: return null
        return decrypt(encrypted)?.takeIf { it.isNotBlank() }
    }

    fun clearAuthKey() {
        prefs.edit().remove(KEY_AUTH_ENC).apply()
        _isConfigured.value = false
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun encrypt(plaintext: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(1 + iv.size + ciphertext.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(ciphertext, 0, combined, 1 + iv.size, ciphertext.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): String? = runCatching {
        val combined = Base64.decode(encoded, Base64.NO_WRAP)
        val ivLength = combined[0].toInt() and 0xFF
        val iv = combined.copyOfRange(1, 1 + ivLength)
        val ciphertext = combined.copyOfRange(1 + ivLength, combined.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }.getOrNull()

    companion object {
        private const val PREFS_NAME = "onlyforus_gigachat_prefs_v1"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "onlyforus_gigachat_auth_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_AUTH_ENC = "auth_key_enc"

        fun normalizeAuthKey(raw: String): String =
            raw.trim()
                .removePrefix("Basic ")
                .removePrefix("basic ")
                .replace(Regex("\\s+"), "")
    }
}
