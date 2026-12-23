package com.example.data.yandex

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Base64
import com.example.data.SyncApiException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.TimeUnit

data class YandexAuthAttempt(
    val authorizationUrl: String,
    val codeVerifier: String,
)

data class YandexOAuthTokens(
    val accessToken: String,
    val refreshToken: String?,
    val expiresInSeconds: Long,
)

class YandexOAuthClient(
    context: Context,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build(),
) : YandexTokenRefresher {
    private val appContext = context.applicationContext
    private val clientId: String by lazy {
        @Suppress("DEPRECATION")
        val info = appContext.packageManager.getApplicationInfo(
            appContext.packageName,
            PackageManager.GET_META_DATA,
        )
        info.metaData?.getString("com.yandex.auth.CLIENT_ID")
            ?.takeIf { it.isNotBlank() }
            ?: error("Не найден Client ID приложения Яндекс OAuth")
    }

    fun createAuthAttempt(): YandexAuthAttempt {
        val verifier = YandexPkce.createVerifier()
        val challenge = YandexPkce.createChallenge(verifier)
        val deviceId = getDeviceId()
        val model = getDeviceName()

        val url = okhttp3.HttpUrl.Builder()
            .scheme("https")
            .host(OAUTH_HOST)
            .addPathSegment("authorize")
            .addQueryParameter("response_type", "code")
            .addQueryParameter("client_id", clientId)
            .addQueryParameter("redirect_uri", REDIRECT_URI)
            .addQueryParameter("device_id", deviceId)
            .addQueryParameter("device_name", model)
            .addQueryParameter("force_confirm", "yes")
            .addQueryParameter("code_challenge", challenge)
            .addQueryParameter("code_challenge_method", "S256")
            .build()

        return YandexAuthAttempt(url.toString(), verifier)
    }

    suspend fun exchangeCode(code: String, codeVerifier: String): YandexOAuthTokens =
        withContext(Dispatchers.IO) {
            val cleanCode = code.trim()
            require(cleanCode.length in 1..512 && cleanCode.all { it.code in 33..126 }) {
                "Код подтверждения Яндекса имеет недопустимый формат"
            }
            require(codeVerifier.isNotBlank()) { "Не найден ключ текущей авторизации. Начните вход заново." }

            val body = FormBody.Builder()
                .add("grant_type", "authorization_code")
                .add("code", cleanCode)
                .add("client_id", clientId)
                .add("device_id", getDeviceId())
                .add("device_name", getDeviceName())
                .add("code_verifier", codeVerifier)
                .build()
            val request = Request.Builder()
                .url("https://$OAUTH_HOST/token")
                .header("Accept", "application/json")
                .post(body)
                .build()

            httpClient.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                val json = runCatching { JSONObject(raw) }.getOrNull()
                if (!response.isSuccessful) {
                    val description = json?.optString("error_description")
                        ?.takeIf { it.isNotBlank() }
                        ?: json?.optString("error")?.takeIf { it.isNotBlank() }
                        ?: "Ошибка Яндекс OAuth (${response.code})"
                    throw SyncApiException(response.code, description)
                }
                val result = json ?: throw SyncApiException(502, "Яндекс OAuth вернул некорректный ответ")
                val accessToken = result.optString("access_token").takeIf { it.isNotBlank() }
                    ?: throw SyncApiException(502, "Яндекс OAuth не вернул access_token")
                val expiresIn = result.optLong("expires_in", 0L)
                if (expiresIn <= 0L) {
                    throw SyncApiException(502, "Яндекс OAuth не вернул срок действия токена")
                }
                YandexOAuthTokens(
                    accessToken = accessToken,
                    refreshToken = result.optString("refresh_token").takeIf { it.isNotBlank() },
                    expiresInSeconds = expiresIn,
                )
            }
        }

    override suspend fun refreshToken(refreshToken: String): YandexOAuthTokens =
        withContext(Dispatchers.IO) {
            require(refreshToken.isNotBlank()) { "Не найден refresh-токен Яндекс OAuth" }
            // Yandex documents client_id/client_secret as additional parameters for refresh.
            // A mobile public client must never embed client_secret in the APK.
            val body = FormBody.Builder()
                .add("grant_type", "refresh_token")
                .add("refresh_token", refreshToken)
                .add("client_id", clientId)
                .build()
            val request = Request.Builder()
                .url("https://$OAUTH_HOST/token")
                .header("Accept", "application/json")
                .post(body)
                .build()

            httpClient.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                val json = runCatching { JSONObject(raw) }.getOrNull()
                if (!response.isSuccessful) {
                    val errorCode = json?.optString("error")?.takeIf { it.isNotBlank() }
                    if (errorCode == "invalid_grant") {
                        throw SyncApiException(
                            httpCode = 401,
                            message = "Сессия Яндекса истекла или была отозвана. Войдите заново.",
                            errorCode = errorCode,
                        )
                    }
                    val description = json?.optString("error_description")
                        ?.takeIf { it.isNotBlank() }
                        ?: errorCode
                        ?: "Ошибка обновления токена Яндекс OAuth (${response.code})"
                    throw SyncApiException(response.code, description, errorCode)
                }
                val result = json ?: throw SyncApiException(502, "Яндекс OAuth вернул некорректный ответ")
                val accessToken = result.optString("access_token").takeIf { it.isNotBlank() }
                    ?: throw SyncApiException(502, "Яндекс OAuth не вернул access_token")
                val expiresIn = result.optLong("expires_in", 0L)
                if (expiresIn <= 0L) {
                    throw SyncApiException(502, "Яндекс OAuth не вернул срок действия токена")
                }
                YandexOAuthTokens(
                    accessToken = accessToken,
                    refreshToken = result.optString("refresh_token").takeIf { it.isNotBlank() } ?: refreshToken,
                    expiresInSeconds = expiresIn,
                )
            }
        }

    private fun getDeviceId(): String =
        appContext.getSharedPreferences(DEVICE_PREFS, Context.MODE_PRIVATE).let { prefs ->
            prefs.getString(KEY_DEVICE_ID, null) ?: UUID.randomUUID().toString().also {
                prefs.edit().putString(KEY_DEVICE_ID, it).apply()
            }
        }

    private fun getDeviceName(): String = Build.MODEL.orEmpty().take(100).ifBlank { "Android" }

    companion object {
        const val REDIRECT_URI = "https://oauth.yandex.ru/verification_code"
        private const val OAUTH_HOST = "oauth.yandex.ru"
        private const val DEVICE_PREFS = "onlyforus_yandex_oauth_device"
        private const val KEY_DEVICE_ID = "device_id"
    }
}

internal object YandexPkce {
    fun createVerifier(): String {
        val bytes = ByteArray(32).also(SecureRandom()::nextBytes)
        return Base64.encodeToString(
            bytes,
            Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP,
        )
    }

    fun createChallenge(verifier: String): String =
        Base64.encodeToString(
            MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)),
            Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP,
        )
}
