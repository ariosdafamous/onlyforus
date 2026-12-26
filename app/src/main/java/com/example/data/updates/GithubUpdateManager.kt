package com.example.data.updates

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import com.example.BuildConfig
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.CRC32
import java.util.zip.ZipFile
import org.json.JSONObject

data class GithubRelease(
    val versionName: String,
    val downloadUrl: String,
    val releaseUrl: String,
    val notes: String,
)

data class UpdateDownloadProgress(
    val downloadedBytes: Long,
    val totalBytes: Long? = null,
    val speedBytesPerSecond: Double = 0.0,
) {
    val isIndeterminate: Boolean
        get() = totalBytes == null || totalBytes <= 0L

    val percent: Int?
        get() {
            val total = totalBytes?.takeIf { it > 0L } ?: return null
            if (downloadedBytes <= 0L) return 0
            return ((downloadedBytes.coerceAtMost(total).toDouble() * 100.0) / total.toDouble())
                .toInt()
                .coerceIn(0, 100)
        }

    val progressFraction: Float?
        get() {
            val total = totalBytes?.takeIf { it > 0L } ?: return null
            return (downloadedBytes.coerceAtLeast(0L).toDouble() / total.toDouble())
                .coerceIn(0.0, 1.0)
                .toFloat()
        }
}

sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data object Checking : UpdateUiState
    data class UpdateAvailable(val release: GithubRelease) : UpdateUiState
    data class Downloading(
        val release: GithubRelease,
        val progress: UpdateDownloadProgress,
    ) : UpdateUiState
    data class Verifying(val release: GithubRelease) : UpdateUiState
    data class ReadyToInstall(
        val release: GithubRelease,
        val apkFile: File,
    ) : UpdateUiState
    data class DownloadError(
        val release: GithubRelease,
        val message: String,
    ) : UpdateUiState
}

sealed interface UpdateInstallLaunchResult {
    data object Started : UpdateInstallLaunchResult
    data object PermissionRequired : UpdateInstallLaunchResult
    data class Failed(val message: String) : UpdateInstallLaunchResult
}

open class UpdateDownloadException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

class UpdateDownloadCancelledException(
    message: String = "Загрузка обновления отменена.",
) : Exception(message)

class UpdateInsufficientSpaceException(
    message: String,
    cause: Throwable? = null,
) : UpdateDownloadException(message, cause)

class UpdateCorruptedException(
    message: String,
    cause: Throwable? = null,
) : UpdateDownloadException(message, cause)

class UpdateDownloadHandle {
    @Volatile
    private var activeCall: Call? = null

    @Volatile
    var isCancelled: Boolean = false
        private set

    fun attach(call: Call) {
        activeCall = call
        if (isCancelled) call.cancel()
    }

    fun cancel() {
        isCancelled = true
        activeCall?.cancel()
    }

    fun throwIfCancelled() {
        if (isCancelled) throw UpdateDownloadCancelledException()
    }

    internal fun clear(call: Call) {
        if (activeCall === call) activeCall = null
    }
}

/**
 * Converts per-chunk byte counts into a smoothed transfer speed. The displayed
 * value is recalculated at most once per [sampleIntervalMs] and uses an
 * exponential moving average to avoid visual jumps between chunks.
 */
internal class DownloadSpeedTracker(
    private val sampleIntervalMs: Long = 1_000L,
    private val smoothingFactor: Double = 0.35,
) {
    private var sampleStartTimeMs: Long? = null
    private var sampleStartBytes: Long = 0L
    private var smoothedBytesPerSecond: Double = 0.0
    private var hasSample: Boolean = false

    fun update(downloadedBytes: Long, nowMs: Long): Double {
        val startTime = sampleStartTimeMs
        if (startTime == null) {
            sampleStartTimeMs = nowMs
            sampleStartBytes = downloadedBytes
            return smoothedBytesPerSecond
        }
        val elapsed = nowMs - startTime
        if (elapsed < sampleIntervalMs || elapsed <= 0L) return smoothedBytesPerSecond

        val deltaBytes = (downloadedBytes - sampleStartBytes).coerceAtLeast(0L)
        val instantBytesPerSecond = deltaBytes * 1_000.0 / elapsed.toDouble()
        smoothedBytesPerSecond = if (!hasSample) {
            instantBytesPerSecond
        } else {
            smoothingFactor * instantBytesPerSecond +
                (1.0 - smoothingFactor) * smoothedBytesPerSecond
        }
        hasSample = true
        sampleStartTimeMs = nowMs
        sampleStartBytes = downloadedBytes
        return smoothedBytesPerSecond
    }
}

