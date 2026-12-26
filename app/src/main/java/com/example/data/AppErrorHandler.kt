package com.example.data

import android.util.Log
import kotlinx.coroutines.CancellationException
import java.io.IOException

enum class OperationType(val value: String) {
    CREATE("create"),
    UPDATE("update"),
    DELETE("delete"),
    LIST("list"),
    GET("get"),
    SYNC("sync"),
    AUTH("auth"),
    AI("ai"),
}

class SyncApiException(
    val httpCode: Int,
    override val message: String,
    val errorCode: String? = null,
) : IOException(message)

class CoupleDiscoveryException(
    val httpCode: Int?,
    val errorCode: String?,
    val diagnostic: String,
    override val message: String,
    val issues: List<DiscoveryIssue> = emptyList(),
) : IOException(message)

fun primaryDiscoveryIssue(issues: List<DiscoveryIssue>): DiscoveryIssue? =
    issues.firstOrNull { it.httpCode != null } ?: issues.firstOrNull()

fun friendlyDiscoveryError(httpCode: Int?): String {
    if (httpCode == null) {
        return "Не удалось проверить доступные пары. Проверьте подключение и повторите поиск."
    }
    return when (httpCode) {
        401 -> "Сессия Яндекса истекла. Войдите заново и повторите поиск."
        403 -> "Нет доступа к общим папкам Яндекс Диска. Проверьте разрешения и повторите поиск."
        429 -> "Яндекс временно ограничил количество запросов. Повторите поиск через несколько секунд."
        in 500..599 -> "Сервер Яндекс Диска временно недоступен. Повторите поиск позже."
        else -> "Не удалось проверить доступные пары. Проверьте подключение и повторите поиск."
    }
}

fun logAppError(
    tag: String,
    operation: OperationType,
    target: String?,
    error: Throwable,
) {
    if (error is CancellationException) return
    val detail = if (error is SyncApiException) {
        "HTTP ${error.httpCode} (${error.errorCode ?: "unknown"}): ${error.message}"
    } else {
        error.message ?: error.javaClass.simpleName
    }
    Log.e(tag, "op=${operation.value} target=${target.orEmpty()} err=$detail")
}

fun friendlyPairConnectionError(httpCode: Int?, networkFailure: Boolean = false): String {
    if (networkFailure) {
        return "Не удалось проверить подключение: нет соединения с сетью. Проверьте интернет и повторите попытку."
    }
    return when (httpCode) {
        null -> "Не удалось проверить подключение. Повторите попытку."
        401 -> "Сессия Яндекса истекла. Войдите заново и повторите проверку."
        403 -> "Нет доступа к общей папке Яндекс Диска. Проверьте разрешения и повторите проверку."
        404 -> "Общая папка не найдена на Яндекс Диске. Проверьте путь к папке."
        429 -> "Яндекс временно ограничил количество запросов. Повторите проверку через несколько секунд."
        in 500..599 -> "Сервер Яндекс Диска временно недоступен. Повторите проверку позже."
        else -> "Не удалось проверить подключение (HTTP $httpCode). Повторите попытку."
    }
}

fun friendlyNetworkError(error: Throwable): String = when (error) {
    is SyncApiException -> when (error.httpCode) {
        401 -> "Сессия Яндекса истекла. Войдите заново."
        403 -> "Нет доступа к Яндекс Диску (403). В oauth.yandex.ru проверьте права cloud_api:disk.read, disk.write и disk.info, затем выйдите и войдите в Яндекс ID заново."
        404 -> "Папка или файл не найдены на Яндекс Диске."
        409 -> "Конфликт изменений на Диске — повторите синхронизацию."
        429 -> "Слишком много запросов к Яндексу. Попробуйте через пару секунд."
        507 -> "Недостаточно места на Яндекс Диске."
        in 500..599 -> "Сервер Яндекса временно недоступен."
        else -> error.message.ifBlank { "Ошибка сети (${error.httpCode})" }
    }
    is IOException -> "Нет соединения с сетью. Изменения сохранены локально и отправятся позже."
    else -> error.localizedMessage ?: "Не удалось выполнить операцию."
}
