package com.example.data.yandex

import android.system.Os
import com.example.data.SyncApiException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.TimeUnit

data class DiskResourceItem(
    val name: String,
    val path: String,
    val type: String,
    val modified: String,
)

class YandexDiskClient(
    private val tokenProvider: suspend () -> String?,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .writeTimeout(35, TimeUnit.SECONDS)
        .build(),
    private val atomicRename: (File, File) -> Unit = { source, destination ->
        Os.rename(source.absolutePath, destination.absolutePath)
    },
) {
    private suspend fun requireToken(): String =
        tokenProvider()?.takeIf { it.isNotBlank() }
            ?: throw SyncApiException(401, "Не выполнен вход через Яндекс ID")

    private fun apiUrl(pathSegment: String, params: Map<String, String> = emptyMap()): HttpUrl {
        val builder = "https://cloud-api.yandex.net/v1/disk/$pathSegment"
            .toHttpUrlOrNull()!!
            .newBuilder()
        params.forEach { (k, v) -> builder.addQueryParameter(k, v) }
        return builder.build()
    }

    private fun validateYandexHref(rawHref: String): HttpUrl {
        val parsed = rawHref.toHttpUrlOrNull()
            ?: throw SyncApiException(502, "Некорректная ссылка загрузки от Яндекс Диска")
        val host = parsed.host.lowercase()
        val allowed = parsed.scheme == "https" && (
            host.endsWith(".yandex.net") ||
                host.endsWith(".yandex.ru") ||
                host.endsWith(".yandex.com")
            )
        if (!allowed) {
            throw SyncApiException(502, "Недоверенный домен ссылки Яндекс Диска")
        }
        return parsed
    }

    private fun parseError(code: Int, rawBody: String): SyncApiException {
        val json = runCatching { JSONObject(rawBody) }.getOrNull()
        val errorCode = json?.optString("error")?.takeIf { it.isNotBlank() }
        val message = json?.optString("message")?.takeIf { it.isNotBlank() }
            ?: "Ошибка Яндекс Диска ($code)"
        return SyncApiException(httpCode = code, message = message, errorCode = errorCode)
    }

    suspend fun folderExists(remotePath: String): Boolean = withContext(Dispatchers.IO) {
        val token = requireToken()
        val request = Request.Builder()
            .url(apiUrl("resources", mapOf("path" to remotePath, "limit" to "0")))
            .header("Authorization", "OAuth $token")
            .header("Accept", "application/json")
            .get()
            .build()
        httpClient.newCall(request).execute().use { response ->
            when {
                response.isSuccessful -> true
                response.code == 404 -> false
                else -> throw parseError(response.code, response.body?.string().orEmpty())
            }
        }
    }

    suspend fun ensureFolder(remotePath: String) = withContext(Dispatchers.IO) {
        if (folderExists(remotePath)) return@withContext
        val token = requireToken()
        val segments = remotePath
            .removePrefix("disk:/")
            .removePrefix("disk:")
            .split('/')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        var current = "disk:"
        for (segment in segments) {
            current = "$current/$segment"
            if (folderExists(current)) continue
            val request = Request.Builder()
                .url(apiUrl("resources", mapOf("path" to current)))
                .header("Authorization", "OAuth $token")
                .header("Accept", "application/json")
                .put("".toRequestBody(null))
                .build()
            httpClient.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful && response.code != 409) {
                    throw parseError(response.code, body)
                }
            }
        }
    }

    suspend fun listFiles(folderPath: String): List<DiskResourceItem> = withContext(Dispatchers.IO) {
        val token = requireToken()
        val result = mutableListOf<DiskResourceItem>()
        var offset = 0
        val pageSize = 200
        while (true) {
            val request = Request.Builder()
                .url(
                    apiUrl(
                        "resources",
                        mapOf(
                            "path" to folderPath,
                            "limit" to pageSize.toString(),
                            "offset" to offset.toString(),
                            "fields" to "_embedded.items.name,_embedded.items.path,_embedded.items.type,_embedded.items.modified,_embedded.total",
                        ),
                    ),
                )
                .header("Authorization", "OAuth $token")
                .header("Accept", "application/json")
                .get()
                .build()

            val (itemsCount, total) = httpClient.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (response.code == 404) return@withContext emptyList()
                if (!response.isSuccessful) throw parseError(response.code, body)
                val embedded = JSONObject(body).optJSONObject("_embedded") ?: return@withContext emptyList()
                val items = embedded.optJSONArray("items") ?: return@withContext emptyList()
                for (i in 0 until items.length()) {
                    val obj = items.getJSONObject(i)
                    result.add(
                        DiskResourceItem(
                            name = obj.optString("name"),
                            path = obj.optString("path"),
                            type = obj.optString("type"),
                            modified = obj.optString("modified"),
                        ),
                    )
                }
                items.length() to embedded.optInt("total", result.size)
            }
            offset += itemsCount
            if (itemsCount == 0 || offset >= total) break
        }
        result
    }

    suspend fun uploadText(remotePath: String, content: String) = withContext(Dispatchers.IO) {
        val href = getUploadHref(remotePath, overwrite = true)
        val body = content.toRequestBody("application/json; charset=utf-8".toMediaType())
        val request = Request.Builder().url(href).put(body).build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw parseError(response.code, response.body?.string().orEmpty())
            }
        }
    }

    /**
     * Publishes an immutable journal event. A retry never overwrites an existing path:
     * an existing file is accepted only when its bytes match the queued payload.
     */
    suspend fun uploadTextImmutable(remotePath: String, content: String) = withContext(Dispatchers.IO) {
        val href = try {
            getUploadHref(remotePath, overwrite = false)
        } catch (error: SyncApiException) {
            if (error.httpCode != 409) throw error
            confirmExistingText(remotePath, content)
            return@withContext
        }

        val body = content.toRequestBody("application/json; charset=utf-8".toMediaType())
        val request = Request.Builder().url(href).put(body).build()
        httpClient.newCall(request).execute().use { response ->
            when (response.code) {
                201 -> Unit
                202 -> throw SyncApiException(
                    503,
                    "Яндекс Диск принял событие, но ещё не подтвердил его сохранение. Операция оставлена в очереди.",
                )
                409 -> confirmExistingText(remotePath, content)
                else -> {
                    if (response.isSuccessful) {
                        throw SyncApiException(
                            502,
                            "Яндекс Диск вернул неожиданный статус загрузки события: ${response.code}",
                        )
                    }
                    throw parseError(response.code, response.body?.string().orEmpty())
                }
            }
        }
    }

    private suspend fun confirmExistingText(remotePath: String, expectedContent: String) {
        val actualContent = downloadText(remotePath)
            ?: throw SyncApiException(
                503,
                "Файл события пока не виден на Яндекс Диске. Операция оставлена в очереди.",
            )
        if (actualContent != expectedContent) {
            throw SyncApiException(
                409,
                "Конфликт неизменяемого события: по этому пути уже находится другое содержимое.",
            )
        }
    }

    suspend fun uploadFile(
        remotePath: String,
        localFile: File,
        mimeType: String = "image/jpeg",
    ) = withContext(Dispatchers.IO) {
        val href = getUploadHref(remotePath, overwrite = true)
        val request = Request.Builder()
            .url(href)
            .put(localFile.asRequestBody(mimeType.toMediaType()))
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw parseError(response.code, response.body?.string().orEmpty())
            }
        }
    }

    suspend fun downloadText(remotePath: String): String? = withContext(Dispatchers.IO) {
        val href = getDownloadHrefOrNull(remotePath) ?: return@withContext null
        val request = Request.Builder().url(href).get().build()
        httpClient.newCall(request).execute().use { response ->
            if (response.code == 404) return@withContext null
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw parseError(response.code, body)
            body
        }
    }

    suspend fun downloadFile(remotePath: String, destFile: File): Boolean = withContext(Dispatchers.IO) {
        val href = getDownloadHrefOrNull(remotePath) ?: return@withContext false
        val parent = destFile.absoluteFile.parentFile
            ?: throw IllegalArgumentException("Для файла загрузки не найдена родительская директория")
        check(parent.isDirectory || parent.mkdirs()) {
            "Не удалось создать директорию загрузки: ${parent.absolutePath}"
        }
        val tempFile = File.createTempFile("yandex-download-${UUID.randomUUID()}-", ".tmp", parent)
        try {
            val request = Request.Builder().url(href).get().build()
            httpClient.newCall(request).execute().use { response ->
                if (response.code == 404) return@withContext false
                if (!response.isSuccessful) {
                    throw parseError(response.code, response.body?.string().orEmpty())
                }
                val body = response.body ?: return@withContext false
                body.byteStream().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        input.copyTo(output)
                        output.fd.sync()
                    }
                }
                atomicRename(tempFile, destFile.absoluteFile)
                true
            }
        } finally {
            if (tempFile.exists()) tempFile.delete()
        }
    }

    private suspend fun getUploadHref(remotePath: String, overwrite: Boolean): HttpUrl {
        val token = requireToken()
        val request = Request.Builder()
            .url(
                apiUrl(
                    "resources/upload",
                    mapOf("path" to remotePath, "overwrite" to overwrite.toString()),
                ),
            )
            .header("Authorization", "OAuth $token")
            .header("Accept", "application/json")
            .get()
            .build()
        return httpClient.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw parseError(response.code, body)
            val href = JSONObject(body).optString("href")
            validateYandexHref(href)
        }
    }

    private suspend fun getDownloadHrefOrNull(remotePath: String): HttpUrl? {
        val token = requireToken()
        val request = Request.Builder()
            .url(apiUrl("resources/download", mapOf("path" to remotePath)))
            .header("Authorization", "OAuth $token")
            .header("Accept", "application/json")
            .get()
            .build()
        return httpClient.newCall(request).execute().use { response ->
            if (response.code == 404) return null
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw parseError(response.code, body)
            val href = JSONObject(body).optString("href")
            validateYandexHref(href)
        }
    }
}
