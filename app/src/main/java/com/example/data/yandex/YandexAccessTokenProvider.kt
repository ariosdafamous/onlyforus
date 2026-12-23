package com.example.data.yandex

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

interface YandexSessionRepository {
    fun getSession(): YandexSession?
    fun saveSession(session: YandexSession)
}

fun interface YandexTokenRefresher {
    suspend fun refreshToken(refreshToken: String): YandexOAuthTokens
}

/** Supplies a usable Yandex access token and safely persists rotated refresh tokens. */
class YandexAccessTokenProvider(
    private val sessionStore: YandexSessionRepository,
    private val oauthClient: YandexTokenRefresher,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val refreshWindowMs: Long = 60_000L,
) {
    private val refreshMutex = processRefreshMutex

    suspend fun getAccessToken(): String? {
        val current = sessionStore.getSession() ?: return null
        if (current.expiresAtMs > nowMs() + refreshWindowMs) {
            return current.accessToken
        }
        val refreshToken = current.refreshToken?.takeIf { it.isNotBlank() }
            ?: return current.accessToken.takeIf { current.expiresAtMs <= 0L }

        return refreshMutex.withLock {
            // Another request may have refreshed the session while this one waited.
            val latest = sessionStore.getSession() ?: return@withLock null
            if (latest.expiresAtMs > nowMs() + refreshWindowMs) {
                return@withLock latest.accessToken
            }
            val latestRefreshToken = latest.refreshToken?.takeIf { it.isNotBlank() }
                ?: return@withLock latest.accessToken.takeIf { latest.expiresAtMs <= 0L }
            val tokens = oauthClient.refreshToken(latestRefreshToken)
            val refreshed = latest.copy(
                accessToken = tokens.accessToken,
                refreshToken = tokens.refreshToken ?: latestRefreshToken,
                expiresAtMs = nowMs() + tokens.expiresInSeconds * 1_000L,
            )
            sessionStore.saveSession(refreshed)
            refreshed.accessToken
        }
    }

    private companion object {
        // A single process-wide lock prevents parallel refreshes from separate repositories.
        val processRefreshMutex = Mutex()
    }
}
