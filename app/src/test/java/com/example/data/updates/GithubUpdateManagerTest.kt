package com.example.data.updates

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Timeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GithubUpdateManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun progressReportsPercentOnlyWhenTotalLengthIsKnown() {
        val known = UpdateDownloadProgress(
            downloadedBytes = 512_000L,
            totalBytes = 1_024_000L,
            speedBytesPerSecond = 0.0,
        )
        assertFalse(known.isIndeterminate)
        assertEquals(50, known.percent)
        assertEquals(0.5f, known.progressFraction ?: 0f, 0.001f)

        val unknown = UpdateDownloadProgress(downloadedBytes = 512_000L, totalBytes = null)
        assertTrue(unknown.isIndeterminate)
        assertNull(unknown.percent)
        assertNull(unknown.progressFraction)

        val zeroLength = UpdateDownloadProgress(downloadedBytes = 512_000L, totalBytes = 0L)
        assertTrue(zeroLength.isIndeterminate)
        assertNull(zeroLength.percent)
        assertNull(zeroLength.progressFraction)
    }

    @Test
    fun speedTrackerUpdatesAboutOncePerSecondAndSmoothsSpikes() {
        val tracker = DownloadSpeedTracker(
            sampleIntervalMs = 1_000L,
            smoothingFactor = 0.5,
        )
        assertEquals(0.0, tracker.update(downloadedBytes = 0L, nowMs = 0L), 0.001)
        assertEquals(0.0, tracker.update(downloadedBytes = 500_000L, nowMs = 400L), 0.001)
        assertEquals(1_000_000.0, tracker.update(downloadedBytes = 1_000_000L, nowMs = 1_000L), 0.01)
        assertEquals(1_000_000.0, tracker.update(downloadedBytes = 1_500_000L, nowMs = 1_500L), 0.01)
        assertEquals(2_000_000.0, tracker.update(downloadedBytes = 4_000_000L, nowMs = 2_000L), 0.01)
        assertEquals(1_000_000.0, tracker.update(downloadedBytes = 4_000_000L, nowMs = 3_000L), 0.01)
    }

    @Test
    fun knownLengthDownloadReportsProgressVerifiesAndPromotesCompleteApk() {
        val directory = tempFolder.newFolder("known-length")
        val bytes = validApkBytes()
        val progressUpdates = mutableListOf<UpdateDownloadProgress>()
        var finalExistsDuringVerification = true
        var partExistsDuringVerification = false

        val result = GithubUpdateManager.downloadAndVerifyApk(
            client = fakeClient(TestResponseBody(bytes, bytes.size.toLong())),
            release = release(),
            directory = directory,
            onProgress = { progressUpdates += it },
            onVerifying = {
                finalExistsDuringVerification = finalApk(directory).exists()
                partExistsDuringVerification = partApk(directory).isFile
            },
        )

        assertFalse("Final APK must not exist before verification completes", finalExistsDuringVerification)
        assertTrue("Part file must exist while verification runs", partExistsDuringVerification)
        assertTrue(result.isFile)
        assertEquals(bytes.size.toLong(), result.length())
        assertFalse(partApk(directory).exists())
        assertTrue(progressUpdates.isNotEmpty())
        assertEquals(bytes.size.toLong(), progressUpdates.last().downloadedBytes)
        assertEquals(bytes.size.toLong(), progressUpdates.last().totalBytes)
        assertEquals(100, progressUpdates.last().percent)
        assertFalse(progressUpdates.last().isIndeterminate)
    }

    @Test
    fun unknownOrZeroContentLengthUsesIndeterminateProgressWithoutInventedPercent() {
        val bytes = validApkBytes()
        for (declaredLength in listOf(-1L, 0L)) {
            val directory = tempFolder.newFolder("unknown-$declaredLength")
            val progressUpdates = mutableListOf<UpdateDownloadProgress>()

            val result = GithubUpdateManager.downloadAndVerifyApk(
                client = fakeClient(TestResponseBody(bytes, declaredLength)),
                release = release(),
                directory = directory,
                onProgress = { progressUpdates += it },
            )

            assertTrue(result.isFile)
            assertEquals(bytes.size.toLong(), result.length())
            assertTrue(progressUpdates.isNotEmpty())
            assertTrue(
                progressUpdates.all {
                    it.totalBytes == null && it.isIndeterminate && it.percent == null
                },
            )
            assertEquals(bytes.size.toLong(), progressUpdates.last().downloadedBytes)
        }
    }

    @Test
    fun cancellationRemovesPartFileAndNeverExposesReadyApk() {
        val directory = tempFolder.newFolder("cancel")
        val bytes = validApkBytes()
        val handle = UpdateDownloadHandle()
        var cancelRequested = false

        assertThrows(UpdateDownloadCancelledException::class.java) {
            GithubUpdateManager.downloadAndVerifyApk(
                client = fakeClient(TestResponseBody(bytes, bytes.size.toLong())),
                release = release(),
                directory = directory,
                handle = handle,
                onProgress = { progress ->
                    if (!cancelRequested && progress.downloadedBytes > 0L) {
                        cancelRequested = true
                        handle.cancel()
                    }
                },
            )
        }

        assertTrue(cancelRequested)
        assertFalse(finalApk(directory).exists())
        assertFalse(partApk(directory).exists())
    }

    @Test
    fun networkFailureCleansPartialFileAndRetrySucceeds() {
        val directory = tempFolder.newFolder("retry")
        val bytes = validApkBytes()

        val networkError = assertThrows(UpdateDownloadException::class.java) {
            GithubUpdateManager.downloadAndVerifyApk(
                client = failingClient(),
                release = release(),
                directory = directory,
            )
        }
        assertTrue(networkError.message.orEmpty(), networkError.message.orEmpty().contains("Ошибка сети"))
        assertFalse(finalApk(directory).exists())
        assertFalse(partApk(directory).exists())

        val retried = GithubUpdateManager.downloadAndVerifyApk(
            client = fakeClient(TestResponseBody(bytes, bytes.size.toLong())),
            release = release(),
            directory = directory,
        )
        assertTrue(retried.isFile)
        assertEquals(bytes.size.toLong(), retried.length())
        assertFalse(partApk(directory).exists())
    }

    @Test
    fun httpFailureIsReportedAsDownloadErrorAndLeavesNoFiles() {
        val directory = tempFolder.newFolder("http-error")
        val bytes = validApkBytes()

        val error = assertThrows(UpdateDownloadException::class.java) {
            GithubUpdateManager.downloadAndVerifyApk(
                client = fakeClient(
                    body = TestResponseBody(bytes, bytes.size.toLong()),
                    statusCode = 503,
                ),
                release = release(),
                directory = directory,
            )
        }

        assertTrue(error.message.orEmpty(), error.message.orEmpty().contains("HTTP 503"))
        assertFalse(finalApk(directory).exists())
        assertFalse(partApk(directory).exists())
    }

    @Test
    fun insufficientSpaceIsRejectedBeforeDownloading() {
        val directory = tempFolder.newFolder("no-space")
        val bytes = validApkBytes()

        val error = assertThrows(UpdateInsufficientSpaceException::class.java) {
            GithubUpdateManager.downloadAndVerifyApk(
                client = fakeClient(TestResponseBody(bytes, bytes.size.toLong())),
                release = release(),
                directory = directory,
                usableSpaceProvider = { 1L },
            )
        }

        assertTrue(error.message.orEmpty(), error.message.orEmpty().contains("Недостаточно места"))
        assertFalse(finalApk(directory).exists())
        assertFalse(partApk(directory).exists())
    }

    @Test
    fun corruptedAndTruncatedApkFilesAreRejectedAndNeverPromoted() {
        val garbageDirectory = tempFolder.newFolder("corrupted")
        val garbage = "this is not an apk archive".toByteArray()
        val corruptedError = assertThrows(UpdateCorruptedException::class.java) {
            GithubUpdateManager.downloadAndVerifyApk(
                client = fakeClient(TestResponseBody(garbage, garbage.size.toLong())),
                release = release(),
                directory = garbageDirectory,
            )
        }
        assertTrue(corruptedError.message.orEmpty(), corruptedError.message.orEmpty().contains("повреждён"))
        assertFalse(finalApk(garbageDirectory).exists())
        assertFalse(partApk(garbageDirectory).exists())

        val truncatedDirectory = tempFolder.newFolder("truncated")
        val validBytes = validApkBytes()
        val truncatedError = assertThrows(UpdateCorruptedException::class.java) {
            GithubUpdateManager.downloadAndVerifyApk(
                client = fakeClient(
                    TestResponseBody(validBytes, validBytes.size.toLong() + 10L),
                ),
                release = release(),
                directory = truncatedDirectory,
            )
        }
        assertTrue(truncatedError.message.orEmpty(), truncatedError.message.orEmpty().contains("не полностью"))
        assertFalse(finalApk(truncatedDirectory).exists())
        assertFalse(partApk(truncatedDirectory).exists())
    }

    private fun release() = GithubRelease(
        versionName = "1.0.13",
        downloadUrl = "https://example.invalid/OnlyForUs-1.0.13.apk",
        releaseUrl = "https://example.invalid/release",
        notes = "Тестовое обновление",
    )

    private fun finalApk(directory: File) = File(directory, "OnlyForUs-1.0.13.apk")

    private fun partApk(directory: File) = File(directory, "OnlyForUs-1.0.13.apk.part")

    private fun validApkBytes(): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry("AndroidManifest.xml"))
            zip.write("manifest".toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("classes.dex"))
            zip.write(ByteArray(32 * 1024) { index -> (index % 251).toByte() })
            zip.closeEntry()
        }
        return output.toByteArray()
    }

    private fun fakeClient(
        body: ResponseBody,
        statusCode: Int = 200,
    ): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(statusCode)
                .message(if (statusCode in 200..299) "OK" else "Error")
                .body(body)
                .build()
        }
        .build()

    private fun failingClient(): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor { throw IOException("connection reset") }
        .build()

    private class TestResponseBody(
        private val bytes: ByteArray,
        private val declaredLength: Long,
    ) : ResponseBody() {
        override fun contentType(): MediaType? =
            "application/vnd.android.package-archive".toMediaTypeOrNull()

        override fun contentLength(): Long = declaredLength

        override fun source(): BufferedSource = Buffer().write(bytes)
    }
}
