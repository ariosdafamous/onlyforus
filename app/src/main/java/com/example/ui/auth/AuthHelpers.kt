package com.example.ui.auth

import android.content.Context
import android.util.Log
import com.example.data.yandex.YandexSession
import com.example.data.yandex.YandexSessionStore
import com.example.data.yandex.YandexUserApi
import com.yandex.authsdk.YandexAuthLoginOptions
import com.yandex.authsdk.YandexAuthOptions
import com.yandex.authsdk.YandexAuthSdk
import com.yandex.authsdk.internal.strategy.LoginType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

fun createYandexAuthSdk(context: Context): YandexAuthSdk =
    YandexAuthSdk.create(YandexAuthOptions(context))

fun createYandexLoginOptions(): YandexAuthLoginOptions =
    YandexAuthLoginOptions(LoginType.NATIVE)

fun completeYandexSignIn(
    accessToken: String,
    sessionStore: YandexSessionStore,
    userApi: YandexUserApi = YandexUserApi(),
    scope: CoroutineScope,
    onSuccess: (YandexSession) -> Unit,
    onError: (String) -> Unit,
) {
    scope.launch {
        try {
            val info = userApi.fetchUserInfo(accessToken)
            val session = YandexSession(
                userId = info.id,
                login = info.login,
                displayName = info.displayName,
                accessToken = accessToken,
            )
            sessionStore.saveSession(session)
            onSuccess(session)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("YandexAuth", "Failed to load Yandex user info: ${e.message}")
            onError(e.localizedMessage ?: "Не удалось загрузить профиль Яндекс ID")
        }
    }
}
