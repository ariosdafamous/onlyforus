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
import org.json.JSONArray
import org.json.JSONObject

data class GithubPreRelease(
    val versionName: String,
    val downloadUrl: String,
    val preReleaseUrl: String,
    val notes: String,
)

object GithubUpdateManager {
    private const val PRE_RELEASES_API = "https://api.github.com/repos/ariosdafamous/onlyforus/releases?per_page=100"
    private const val FALLBACK_NOTES =
        "В этой версии подготовлены исправления и улучшения. Подробности доступны на странице предварительной версии."

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .build()

    fun checkForUpdate(): GithubPreRelease? {
        val request = Request.Builder()
            .url(PRE_RELEASES_API)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "OnlyForUs-Android")
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("GitHub вернул HTTP ${response.code}")
            val releases = JSONArray(response.body?.string() ?: error("Пустой ответ GitHub"))
            var selectedPreRelease: JSONObject? = null
            var selectedTag: String? = null
            for (index in 0 until releases.length()) {
                val candidate = releases.getJSONObject(index)
                if (!candidate.optBoolean("prerelease", false)) continue
                val candidateTag = candidate.optString("tag_name").removePrefix("v")
                if (candidateTag.isBlank()) continue
                if (selectedTag == null || compareVersions(candidateTag, selectedTag) > 0) {
                    selectedPreRelease = candidate
                    selectedTag = candidateTag
                }
            }

            val json = selectedPreRelease ?: return null
            val tag = selectedTag ?: return null
            if (compareVersions(tag, BuildConfig.VERSION_NAME) <= 0) return null

            val assets = json.optJSONArray("assets") ?: error("В предварительной версии нет APK")
            var downloadUrl: String? = null
            for (index in 0 until assets.length()) {
                val asset = assets.getJSONObject(index)
                if (asset.optString("name") == "OnlyForUs-$tag.apk") {
                    downloadUrl = asset.optString("browser_download_url")
                    break
                }
            }

            val preReleaseUrl = json.optString("html_url")
            val preReleaseBody = json.optString("body").trim().take(1200)
            val notes = preReleaseBody.takeIf { body ->
                body.isNotBlank() && body.any { it in '\u0400'..'\u04FF' }
            } ?: FALLBACK_NOTES

            return GithubPreRelease(
                versionName = tag,
                downloadUrl = downloadUrl ?: error("В предварительной версии нет файла OnlyForUs-$tag.apk"),
                preReleaseUrl = preReleaseUrl,
                notes = notes,
            )
        }
    }

    fun downloadAndInstall(context: Context, preRelease: GithubPreRelease): Boolean {
        val request = Request.Builder()
            .url(preRelease.downloadUrl)
            .header("User-Agent", "OnlyForUs-Android")
            .build()
        val directory = File(context.cacheDir, "updates").apply { mkdirs() }
        val apk = File(directory, "OnlyForUs-${preRelease.versionName}.apk")
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("Не удалось скачать APK: HTTP ${response.code}")
            val body = response.body ?: error("GitHub вернул пустой APK")
            if (body.contentLength() > 0L && body.contentLength() > 100L * 1024L * 1024L) {
                error("Размер APK превышает 100 МБ")
            }
            body.byteStream().use { input ->
                apk.outputStream().use { output -> input.copyTo(output) }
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
