package com.example.data.yandex

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.coroutineScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class YandexAccessTokenProviderTest {
    @Test
    fun unknownExpiryWithRefreshToken_refreshesAndPersistsRotatedTokens() = runBlocking {
        val store = FakeSessionRepository(
            YandexSession("user", "login", "name", "old-access", "old-refresh", 0L),
        )
        var receivedRefreshToken: String? = null
        val provider = YandexAccessTokenProvider(
            sessionStore = store,
            oauthClient = YandexTokenRefresher { refreshToken ->
                receivedRefreshToken = refreshToken
                YandexOAuthTokens("new-access", "rotated-refresh", 3600L)
            },
            nowMs = { 10_000L },
        )

        assertEquals("new-access", provider.getAccessToken())
        assertEquals("old-refresh", receivedRefreshToken)
        assertEquals("rotated-refresh", store.currentSession?.refreshToken)
        assertEquals(3_610_000L, store.currentSession?.expiresAtMs)
    }

    @Test
    fun validAccessToken_doesNotRefresh() = runBlocking {
        val store = FakeSessionRepository(
            YandexSession("user", "login", "name", "still-valid", "refresh", 500_000L),
        )
        var refreshCalls = 0
        val provider = YandexAccessTokenProvider(
            sessionStore = store,
            oauthClient = YandexTokenRefresher {
                refreshCalls++
                YandexOAuthTokens("unexpected", "refresh", 3600L)
            },
            nowMs = { 10_000L },
        )

        assertEquals("still-valid", provider.getAccessToken())
        assertEquals(0, refreshCalls)
    }

    @Test
    fun parallelRequests_refreshOnlyOnceAndShareRotatedSession() = runBlocking {
        val store = FakeSessionRepository(
            YandexSession("user", "login", "name", "old-access", "old-refresh", 1L),
        )
        var refreshCalls = 0
        val provider = YandexAccessTokenProvider(
            sessionStore = store,
            oauthClient = YandexTokenRefresher {
                refreshCalls++
                delay(30)
                YandexOAuthTokens("new-access", "new-refresh", 3600L)
            },
            nowMs = { 10_000L },
        )

        val tokens = coroutineScope {
            listOf(async { provider.getAccessToken() }, async { provider.getAccessToken() }).map { it.await() }
        }

        assertEquals(listOf("new-access", "new-access"), tokens)
        assertEquals(1, refreshCalls)
    }

    @Test
    fun expiredAccessTokenWithoutRefreshToken_returnsNull() = runBlocking {
        val provider = YandexAccessTokenProvider(
            sessionStore = FakeSessionRepository(
                YandexSession("user", "login", "name", "expired-access", null, 5_000L),
            ),
            oauthClient = YandexTokenRefresher { error("Refresh must not run") },
            nowMs = { 10_000L },
        )

        assertNull(provider.getAccessToken())
    }

    @Test
    fun legacySessionWithoutKnownExpiry_keepsExistingAccessToken() = runBlocking {
        val provider = YandexAccessTokenProvider(
            sessionStore = FakeSessionRepository(
                YandexSession("user", "login", "name", "legacy-access", null, 0L),
            ),
            oauthClient = YandexTokenRefresher { error("Refresh must not run") },
            nowMs = { 10_000L },
        )

        assertEquals("legacy-access", provider.getAccessToken())
    }

    @Test
    fun missingSession_returnsNull() = runBlocking {
        val provider = YandexAccessTokenProvider(
            sessionStore = FakeSessionRepository(null),
            oauthClient = YandexTokenRefresher { error("Refresh must not run") },
        )

        assertNull(provider.getAccessToken())
    }

    private class FakeSessionRepository(var currentSession: YandexSession?) : YandexSessionRepository {
        override fun getSession(): YandexSession? = currentSession
        override fun saveSession(session: YandexSession) {
            this.currentSession = session
        }
    }
}
