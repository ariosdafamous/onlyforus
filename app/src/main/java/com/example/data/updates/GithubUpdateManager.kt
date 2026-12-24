package com.example.data.updates

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.example.BuildConfig
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit
import org.json.JSONObject

data class GithubRelease(
    val versionName: String,
    val downloadUrl: String,
    val releaseUrl: String,
    val notes: String,
)

object GithubUpdateManager {
    private const val RELEASE_API = "https://api.github.com/repos/ariosdafamous/onlyforus/releases/latest"
    private const val FALLBACK_NOTES =
        "В этой версии подготовлены исправления и улучшения. Подробности доступны на странице релиза."

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .build()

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

    fun downloadAndInstall(
        context: Context,
        release: GithubRelease,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): Boolean {
        val request = Request.Builder()
            .url(release.downloadUrl)
            .header("User-Agent", "OnlyForUs-Android")
            .build()
        val directory = File(context.cacheDir, "updates").apply { mkdirs() }
        val apk = File(directory, "OnlyForUs-${release.versionName}.apk")
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("Не удалось скачать APK: HTTP ${response.code}")
            val body = response.body ?: error("GitHub вернул пустой APK")
            val totalBytes = body.contentLength()
            if (totalBytes > 100L * 1024L * 1024L) {
                error("Размер APK превышает 100 МБ")
            }

            var downloadedBytes = 0L
            var lastReportedBytes = 0L
            onProgress(0L, totalBytes)
            body.byteStream().use { input ->
                apk.outputStream().buffered().use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        downloadedBytes += count
                        if (downloadedBytes - lastReportedBytes >= 256L * 1024L) {
                            onProgress(downloadedBytes, totalBytes)
                            lastReportedBytes = downloadedBytes
                        }
                    }
                }
            }
            onProgress(downloadedBytes, totalBytes)
            if (downloadedBytes == 0L) error("GitHub вернул пустой APK")
            if (totalBytes > 0L && downloadedBytes != totalBytes) {
                apk.delete()
                error("APK скачан не полностью. Попробуй ещё раз.")
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(settingsIntent)
            return false
        }

        val apkUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apk,
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(installIntent)
        return true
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
}
