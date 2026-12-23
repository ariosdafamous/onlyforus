package com.example.ui.auth

import android.util.Log
import com.example.data.yandex.YandexOAuthClient
import com.example.data.yandex.YandexSession
import com.example.data.yandex.YandexSessionStore
import com.example.data.yandex.YandexUserApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

fun completeYandexSignIn(
    code: String,
    codeVerifier: String,
    oauthClient: YandexOAuthClient,
    sessionStore: YandexSessionStore,
    userApi: YandexUserApi = YandexUserApi(),
    scope: CoroutineScope,
    onSuccess: (YandexSession) -> Unit,
    onError: (String) -> Unit,
) {
    scope.launch {
        try {
            val tokens = oauthClient.exchangeCode(code, codeVerifier)
            val info = userApi.fetchUserInfo(tokens.accessToken)
            val expiresAtMs = System.currentTimeMillis() + tokens.expiresInSeconds * 1_000L
            val session = YandexSession(
                userId = info.id,
                login = info.login,
                displayName = info.displayName,
                accessToken = tokens.accessToken,
                refreshToken = tokens.refreshToken,
                expiresAtMs = expiresAtMs,
            )
            sessionStore.saveSession(session)
            onSuccess(session)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("YandexAuth", "Failed to exchange Yandex authorization code: ${e.message}")
            onError(e.localizedMessage ?: "Не удалось войти через Яндекс ID")
        }
    }
}
