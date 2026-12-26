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

internal interface SessionTokenCipher {
    fun encrypt(plaintext: String): String
    fun decrypt(encoded: String): String?
}

class YandexSessionStore internal constructor(
    context: Context,
    private val tokenCipher: SessionTokenCipher,
) : YandexSessionRepository {

    constructor(context: Context) : this(context, AndroidKeyStoreSessionCipher())

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun saveSession(session: YandexSession) {
        val encryptedToken = tokenCipher.encrypt(session.accessToken)
        val encryptedRefreshToken = session.refreshToken
            ?.takeIf { it.isNotBlank() }
            ?.let(tokenCipher::encrypt)
        val previousUserId = prefs.getString(KEY_USER_ID, null)?.takeIf { it.isNotBlank() }
        val legacyOwner = prefs.getString(KEY_SHARED_FOLDER_LEGACY_OWNER, null)
        val hasLegacyPath = !prefs.getString(KEY_SHARED_FOLDER, null).isNullOrBlank()
        val editor = prefs.edit()
            .putString(KEY_TOKEN_ENC, encryptedToken)
            .putString(KEY_REFRESH_TOKEN_ENC, encryptedRefreshToken)
            .putLong(KEY_EXPIRES_AT_MS, session.expiresAtMs.coerceAtLeast(0L))
            .putString(KEY_USER_ID, session.userId)
            .putString(KEY_LOGIN, session.login)
            .putString(KEY_DISPLAY_NAME, session.displayName)
        if (hasLegacyPath && legacyOwner.isNullOrBlank()) {
            // The old account must be attributed before KEY_USER_ID is overwritten.
            // If even the previous userId is unknown, block automatic claiming.
            editor.putString(
                KEY_SHARED_FOLDER_LEGACY_OWNER,
                previousUserId ?: LEGACY_OWNER_UNKNOWN,
            )
        }
        // Persist rotated refresh tokens and ownership together before reporting success.
        // apply() is asynchronous and could leave the old state on disk after a crash.
        val saved = editor.commit()
        check(saved) { "Не удалось сохранить обновлённую сессию Яндекса." }
    }

    override fun getSession(): YandexSession? {
        val encrypted = prefs.getString(KEY_TOKEN_ENC, null) ?: return null
        val userId = prefs.getString(KEY_USER_ID, null)?.takeIf { it.isNotBlank() } ?: return null
        val token = tokenCipher.decrypt(encrypted) ?: return null
        return YandexSession(
            userId = userId,
            login = prefs.getString(KEY_LOGIN, "").orEmpty(),
            displayName = prefs.getString(KEY_DISPLAY_NAME, "").orEmpty(),
            accessToken = token,
            // Older installations only have an access token. Keep those sessions readable.
            refreshToken = prefs.getString(KEY_REFRESH_TOKEN_ENC, null)?.let(tokenCipher::decrypt),
            expiresAtMs = prefs.getLong(KEY_EXPIRES_AT_MS, 0L),
        )
    }

    fun getAccessToken(): String? = getSession()?.accessToken

    fun getSharedFolderPath(): String {
        val userId = getSession()?.userId
        return if (userId.isNullOrBlank()) {
            readLegacyOrFallbackPath()
        } else {
            bindLegacyPathToExistingSession(userId)
            getSharedFolderPathForUser(userId)
        }
    }

    fun getSharedFolderPathForUser(userId: String): String {
        val userKey = sharedFolderKey(userId)
        val saved = prefs.getString(userKey, null)
        if (!saved.isNullOrBlank()) return normalizeStoredPath(saved)

        // One-time compatibility migration from the pre-1.0.12 global key.
        // Migrate only when this account is the confirmed owner. The old key
        // is intentionally kept and never removed here.
        val legacy = prefs.getString(KEY_SHARED_FOLDER, null)
        if (!legacy.isNullOrBlank()) {
            val legacyOwner = prefs.getString(KEY_SHARED_FOLDER_LEGACY_OWNER, null)
            if (
                !legacyOwner.isNullOrBlank() &&
                legacyOwner != LEGACY_OWNER_UNKNOWN &&
                legacyOwner == userId
            ) {
                val migrated = normalizeStoredPath(legacy)
                val committed = prefs.edit()
                    .putString(userKey, migrated)
                    .putString(KEY_SHARED_FOLDER_LEGACY_OWNER, userId)
                    .commit()
                if (committed) return migrated
                // Keep using the value for this read; the legacy key stays untouched
                // and a later call can retry the atomic migration.
                return migrated
            }
        }
        return DEFAULT_SHARED_FOLDER
    }

    private fun bindLegacyPathToExistingSession(userId: String) {
        val hasLegacyPath = !prefs.getString(KEY_SHARED_FOLDER, null).isNullOrBlank()
        val legacyOwner = prefs.getString(KEY_SHARED_FOLDER_LEGACY_OWNER, null)
        if (!hasLegacyPath || !legacyOwner.isNullOrBlank()) return
        // Only an already persisted session from a pre-1.0.12 installation can
        // reach this branch. New sign-ins go through saveSession(), which
        // attributes the legacy path to the previous user first.
        prefs.edit()
            .putString(KEY_SHARED_FOLDER_LEGACY_OWNER, userId)
            .commit()
    }

    fun setSharedFolderPath(path: String) {
        val userId = getSession()?.userId
        if (userId.isNullOrBlank()) {
            // Compatibility for callers without an active session (older tests/fixtures).
            val saved = prefs.edit()
                .putString(KEY_SHARED_FOLDER, normalizeStoredPath(path))
                .commit()
            check(saved) { "Не удалось сохранить путь общей папки Яндекс Диска." }
        } else {
            setSharedFolderPathForUser(path, userId)
        }
    }

    fun setSharedFolderPathForUser(path: String, userId: String) {
        val saved = prefs.edit()
            .putString(sharedFolderKey(userId), normalizeStoredPath(path))
            .commit()
        check(saved) { "Не удалось сохранить путь общей папки Яндекс Диска." }
    }

    private fun readLegacyOrFallbackPath(): String =
        normalizeStoredPath(prefs.getString(KEY_SHARED_FOLDER, null))

    private fun normalizeStoredPath(raw: String?): String {
        val normalized = normalizeDiskFolderPath(raw ?: DEFAULT_SHARED_FOLDER)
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

    private fun sharedFolderKey(userId: String): String =
        "$KEY_SHARED_FOLDER_USER_PREFIX$userId"

    fun getLastSyncedAt(): Long = prefs.getLong(KEY_LAST_SYNCED_AT, 0L)

    fun setLastSyncedAt(timestampMs: Long) {
        prefs.edit().putLong(KEY_LAST_SYNCED_AT, timestampMs).apply()
    }

    fun clearSession() {
        val currentUserId = prefs.getString(KEY_USER_ID, null)?.takeIf { it.isNotBlank() }
        val legacyOwner = prefs.getString(KEY_SHARED_FOLDER_LEGACY_OWNER, null)
        val hasLegacyPath = !prefs.getString(KEY_SHARED_FOLDER, null).isNullOrBlank()
        val editor = prefs.edit()
            .remove(KEY_TOKEN_ENC)
            .remove(KEY_REFRESH_TOKEN_ENC)
            .remove(KEY_EXPIRES_AT_MS)
            .remove(KEY_USER_ID)
            .remove(KEY_LOGIN)
            .remove(KEY_DISPLAY_NAME)
        if (legacyOwner.isNullOrBlank() && hasLegacyPath) {
            // Bind an unclaimed legacy path to the outgoing account before logout.
            // If the outgoing userId is already gone, block automatic claiming.
            editor.putString(
                KEY_SHARED_FOLDER_LEGACY_OWNER,
                currentUserId ?: LEGACY_OWNER_UNKNOWN,
            )
        }
        // Per-account folder paths, owner marker and the legacy global path are kept.
        // The ownership marker and session removal must reach disk together.
        val saved = editor.commit()
        check(saved) { "Не удалось завершить выход из аккаунта." }
    }

    private class AndroidKeyStoreSessionCipher : SessionTokenCipher {
        override fun encrypt(plaintext: String): String {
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

        override fun decrypt(encoded: String): String? = runCatching {
            val combined = Base64.decode(encoded, Base64.NO_WRAP)
            val ivLength = combined[0].toInt() and 0xFF
            val iv = combined.copyOfRange(1, 1 + ivLength)
            val ciphertext = combined.copyOfRange(1 + ivLength, combined.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        }.getOrNull()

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
    }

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
        private const val KEY_SHARED_FOLDER_USER_PREFIX = "shared_folder_path_user_"
        private const val KEY_SHARED_FOLDER_LEGACY_OWNER = "shared_folder_path_legacy_owner"
        private const val KEY_LAST_SYNCED_AT = "last_synced_at"
        internal const val LEGACY_OWNER_UNKNOWN = "__unknown_account__"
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