object GithubUpdateManager {
    private const val RELEASE_API = "https://api.github.com/repos/ariosdafamous/onlyforus/releases/latest"
    private const val FALLBACK_NOTES =
        "В этой версии подготовлены исправления и улучшения. Подробности доступны на странице релиза."
    private const val MAX_APK_BYTES = 100L * 1024L * 1024L
    private const val BUFFER_SIZE = 64 * 1024

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .build()
    private val downloadClient: OkHttpClient by lazy {
        client.newBuilder()
            .callTimeout(0, TimeUnit.SECONDS)
            .build()
    }

    fun checkForUpdate(): GithubRelease? {
        val request = Request.Builder()
            .url(RELEASE_API)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "OnlyForUs-Android")
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("GitHub вернул HTTP ${response.code}")
            val json = JSONObject(response.body?.string() ?: error("Пустой ответ GitHub"))
            val tag = json.optString("tag_name").removePrefix("v")
            if (tag.isBlank() || compareVersions(tag, BuildConfig.VERSION_NAME) <= 0) return null

            val assets = json.optJSONArray("assets") ?: error("В релизе нет APK")
            var downloadUrl: String? = null
            for (index in 0 until assets.length()) {
                val asset = assets.getJSONObject(index)
                if (asset.optString("name") == "OnlyForUs-$tag.apk") {
                    downloadUrl = asset.optString("browser_download_url")
                    break
                }
            }

            val releaseUrl = json.optString("html_url")
            val releaseBody = json.optString("body").trim().take(1200)
            val notes = releaseBody.takeIf { body ->
                body.isNotBlank() && body.any { it in '\u0400'..'\u04FF' }
            } ?: FALLBACK_NOTES

