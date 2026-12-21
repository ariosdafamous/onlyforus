package com.example.data

import com.example.data.gigachat.GigaChatKeyStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.UUID
import java.util.concurrent.TimeUnit

data class GeneratedDateIdea(
    val title: String,
    val details: String,
    val category: IdeaCategory,
)

data class GeneratedGameSuggestion(
    val title: String,
    val genre: String,
    val platform: GamePlatform,
    val coop: Boolean,
    val pitch: String,
)

/**
 * Direct client for Sber's official GigaChat API (Freemium `GIGACHAT_API_PERS`).
 * Uses the user's on-device Authorization Key from [GigaChatKeyStore] — NO secrets are bundled in the APK.
 * TLS verification stays strictly enabled via res/xml/network_security_config.xml (Russian Trusted CA).
 */
class CoupleAiRepository(
    private val authKeyProvider: () -> String? = { null },
    private val modelName: String = DEFAULT_MODEL,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build(),
) {
    private val systemInstruction =
        "Ты — бережный и тактичный помощник для пары: Лёвы (он) и Ульяши (она). " +
            "Всегда пиши по-русски, тепло, живо и естественно, без пафоса, штампов, " +
            "лишних кавычек и markdown-разметки. Соблюдай род: Лёва — мужской, Ульяша — женский."

    private val tokenMutex = Mutex()
    private var cachedToken: String? = null
    private var cachedTokenExpiresAtMs: Long = 0L
    private var cachedTokenSourceKey: String? = null

    fun clearCachedToken() {
        cachedToken = null
        cachedTokenExpiresAtMs = 0L
        cachedTokenSourceKey = null
    }

    suspend fun verifyAuthKey(rawAuthKey: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val cleaned = GigaChatKeyStore.normalizeAuthKey(rawAuthKey)
            if (cleaned.length < 16) {
                throw SyncApiException(
                    httpCode = 400,
                    message = "Похоже, ключ авторизации GigaChat слишком короткий.",
                )
            }
            val token = requestAccessToken(cleaned)
            tokenMutex.withLock {
                cachedToken = token.accessToken
                cachedTokenExpiresAtMs = token.expiresAtMs
                cachedTokenSourceKey = cleaned
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun streamLoveNote(
        author: Partner,
        category: NoteCategory,
        hint: String,
        onChunk: (String) -> Unit,
    ): String {
        val recipient = if (author == Partner.LYOVA) Partner.ULYASHA else Partner.LYOVA
        val prompt = buildString {
            append("Напиши короткую, искреннюю записку (2–4 предложения) от имени ")
            append(author.displayName)
            append(" для ")
            append(if (recipient == Partner.ULYASHA) "Ульяши" else "Лёвы")
            append(". Тип записки: ")
            append(category.label)
            append(".")
            if (hint.isNotBlank()) {
                append(" Тема или деталь от автора: «")
                append(hint.trim())
                append("».")
            }
            append(" Выдай только сам текст записки без подписи, заголовка и кавычек.")
        }
        return callChatText(prompt = prompt, temperature = 0.75, maxTokens = 450, onChunk = onChunk)
    }

    suspend fun streamDailyQuestion(
        lyovaMood: MoodType?,
        ulyashaMood: MoodType?,
        previousQuestion: String?,
        onChunk: (String) -> Unit,
    ): String {
        val prompt = buildString {
            append("Придумай один тёплый, небанальный вопрос для разговора вдвоём вечером (1–2 предложения).")
            if (lyovaMood != null || ulyashaMood != null) {
                append(" Контекст настроения сейчас:")
                lyovaMood?.let { append(" Лёва — ${it.labelFor(Partner.LYOVA)}.") }
                ulyashaMood?.let { append(" Ульяша — ${it.labelFor(Partner.ULYASHA)}.") }
            }
            if (!previousQuestion.isNullOrBlank()) {
                append(" Не повторяй этот вопрос: «")
                append(previousQuestion.take(120))
                append("».")
            }
            append(" Выдай только сам вопрос без вступлений и кавычек.")
        }
        return callChatText(prompt = prompt, temperature = 0.85, maxTokens = 260, onChunk = onChunk)
    }

    suspend fun generateDateIdeas(
        wishHint: String,
        preferredCategory: IdeaCategory?,
        existingTitles: List<String>,
    ): List<GeneratedDateIdea> = withContext(Dispatchers.IO) {
        val prompt = buildString {
            append("Предложи ровно 3 свежие, реалистичные идеи для Лёвы и Ульяши. ")
            if (preferredCategory != null) {
                append("Предпочтительная категория: ${preferredCategory.label} (${preferredCategory.name}). ")
                if (preferredCategory == IdeaCategory.INTIMATE) {
                    append("Сделай идеи 18+ чувственными, игривыми и романтичными для взрослой пары, без вульгарности и грубости. ")
                }
            }
            if (wishHint.isNotBlank()) {
                append("Пожелание пары: «${wishHint.trim()}». ")
            }
            if (existingTitles.isNotEmpty()) {
                append("Не повторяй: ${existingTitles.take(15).joinToString("; ")}. ")
            }
            append(
                "Ответь строго JSON-объектом вида: " +
                    "{\"ideas\":[{\"title\":\"...\",\"details\":\"...\",\"category\":\"DATE|HOME|TRAVEL|GIFT|INTIMATE\"}]} " +
                    "без пояснений и без ```.",
            )
        }

        val payload = buildChatPayload(
            prompt = prompt,
            stream = false,
            temperature = 0.7,
            maxTokens = 1000,
        )

        val rawBody = executeWithTokenRetry { accessToken ->
            val request = Request.Builder()
                .url(GIGACHAT_CHAT_URL)
                .header("Authorization", "Bearer $accessToken")
                .header("Content-Type", "application/json; charset=utf-8")
                .header("Accept", "application/json")
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()
            httpClient.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw SyncApiException(response.code, extractApiError(text, response.code))
                }
                text
            }
        }

        val wrapper = JSONObject(rawBody)
        val modelText = wrapper.optJSONArray("choices")
            ?.optJSONObject(0)
            ?.optJSONObject("message")
            ?.optString("content")
            ?.takeIf { it.isNotBlank() }
            ?: throw SyncApiException(502, "GigaChat вернул пустой ответ.")

        val jsonPayload = extractJsonObject(modelText)
        val array = jsonPayload.getJSONArray("ideas")
        val results = mutableListOf<GeneratedDateIdea>()
        for (i in 0 until array.length()) {
            val item = array.getJSONObject(i)
            val title = item.optString("title").trim()
            val details = item.optString("details").trim()
            val categoryRaw = item.optString("category").trim()
            if (title.isNotBlank()) {
                results.add(
                    GeneratedDateIdea(
                        title = title.take(80),
                        details = details.take(200),
                        category = IdeaCategory.fromStored(categoryRaw),
                    ),
                )
            }
        }
        results
    }

    suspend fun generateGameRecommendations(
        moodHint: String,
        preferredPlatform: GamePlatform?,
        coopOnly: Boolean,
        completedGames: List<GameDoc>,
        wishlistGames: List<GameDoc>,
    ): List<GeneratedGameSuggestion> = withContext(Dispatchers.IO) {
        val loved = completedGames
            .filter { it.rating >= 4 }
            .sortedByDescending { it.rating }
            .take(10)
            .joinToString("; ") { "${it.title} (${it.rating}/5)" }
        val allKnown = (completedGames + wishlistGames)
            .map { it.title }
            .distinct()
            .take(30)
            .joinToString("; ")

        val prompt = buildString {
            append("Посоветуй ровно 3 отличные реальные видеоигры для пары (Лёва и Ульяша). ")
            if (coopOnly) {
                append("Обязательно с кооперативом или комфортной игрой вдвоём. ")
            }
            if (preferredPlatform != null) {
                append("Платформа: ${preferredPlatform.label} (${preferredPlatform.name}). ")
            }
            if (moodHint.isNotBlank()) {
                append("Настроение или пожелание: «${moodHint.trim()}». ")
            }
            if (loved.isNotBlank()) {
                append("Им особенно понравились пройденные игры: $loved. ")
            }
            if (allKnown.isNotBlank()) {
                append("Не предлагай уже известные им игры: $allKnown. ")
            }
            append(
                "Ответь строго JSON-объектом вида: " +
                    "{\"games\":[{\"title\":\"...\",\"genre\":\"...\",\"platform\":\"PC|PS|SWITCH|XBOX|MOBILE|OTHER\",\"coop\":true,\"pitch\":\"1-2 предложения почему зайдёт\"}]} " +
                    "без пояснений и без ```.",
            )
        }

        val payload = buildChatPayload(
            prompt = prompt,
            stream = false,
            temperature = 0.7,
            maxTokens = 1100,
        )

        val rawBody = executeWithTokenRetry { accessToken ->
            val request = Request.Builder()
                .url(GIGACHAT_CHAT_URL)
                .header("Authorization", "Bearer $accessToken")
                .header("Content-Type", "application/json; charset=utf-8")
                .header("Accept", "application/json")
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()
            httpClient.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw SyncApiException(response.code, extractApiError(text, response.code))
                }
                text
            }
        }

        val wrapper = JSONObject(rawBody)
        val modelText = wrapper.optJSONArray("choices")
            ?.optJSONObject(0)
            ?.optJSONObject("message")
            ?.optString("content")
            ?.takeIf { it.isNotBlank() }
            ?: throw SyncApiException(502, "GigaChat вернул пустой ответ.")

        val jsonPayload = extractJsonObject(modelText)
        val array = jsonPayload.getJSONArray("games")
        val results = mutableListOf<GeneratedGameSuggestion>()
        for (i in 0 until array.length()) {
            val item = array.getJSONObject(i)
            val title = item.optString("title").trim()
            if (title.isNotBlank()) {
                results.add(
                    GeneratedGameSuggestion(
                        title = title.take(100),
                        genre = item.optString("genre").trim().take(50),
                        platform = GamePlatform.fromStored(item.optString("platform").trim().uppercase()),
                        coop = item.optBoolean("coop", coopOnly),
                        pitch = item.optString("pitch").trim().take(240),
                    ),
                )
            }
        }
        results
    }

    private suspend fun callChatText(
        prompt: String,
        temperature: Double,
        maxTokens: Int,
        onChunk: (String) -> Unit,
    ): String = withContext(Dispatchers.IO) {
        val payload = buildChatPayload(
            prompt = prompt,
            stream = true,
            temperature = temperature,
            maxTokens = maxTokens,
        )

        executeWithTokenRetry { accessToken ->
            val request = Request.Builder()
                .url(GIGACHAT_CHAT_URL)
                .header("Authorization", "Bearer $accessToken")
                .header("Content-Type", "application/json; charset=utf-8")
                .header("Accept", "text/event-stream, application/json")
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            httpClient.newCall(request).execute().use { response ->
                val contentType = response.header("Content-Type").orEmpty().lowercase()
                if (!response.isSuccessful) {
                    val errBody = response.body?.string().orEmpty()
                    throw SyncApiException(response.code, extractApiError(errBody, response.code))
                }

                if ("text/event-stream" in contentType) {
                    val stream = response.body?.byteStream()
                        ?: throw SyncApiException(502, "Пустой поток ответа от GigaChat.")
                    var accumulated = ""
                    BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { reader ->
                        var line = reader.readLine()
                        while (line != null) {
                            val trimmed = line.trim()
                            if (trimmed.startsWith("data:")) {
                                val data = trimmed.removePrefix("data:").trim()
                                if (data == "[DONE]") break
                                val chunkObj = runCatching { JSONObject(data) }.getOrNull()
                                val delta = chunkObj?.optJSONArray("choices")
                                    ?.optJSONObject(0)
                                    ?.optJSONObject("delta")
                                    ?.optString("content")
                                    .orEmpty()
                                if (delta.isNotEmpty()) {
                                    accumulated += delta
                                    onChunk(accumulated)
                                }
                            }
                            line = reader.readLine()
                        }
                    }
                    accumulated.trim()
                } else {
                    val body = response.body?.string().orEmpty()
                    val text = runCatching {
                        JSONObject(body)
                            .optJSONArray("choices")
                            ?.optJSONObject(0)
                            ?.optJSONObject("message")
                            ?.optString("content")
                    }.getOrNull().orEmpty().trim()
                    if (text.isNotEmpty()) onChunk(text)
                    text
                }
            }
        }
    }

    private suspend fun <T> executeWithTokenRetry(block: (String) -> T): T {
        val authKey = authKeyProvider()?.let(GigaChatKeyStore::normalizeAuthKey)
            ?.takeIf { it.isNotBlank() }
            ?: throw SyncApiException(
                httpCode = 401,
                message = "GigaChat ещё не настроен. Добавьте ключ авторизации в Профиле (раздел GigaChat).",
            )

        val token = getValidAccessToken(authKey, forceRefresh = false)
        return try {
            block(token)
        } catch (e: SyncApiException) {
            if (e.httpCode == 401) {
                val refreshed = getValidAccessToken(authKey, forceRefresh = true)
                block(refreshed)
            } else {
                throw e
            }
        }
    }

    private suspend fun getValidAccessToken(authKey: String, forceRefresh: Boolean): String =
        tokenMutex.withLock {
            val now = System.currentTimeMillis()
            val current = cachedToken
            if (!forceRefresh &&
                current != null &&
                cachedTokenSourceKey == authKey &&
                now < cachedTokenExpiresAtMs - TOKEN_REFRESH_MARGIN_MS
            ) {
                return@withLock current
            }
            val fresh = requestAccessToken(authKey)
            cachedToken = fresh.accessToken
            cachedTokenExpiresAtMs = fresh.expiresAtMs
            cachedTokenSourceKey = authKey
            fresh.accessToken
        }

    private fun requestAccessToken(authKey: String): GigaChatToken {
        val formBody = FormBody.Builder()
            .add("scope", GIGACHAT_SCOPE_PERS)
            .build()

        val request = Request.Builder()
            .url(GIGACHAT_OAUTH_URL)
            .header("Accept", "application/json")
            .header("RqUID", UUID.randomUUID().toString())
            .header("Authorization", "Basic $authKey")
            .post(formBody)
            .build()

        return httpClient.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val msg = when (response.code) {
                    400, 401, 403 -> "Неверный ключ авторизации GigaChat. Проверьте ключ в developers.sber.ru."
                    429 -> "Превышен лимит запросов к GigaChat. Попробуйте чуть позже."
                    else -> extractApiError(raw, response.code)
                }
                throw SyncApiException(response.code, msg)
            }
            val json = JSONObject(raw)
            val token = json.optString("access_token").takeIf { it.isNotBlank() }
                ?: throw SyncApiException(502, "Не удалось получить токен доступа GigaChat.")
            val expiresAt = json.optLong("expires_at", System.currentTimeMillis() + 25 * 60_000L)
            GigaChatToken(accessToken = token, expiresAtMs = expiresAt)
        }
    }

    private fun buildChatPayload(
        prompt: String,
        stream: Boolean,
        temperature: Double,
        maxTokens: Int,
    ): String {
        val messages = JSONArray().apply {
            put(JSONObject().put("role", "system").put("content", systemInstruction))
            put(JSONObject().put("role", "user").put("content", prompt))
        }
        return JSONObject().apply {
            put("model", modelName)
            put("messages", messages)
            put("stream", stream)
            put("temperature", temperature)
            put("max_tokens", maxTokens)
        }.toString()
    }

    private fun extractApiError(raw: String, code: Int): String {
        val obj = runCatching { JSONObject(raw) }.getOrNull()
        val msg = obj?.optString("message")?.takeIf { it.isNotBlank() }
            ?: obj?.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
            ?: obj?.optString("error")?.takeIf { it.isNotBlank() }
        return msg ?: when (code) {
            401, 403 -> "Ошибка доступа к GigaChat ($code). Проверьте ключ в Профиле."
            429 -> "Лимит запросов GigaChat временно исчерпан. Попробуйте позже."
            else -> "Ошибка GigaChat ($code)"
        }
    }

    private fun extractJsonObject(raw: String): JSONObject {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start in 0 until end) {
            return JSONObject(raw.substring(start, end + 1))
        }
        return JSONObject(raw)
    }

    private data class GigaChatToken(
        val accessToken: String,
        val expiresAtMs: Long,
    )

    companion object {
        const val DEFAULT_MODEL = "GigaChat"
        private const val GIGACHAT_OAUTH_URL = "https://ngw.devices.sberbank.ru:9443/api/v2/oauth"
        private const val GIGACHAT_CHAT_URL = "https://api.giga.chat/v1/chat/completions"
        private const val GIGACHAT_SCOPE_PERS = "GIGACHAT_API_PERS"
        private const val TOKEN_REFRESH_MARGIN_MS = 60_000L
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
