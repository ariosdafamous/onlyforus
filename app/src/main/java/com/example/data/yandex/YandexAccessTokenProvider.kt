package com.example.data.yandex

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Supplies a usable Yandex access token and safely persists rotated refresh tokens. */
class YandexAccessTokenProvider(
    private val sessionStore: YandexSessionStore,
    private val oauthClient: YandexOAuthClient,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val refreshWindowMs: Long = 60_000L,
) {
    private val refreshMutex = processRefreshMutex

    suspend fun getAccessToken(): String? {
        val current = sessionStore.getSession() ?: return null
        if (current.expiresAtMs <= 0L || current.expiresAtMs > nowMs() + refreshWindowMs) {
            return current.accessToken
        }
        val refreshToken = current.refreshToken?.takeIf { it.isNotBlank() } ?: return current.accessToken

        return refreshMutex.withLock {
            // Another request may have refreshed the session while this one waited.
            val latest = sessionStore.getSession() ?: return@withLock null
            if (latest.expiresAtMs <= 0L || latest.expiresAtMs > nowMs() + refreshWindowMs) {
                return@withLock latest.accessToken
            }
            val latestRefreshToken = latest.refreshToken?.takeIf { it.isNotBlank() }
                ?: return@withLock latest.accessToken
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