            return GithubRelease(
                versionName = tag,
                downloadUrl = downloadUrl ?: error("В релизе нет файла OnlyForUs-$tag.apk"),
                releaseUrl = releaseUrl,
                notes = notes,
            )
        }
    }

    /**
     * Downloads to a temporary `.part` file, validates the complete APK archive,
     * and only then atomically promotes it to the final `.apk` path. The final
     * path is never exposed while a transfer or verification is in progress.
     */
    fun downloadUpdateApk(
        context: Context,
        release: GithubRelease,
        handle: UpdateDownloadHandle,
        onProgress: (UpdateDownloadProgress) -> Unit,
        onVerifying: () -> Unit,
    ): File {
        val directory = File(context.applicationContext.cacheDir, "updates").apply { mkdirs() }
        return downloadAndVerifyApk(
            client = downloadClient,
            release = release,
            directory = directory,
            handle = handle,
            onProgress = onProgress,
            onVerifying = onVerifying,
        )
    }

    internal fun downloadAndVerifyApk(
        client: OkHttpClient,
        release: GithubRelease,
        directory: File,
        handle: UpdateDownloadHandle = UpdateDownloadHandle(),
        usableSpaceProvider: (File) -> Long = { defaultUsableSpace(it) },
        clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
        maxApkBytes: Long = MAX_APK_BYTES,
        onProgress: (UpdateDownloadProgress) -> Unit = {},
        onVerifying: () -> Unit = {},
    ): File {
        if (!directory.exists() && !directory.mkdirs()) {
            throw UpdateDownloadException("Не удалось подготовить папку для загрузки обновления.")
        }
        if (!directory.isDirectory) {
            throw UpdateDownloadException("Не удалось подготовить папку для загрузки обновления.")
        }

        val safeVersion = release.versionName
            .trim()
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .ifBlank { "latest" }
        val finalFile = File(directory, "OnlyForUs-$safeVersion.apk")
        val partFile = File(directory, "OnlyForUs-$safeVersion.apk.part")
        partFile.delete()

        var downloadedBytes = 0L
        var promoted = false
        var activeCall: Call? = null
        try {
            handle.throwIfCancelled()
            val request = Request.Builder()
                .url(release.downloadUrl)
                .header("User-Agent", "OnlyForUs-Android")
                .build()
            val call = client.newCall(request)
            activeCall = call
            handle.attach(call)

            call.execute().use { response ->
                if (!response.isSuccessful) {
                    throw UpdateDownloadException("Не удалось скачать APK: HTTP ${response.code}")
                }
                val body = response.body ?: throw UpdateDownloadException("GitHub вернул пустой APK")
                val contentLength = body.contentLength()
                val totalBytes = contentLength.takeIf { it > 0L }
                if (totalBytes != null && totalBytes > maxApkBytes) {
                    throw UpdateDownloadException("Размер APK превышает 100 МБ")
                }

                val usableBytes = usableSpaceProvider(directory)
                if (usableBytes <= 0L) {
                    throw UpdateInsufficientSpaceException("Недостаточно места для загрузки обновления.")
                }
                if (totalBytes != null && usableBytes < totalBytes) {
                    throw UpdateInsufficientSpaceException(
                        "Недостаточно места для загрузки обновления: требуется ${formatMegabytes(totalBytes)}.",
                    )
                }

                val speedTracker = DownloadSpeedTracker()
                val startedAt = clockMs()
                speedTracker.update(0L, startedAt)
                onProgress(
                    UpdateDownloadProgress(
                        downloadedBytes = 0L,
                        totalBytes = totalBytes,
                        speedBytesPerSecond = 0.0,
                    ),
                )

                body.byteStream().use { input ->
                    partFile.outputStream().use { output ->
                        val buffer = ByteArray(BUFFER_SIZE)
                        while (true) {
                            handle.throwIfCancelled()
                            val read = input.read(buffer)
                            if (read < 0) break
                            if (read == 0) continue

                            downloadedBytes += read.toLong()
                            if (downloadedBytes > maxApkBytes) {
                                throw UpdateDownloadException("Размер APK превышает 100 МБ")
                            }
                            if (totalBytes != null && downloadedBytes > totalBytes) {
                                throw UpdateCorruptedException("Размер загруженного APK превышает ожидаемый.")
                            }
                            try {
                                output.write(buffer, 0, read)
                            } catch (error: IOException) {
                                if (isNoSpaceError(error) || usableSpaceProvider(directory) <= 0L) {
                                    throw UpdateInsufficientSpaceException(
                                        "Недостаточно места для загрузки обновления.",
                                        error,
                                    )
                                }
                                throw error
                            }

                            val speed = speedTracker.update(downloadedBytes, clockMs())
                            onProgress(
                                UpdateDownloadProgress(
                                    downloadedBytes = downloadedBytes,
                                    totalBytes = totalBytes,
                                    speedBytesPerSecond = speed,
                                ),
                            )
                        }
                        output.flush()
                    }
                }
                handle.throwIfCancelled()
                if (downloadedBytes <= 0L) {
                    throw UpdateCorruptedException("Загруженный APK пуст.")
                }
                if (totalBytes != null && downloadedBytes != totalBytes) {
                    throw UpdateCorruptedException("Загрузка APK завершилась не полностью.")
                }
            }

            handle.throwIfCancelled()
            onVerifying()
            verifyDownloadedApk(partFile, expectedBytes = downloadedBytes)
            handle.throwIfCancelled()

            if (finalFile.exists() && !finalFile.delete()) {
                throw UpdateDownloadException("Не удалось заменить предыдущий файл обновления.")
            }
            if (!partFile.renameTo(finalFile)) {
                throw UpdateDownloadException("Не удалось завершить подготовку APK к установке.")
            }
            promoted = true
            return finalFile
        } catch (error: UpdateDownloadCancelledException) {
            throw error
        } catch (error: UpdateDownloadException) {
            throw error
        } catch (error: IOException) {
            if (handle.isCancelled) throw UpdateDownloadCancelledException()
            val usableBytes = runCatching { usableSpaceProvider(directory) }.getOrDefault(0L)
            val message = if (isNoSpaceError(error) || usableBytes <= 0L) {
                "Недостаточно места для загрузки обновления."
            } else {
                "Ошибка сети при загрузке обновления: ${error.message ?: "нет соединения"}"
            }
            throw UpdateDownloadException(message, error)
        } finally {
            activeCall?.let(handle::clear)
            if (!promoted) partFile.delete()
        }
    }

    internal fun verifyDownloadedApk(apkFile: File, expectedBytes: Long? = null) {
        if (!apkFile.isFile) {
            throw UpdateCorruptedException("Загруженный APK не найден.")
        }
        val length = apkFile.length()
        if (length <= 0L) {
            throw UpdateCorruptedException("Загруженный APK пуст.")
        }
        if (length > MAX_APK_BYTES) {
            throw UpdateCorruptedException("Размер APK превышает 100 МБ.")
        }
        if (expectedBytes != null && length != expectedBytes) {
            throw UpdateCorruptedException("Загруженный APK повреждён: размер не совпадает.")
        }

        try {
            ZipFile(apkFile).use { zip ->
                val entries = zip.entries()
                var hasManifest = false
                var hasDex = false
                val buffer = ByteArray(BUFFER_SIZE)
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (entry.isDirectory) continue
                    if (entry.name == "AndroidManifest.xml") hasManifest = true
                    if (entry.name == "classes.dex" ||
                        (entry.name.startsWith("classes") && entry.name.endsWith(".dex"))
                    ) {
                        hasDex = true
                    }
                    val crc = CRC32()
                    var entryBytes = 0L
                    zip.getInputStream(entry).use { input ->
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            if (read == 0) continue
                            crc.update(buffer, 0, read)
                            entryBytes += read.toLong()
                        }
                    }
                    if (entry.size >= 0L && entryBytes != entry.size) {
                        throw UpdateCorruptedException("Загруженный APK повреждён.")
                    }
                    if (entry.crc >= 0L && crc.value != entry.crc) {
                        throw UpdateCorruptedException("Загруженный APK повреждён.")
                    }
                }
                if (!hasManifest || !hasDex) {
                    throw UpdateCorruptedException("Загруженный APK повреждён.")
                }
            }
        } catch (error: UpdateCorruptedException) {
            throw error
        } catch (error: Exception) {
            throw UpdateCorruptedException("Загруженный APK повреждён.", error)
        }
    }

    fun installDownloadedApk(
        context: Context,
        release: GithubRelease,
        apkFile: File,
    ): UpdateInstallLaunchResult {
        if (!apkFile.isFile || apkFile.length() <= 0L) {
            return UpdateInstallLaunchResult.Failed(
                "Файл обновления не найден. Скачайте обновление ещё раз.",
            )
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                "package:${context.packageName}".toUri(),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return try {
                context.startActivity(settingsIntent)
                UpdateInstallLaunchResult.PermissionRequired
            } catch (error: Exception) {
                UpdateInstallLaunchResult.Failed(
                    "Не удалось открыть настройки установки: ${error.message ?: "ошибка"}",
                )
            }
        }

        return try {
            val apkUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile,
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(installIntent)
            UpdateInstallLaunchResult.Started
        } catch (error: Exception) {
            UpdateInstallLaunchResult.Failed(
                "Не удалось запустить установку обновления: ${error.message ?: "ошибка"}",
            )
        }
    }

    private fun compareVersions(first: String, second: String): Int {
        val left = first.split('.').map { it.toIntOrNull() ?: 0 }
        val right = second.split('.').map { it.toIntOrNull() ?: 0 }
        for (index in 0 until maxOf(left.size, right.size)) {
            val a = left.getOrElse(index) { 0 }
            val b = right.getOrElse(index) { 0 }
            if (a != b) return a.compareTo(b)
        }
        return 0
    }

    @SuppressLint("UsableSpace")
    private fun defaultUsableSpace(directory: File): Long = directory.usableSpace

    private fun isNoSpaceError(error: Throwable): Boolean {
        val message = error.message?.lowercase(Locale.US).orEmpty()
        return "enospc" in message ||
            "no space left" in message ||
            "disk full" in message ||
            "insufficient storage" in message
    }

    private fun formatMegabytes(bytes: Long): String =
        String.format(Locale.US, "%.1f МБ", bytes.toDouble() / (1024.0 * 1024.0))
}
