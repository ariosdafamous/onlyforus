package com.example.data.yandex

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class YandexSharedFolderPathTest {

    private lateinit var context: Context
    private lateinit var store: YandexSessionStore

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        store = YandexSessionStore(context, PlainTokenCipher())
    }

    @Test
    fun twoUsersGetSeparateSavedPaths() {
        store.saveSession(session(USER_A))
        store.setSharedFolderPath("disk:/folder-a")

        store.saveSession(session(USER_B))
        assertEquals(YandexSessionStore.DEFAULT_SHARED_FOLDER, store.getSharedFolderPath())
        store.setSharedFolderPath("disk:/folder-b")

        assertEquals("disk:/folder-a", store.getSharedFolderPathForUser(USER_A))
        assertEquals("disk:/folder-b", store.getSharedFolderPathForUser(USER_B))
        assertNotEquals(
            store.getSharedFolderPathForUser(USER_A),
            store.getSharedFolderPathForUser(USER_B),
        )
        assertEquals("disk:/folder-b", store.getSharedFolderPath())
    }

    @Test
    fun legacyGlobalPathMigratesToExistingActiveUserWithoutBeingDeleted() {
        seedLegacyPrefs(userId = USER_A, token = "token-$USER_A")

        assertEquals(LEGACY_PATH, store.getSharedFolderPath())

        val prefs = prefs()
        assertEquals(LEGACY_PATH, prefs.getString(KEY_SHARED_FOLDER, null))
        assertEquals(LEGACY_PATH, prefs.getString(userKey(USER_A), null))
        assertEquals(USER_A, prefs.getString(KEY_LEGACY_OWNER, null))

        store.clearSession()
        assertEquals(LEGACY_PATH, store.getSharedFolderPath())
    }

    @Test
    fun newAccountDoesNotInheritPreviousLegacyPath() {
        seedLegacyPrefs(userId = USER_A, token = "token-$USER_A")
        assertEquals(LEGACY_PATH, store.getSharedFolderPath())

        store.clearSession()
        store.saveSession(session(USER_B))

        assertEquals(YandexSessionStore.DEFAULT_SHARED_FOLDER, store.getSharedFolderPath())
        assertEquals(
            YandexSessionStore.DEFAULT_SHARED_FOLDER,
            store.getSharedFolderPathForUser(USER_B),
        )
        assertEquals(LEGACY_PATH, store.getSharedFolderPathForUser(USER_A))
    }

    @Test
    fun logoutAndReloginKeepEachAccountsOwnPath() {
        store.saveSession(session(USER_A))
        store.setSharedFolderPath("disk:/folder-a")
        store.clearSession()

        assertEquals("disk:/folder-a", store.getSharedFolderPathForUser(USER_A))

        store.saveSession(session(USER_A))
        assertEquals("disk:/folder-a", store.getSharedFolderPath())

        store.clearSession()
        store.saveSession(session(USER_B))
        assertEquals(YandexSessionStore.DEFAULT_SHARED_FOLDER, store.getSharedFolderPath())
        store.setSharedFolderPath("disk:/folder-b")

        store.clearSession()
        store.saveSession(session(USER_A))
        assertEquals("disk:/folder-a", store.getSharedFolderPath())

        store.clearSession()
        store.saveSession(session(USER_B))
        assertEquals("disk:/folder-b", store.getSharedFolderPath())
    }

    @Test
    fun logoutBindsUnmigratedLegacyPathToOutgoingAccount() {
        seedLegacyPrefs(userId = USER_A, token = "token-$USER_A")
        store.clearSession()

        assertEquals(USER_A, prefs().getString(KEY_LEGACY_OWNER, null))
        assertEquals(LEGACY_PATH, prefs().getString(KEY_SHARED_FOLDER, null))

        store.saveSession(session(USER_B))
        assertEquals(YandexSessionStore.DEFAULT_SHARED_FOLDER, store.getSharedFolderPath())
        assertEquals(LEGACY_PATH, store.getSharedFolderPathForUser(USER_A))
    }

    @Test
    fun loginBAfterClearedTokenOfADoesNotInheritLegacyPath() {
        seedLegacyPrefs(userId = USER_A, token = null, owner = null)

        store.saveSession(session(USER_B))

        val prefs = prefs()
        assertEquals(USER_B, prefs.getString(KEY_USER_ID, null))
        assertEquals(USER_A, prefs.getString(KEY_LEGACY_OWNER, null))
        assertEquals(LEGACY_PATH, prefs.getString(KEY_SHARED_FOLDER, null))
        assertNull(prefs.getString(userKey(USER_B), null))
        assertEquals(YandexSessionStore.DEFAULT_SHARED_FOLDER, store.getSharedFolderPath())
        assertEquals(LEGACY_PATH, store.getSharedFolderPathForUser(USER_A))
    }

    @Test
    fun loginWithMissingUserIdMarksLegacyOwnerUnknownAndDoesNotInherit() {
        seedLegacyPrefs(userId = null, token = null, owner = null)

        store.saveSession(session(USER_B))

        val prefs = prefs()
        assertEquals(
            YandexSessionStore.LEGACY_OWNER_UNKNOWN,
            prefs.getString(KEY_LEGACY_OWNER, null),
        )
        assertEquals(LEGACY_PATH, prefs.getString(KEY_SHARED_FOLDER, null))
        assertNull(prefs.getString(userKey(USER_B), null))
        assertEquals(YandexSessionStore.DEFAULT_SHARED_FOLDER, store.getSharedFolderPath())
    }

    @Test
    fun logoutWithoutUserIdMarksLegacyOwnerUnknown() {
        seedLegacyPrefs(userId = null, token = null, owner = null)

        store.clearSession()

        assertEquals(
            YandexSessionStore.LEGACY_OWNER_UNKNOWN,
            prefs().getString(KEY_LEGACY_OWNER, null),
        )
        assertEquals(LEGACY_PATH, prefs().getString(KEY_SHARED_FOLDER, null))

        store.saveSession(session(USER_B))
        assertEquals(YandexSessionStore.DEFAULT_SHARED_FOLDER, store.getSharedFolderPath())
        assertEquals(
            YandexSessionStore.LEGACY_OWNER_UNKNOWN,
            prefs().getString(KEY_LEGACY_OWNER, null),
        )
    }

    @Test
    fun clearSessionWithClearedTokenButKnownUserIdBindsOutgoingUser() {
        seedLegacyPrefs(userId = USER_A, token = null, owner = null)

        store.clearSession()

        assertEquals(USER_A, prefs().getString(KEY_LEGACY_OWNER, null))
        assertEquals(LEGACY_PATH, prefs().getString(KEY_SHARED_FOLDER, null))
        store.saveSession(session(USER_B))
        assertEquals(YandexSessionStore.DEFAULT_SHARED_FOLDER, store.getSharedFolderPath())
    }

    @Test
    fun unownedLegacyPathDoesNotMigrateForArbitraryUser() {
        seedLegacyPrefs(userId = null, token = null, owner = null)

        assertEquals(
            YandexSessionStore.DEFAULT_SHARED_FOLDER,
            store.getSharedFolderPathForUser(USER_B),
        )

        assertNull(prefs().getString(userKey(USER_B), null))
        assertNull(prefs().getString(KEY_LEGACY_OWNER, null))
        assertEquals(LEGACY_PATH, prefs().getString(KEY_SHARED_FOLDER, null))
    }

    @Test
    fun legacyPathMigratesOnlyForConfirmedOwner() {
        seedLegacyPrefs(userId = null, token = null, owner = USER_A)

        assertEquals(
            YandexSessionStore.DEFAULT_SHARED_FOLDER,
            store.getSharedFolderPathForUser(USER_B),
        )
        assertNull(prefs().getString(userKey(USER_B), null))
        assertEquals(LEGACY_PATH, store.getSharedFolderPathForUser(USER_A))
        assertEquals(LEGACY_PATH, prefs().getString(KEY_SHARED_FOLDER, null))
    }

    private fun seedLegacyPrefs(
        userId: String?,
        token: String? = null,
        owner: String? = null,
    ) {
        val editor = prefs().edit()
            .clear()
            .putString(KEY_SHARED_FOLDER, LEGACY_PATH)
        if (userId != null) {
            editor.putString(KEY_USER_ID, userId)
            editor.putString(KEY_LOGIN, userId)
            editor.putString(KEY_DISPLAY_NAME, userId)
        }
        if (token != null) {
            editor.putString(KEY_TOKEN_ENC, PlainTokenCipher().encrypt(token))
        }
        if (owner != null) {
            editor.putString(KEY_LEGACY_OWNER, owner)
        }
        editor.commit()
    }

    private fun prefs() = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun userKey(userId: String) = "shared_folder_path_user_$userId"

    private fun session(userId: String) = YandexSession(
        userId = userId,
        login = userId,
        displayName = userId,
        accessToken = "token-$userId",
        refreshToken = "refresh-$userId",
        expiresAtMs = 123L,
    )

    private class PlainTokenCipher : SessionTokenCipher {
        override fun encrypt(plaintext: String): String = PREFIX + plaintext

        override fun decrypt(encoded: String): String? =
            encoded.takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX)

        private companion object {
            const val PREFIX = "plain:"
        }
    }

    private companion object {
        const val PREFS_NAME = "onlyforus_yandex_session_v1"
        const val KEY_SHARED_FOLDER = "shared_folder_path"
        const val KEY_LEGACY_OWNER = "shared_folder_path_legacy_owner"
        const val KEY_USER_ID = "user_id"
        const val KEY_TOKEN_ENC = "token_enc"
        const val KEY_LOGIN = "login"
        const val KEY_DISPLAY_NAME = "display_name"
        const val USER_A = "user-a"
        const val USER_B = "user-b"
        const val LEGACY_PATH = "disk:/legacy-shared"
    }
}
