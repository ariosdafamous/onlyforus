package com.example.data

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

data class GeneratedDateIdea(
    val title: String,
    val details: String,
    val category: IdeaCategory,
)

private const val TAG = "CoupleAiRepository"
private const val PRIMARY_MODEL = "gemini-4-hydrogen"
private const val FALLBACK_MODEL = "gemini-3.5-flash-lite"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

class CoupleAiRepository {

    private val sharedSystemInstruction = content {
        text(
            "Ты — бережный и тактичный помощник для пары: Лёвы (он) и Ульяши (она). " +
                "Всегда пиши по-русски, тепло, живо и естественно, без пафоса, штампов, " +
                "лишних кавычек и markdown-разметки. Соблюдай род: Лёва — мужской, Ульяша — женский.",
        )
    }

    private fun createTextModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            systemInstruction = sharedSystemInstruction,
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
        )

    private val ideasSchema = Schema.obj(
        properties = mapOf(
            "ideas" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "title" to Schema.string(description = "Короткое название идеи на русском, до 6 слов"),
                        "details" to Schema.string(description = "Тёплое конкретное описание в 1–2 предложения"),
                        "category" to Schema.enumeration(
                            values = IdeaCategory.entries.map { it.name },
                            description = "Категория идеи",
                        ),
                    ),
                ),
                description = "Список из 3 разнообразных идей для пары",
            ),
        ),
    )

    private fun createIdeasModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            systemInstruction = sharedSystemInstruction,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = ideasSchema
                maxOutputTokens = 4096
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
        )

    private val primaryTextModel by lazy {
        createTextModel(PRIMARY_MODEL, ThinkingLevel.LOW)
    }

    private val fallbackTextModel by lazy {
        createTextModel(FALLBACK_MODEL, ThinkingLevel.MINIMAL)
    }

    private val primaryIdeasModel by lazy {
        createIdeasModel(PRIMARY_MODEL, ThinkingLevel.LOW)
    }

    private val fallbackIdeasModel by lazy {
        createIdeasModel(FALLBACK_MODEL, ThinkingLevel.MINIMAL)
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T,
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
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

        return runWithFallback(primaryTextModel, fallbackTextModel) { model ->
            val accumulated = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    onChunk(accumulated.toString())
                }
            }
            accumulated.toString().trim()
        }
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

        return runWithFallback(primaryTextModel, fallbackTextModel) { model ->
            val accumulated = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    onChunk(accumulated.toString())
                }
            }
            accumulated.toString().trim()
        }
    }

    suspend fun generateDateIdeas(
        wishHint: String,
        preferredCategory: IdeaCategory?,
        existingTitles: List<String>,
    ): List<GeneratedDateIdea> {
        val prompt = buildString {
            append("Предложи ровно 3 свежие, реалистичные идеи для Лёвы и Ульяши.")
            if (preferredCategory != null) {
                append(" Предпочтительная категория: ${preferredCategory.label} (${preferredCategory.name}).")
            }
            if (wishHint.isNotBlank()) {
                append(" Пожелание пары: «${wishHint.trim()}».")
            }
            if (existingTitles.isNotEmpty()) {
                val sample = existingTitles.take(15).joinToString("; ")
                append(" Не повторяй уже сохранённые идеи: $sample.")
            }
        }

        val rawJson = runWithFallback(primaryIdeasModel, fallbackIdeasModel) { model ->
            val accumulated = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                }
            }
            accumulated.toString()
        }

        val root = JSONObject(rawJson)
        val array = root.getJSONArray("ideas")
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
        return results
    }
}
