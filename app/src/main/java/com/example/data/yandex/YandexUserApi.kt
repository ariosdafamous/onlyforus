package com.example.data.yandex

import com.example.data.SyncApiException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class YandexUserInfo(
    val id: String,
    val login: String,
    val displayName: String,
)

class YandexUserApi(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build(),
) {
    suspend fun fetchUserInfo(accessToken: String): YandexUserInfo = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("https://login.yandex.ru/info?format=json")
            .header("Authorization", "OAuth $accessToken")
            .header("Accept", "application/json")
            .get()
            .build()

        httpClient.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw SyncApiException(
                    httpCode = response.code,
                    message = "Не удалось получить профиль Яндекс ID (${response.code})",
                )
            }
            val json = JSONObject(body)
            val id = json.optString("id").trim()
            if (id.isBlank()) {
                throw SyncApiException(502, "Ответ Яндекс ID не содержит идентификатор пользователя")
            }
            val login = json.optString("login").trim()
            val displayName = json.optString("display_name").trim()
                .ifBlank { json.optString("first_name").trim() }
                .ifBlank { login }
                .ifBlank { "Пользователь Яндекса" }
            YandexUserInfo(
                id = id,
                login = login,
                displayName = displayName,
            )
        }
    }
}
