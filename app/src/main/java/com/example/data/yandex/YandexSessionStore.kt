package com.example.data.yandex

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class YandexSession(
    val userId: String,
    val login: String,
    val displayName: String,
    val accessToken: String,
    val refreshToken: String? = null,
    val expiresAtMs: Long = 0L,
)

class YandexSessionStore(context: Context) : YandexSessionRepository {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun saveSession(session: YandexSession) {
        val encryptedToken = encrypt(session.accessToken)
        val encryptedRefreshToken = session.refreshToken
            ?.takeIf { it.isNotBlank() }
            ?.let(::encrypt)
        prefs.edit()
            .putString(KEY_TOKEN_ENC, encryptedToken)
            .putString(KEY_REFRESH_TOKEN_ENC, encryptedRefreshToken)
            .putLong(KEY_EXPIRES_AT_MS, session.expiresAtMs.coerceAtLeast(0L))
            .putString(KEY_USER_ID, session.userId)
            .putString(KEY_LOGIN, session.login)
            .putString(KEY_DISPLAY_NAME, session.displayName)
            // Persist rotated refresh tokens before reporting a successful refresh.
            // apply() is asynchronous and could leave the previous token on disk if
            // Android terminates the process immediately after this call.
            .commit()
            .also { saved ->
                check(saved) { "Не удалось сохранить обновлённую сессию Яндекса." }
            }
    }

    override fun getSession(): YandexSession? {
        val encrypted = prefs.getString(KEY_TOKEN_ENC, null) ?: return null
        val userId = prefs.getString(KEY_USER_ID, null)?.takeIf { it.isNotBlank() } ?: return null
        val token = decrypt(encrypted) ?: return null
        return YandexSession(
            userId = userId,
            login = prefs.getString(KEY_LOGIN, "").orEmpty(),
            displayName = prefs.getString(KEY_DISPLAY_NAME, "").orEmpty(),
            accessToken = token,
            // Older installations only have an access token. Keep those sessions readable.
            refreshToken = prefs.getString(KEY_REFRESH_TOKEN_ENC, null)?.let(::decrypt),
            expiresAtMs = prefs.getLong(KEY_EXPIRES_AT_MS, 0L),
        )
    }

    fun getAccessToken(): String? = getSession()?.accessToken

    fun getSharedFolderPath(): String {
        val saved = prefs.getString(KEY_SHARED_FOLDER, null)
        val normalized = normalizeDiskFolderPath(saved ?: DEFAULT_SHARED_FOLDER)
        // Migrate the old app default to the actual shared folder location.
        // The invited account may still resolve to a different path; sync discovery handles that.
        return if (
            normalized.equals("disk:/OnlyForUs", ignoreCase = true) ||
            normalized.equals("disk:/onlyforus", ignoreCase = true) ||
            normalized.equals("disk:/OnlyForUs/OnlyForUsCloud", ignoreCase = true)
        ) {
            DEFAULT_SHARED_FOLDER
        } else {
            normalized
        }
    }

    fun setSharedFolderPath(path: String) {
        val saved = prefs.edit()
            .putString(KEY_SHARED_FOLDER, normalizeDiskFolderPath(path))
            .commit()
        check(saved) { "Не удалось сохранить путь общей папки Яндекс Диска." }
    }

    fun getLastSyncedAt(): Long = prefs.getLong(KEY_LAST_SYNCED_AT, 0L)

    fun setLastSyncedAt(timestampMs: Long) {
        prefs.edit().putLong(KEY_LAST_SYNCED_AT, timestampMs).apply()
    }

    fun clearSession() {
        prefs.edit()
            .remove(KEY_TOKEN_ENC)
            .remove(KEY_REFRESH_TOKEN_ENC)
            .remove(KEY_EXPIRES_AT_MS)
            .remove(KEY_USER_ID)
            .remove(KEY_LOGIN)
            .remove(KEY_DISPLAY_NAME)
            .apply()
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
        private const val PREFS_NAME = "onlyforus_yandex_session_v1"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "onlyforus_yandex_token_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_TOKEN_ENC = "token_enc"
        private const val KEY_REFRESH_TOKEN_ENC = "refresh_token_enc"
        private const val KEY_EXPIRES_AT_MS = "expires_at_ms"
        private const val KEY_USER_ID = "user_id"
        private const val KEY_LOGIN = "login"
        private const val KEY_DISPLAY_NAME = "display_name"
        private const val KEY_SHARED_FOLDER = "shared_folder_path"
        private const val KEY_LAST_SYNCED_AT = "last_synced_at"
        const val DEFAULT_SHARED_FOLDER = "disk:/onlyforus/onlyforuscloud"

        fun normalizeDiskFolderPath(raw: String): String {
            val cleaned = raw.trim()
                .removePrefix("disk:/")
                .removePrefix("disk:")
                .trim('/')
            val safeSegments = cleaned
                .split('/')
                .map { it.trim() }
                .filter { it.isNotEmpty() && it != "." && it != ".." }
            return if (safeSegments.isEmpty()) {
                DEFAULT_SHARED_FOLDER
            } else {
                "disk:/${safeSegments.joinToString("/")}"
            }
        }
    }
}
