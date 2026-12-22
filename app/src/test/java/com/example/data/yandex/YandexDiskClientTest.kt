package com.example.data.yandex

import com.example.data.SyncApiException
import android.system.Os
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [ShadowOsRename::class])
class YandexDiskClientTest {

    @Test
    fun folderExists_returnsTrueForSuccessAndFalseForNotFound() = runBlocking {
        val fake = FakeHttpClient(
            response(200, """{"name":"shared","type":"dir"}"""),
            response(404, """{"error":"NotFoundError","message":"Not found"}"""),
        )
        val client = client(fake)

        assertTrue(client.folderExists("disk:/shared"))
        assertFalse(client.folderExists("disk:/missing"))
        assertEquals(2, fake.requests.size)
        assertEquals("GET", fake.requests[0].method)
        assertEquals("disk:/shared", fake.requests[0].url.queryParameter("path"))
    }

    @Test
    fun apiErrors_preserveHttpCodeAndYandexErrorCode() = runBlocking {
        val fake = FakeHttpClient(
            response(401, """{"error":"UnauthorizedError","message":"Token expired"}"""),
            response(500, """{"error":"InternalError","message":"Try later"}"""),
        )
        val client = client(fake)

        val unauthorized = runCatching { client.folderExists("disk:/shared") }.exceptionOrNull()
        assertTrue(unauthorized is SyncApiException)
        assertEquals(401, (unauthorized as SyncApiException).httpCode)
        assertEquals("UnauthorizedError", unauthorized.errorCode)

        val serverError = runCatching { client.folderExists("disk:/shared") }.exceptionOrNull()
        assertTrue(serverError is SyncApiException)
        assertEquals(500, (serverError as SyncApiException).httpCode)
        assertEquals("InternalError", serverError.errorCode)
    }

    @Test
    fun missingToken_failsBeforeMakingHttpRequest() = runBlocking {
        val fake = FakeHttpClient()
        val error = runCatching {
            YandexDiskClient(tokenProvider = { null }, httpClient = fake.client).folderExists("disk:/shared")
        }.exceptionOrNull()

        assertTrue(error is SyncApiException)
        assertEquals(401, (error as SyncApiException).httpCode)
        assertTrue(fake.requests.isEmpty())
    }

    @Test
    fun listFiles_readsAllPagesInOrder() = runBlocking {
        val fake = FakeHttpClient(
            response(
                200,
                """{"_embedded":{"total":3,"items":[{"name":"a.json","path":"disk:/changes/a.json","type":"file","modified":"2026-01-01"}]}}""",
            ),
            response(
                200,
                """{"_embedded":{"total":3,"items":[{"name":"b.json","path":"disk:/changes/b.json","type":"file","modified":"2026-01-02"},{"name":"c.json","path":"disk:/changes/c.json","type":"file","modified":"2026-01-03"}]}}""",
            ),
        )

        val files = client(fake).listFiles("disk:/changes")

        assertEquals(listOf("a.json", "b.json", "c.json"), files.map { it.name })
        assertEquals(listOf("0", "1"), fake.requests.map { it.url.queryParameter("offset") })
        assertTrue(fake.requests.all { it.url.queryParameter("path") == "disk:/changes" })
    }

    @Test
    fun downloadText_returnsNullWhenYandexReportsNotFound() = runBlocking {
        val fake = FakeHttpClient(
            response(404, """{"error":"NotFoundError","message":"Missing"}"""),
        )

        assertEquals(null, client(fake).downloadText("disk:/missing.json"))
        assertEquals("/v1/disk/resources/download", fake.requests.single().url.encodedPath)
    }

    @Test
    fun uploadText_requestsUploadHrefThenPutsExactPayload() = runBlocking {
        val fake = FakeHttpClient(
            response(200, """{"href":"https://uploader.yandex.net/upload/test"}"""),
            response(201, ""),
        )
        val payload = """{"id":"couple-a"}"""

        client(fake).uploadText("disk:/shared/couple.json", payload)

        assertEquals(2, fake.requests.size)
        assertEquals("GET", fake.requests[0].method)
        assertEquals("disk:/shared/couple.json", fake.requests[0].url.queryParameter("path"))
        assertEquals("PUT", fake.requests[1].method)
        assertEquals("uploader.yandex.net", fake.requests[1].url.host)
        val buffer = Buffer()
        fake.requests[1].body!!.writeTo(buffer)
        assertEquals(payload, buffer.readUtf8())
    }


    @Test
    fun downloadFile_atomicallyReplacesExistingFileAfterSuccessfulDownload() = runBlocking {
        val directory = File(
            System.getProperty("java.io.tmpdir"),
            "onlyforus-download-${UUID.randomUUID()}",
        ).apply { mkdirs() }
        try {
            val destination = File(directory, "photo.jpg").apply { writeText("old photo") }
            val fake = FakeHttpClient(
                response(200, """{"href":"https://downloader.yandex.net/download/photo"}"""),
                response(200, "new photo"),
            )

            assertTrue(client(fake).downloadFile("disk:/photo.jpg", destination))
            val actualContent = destination.readText()
            assertEquals("Downloaded bytes must replace the old photo; actual content: <$actualContent>", "new photo", actualContent)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun downloadFile_removesTemporaryFileAfterReplacement() = runBlocking {
        val directory = File(
            System.getProperty("java.io.tmpdir"),
            "onlyforus-download-${UUID.randomUUID()}",
        ).apply { mkdirs() }
        try {
            val destination = File(directory, "photo.jpg").apply { writeText("old photo") }
            val fake = FakeHttpClient(
                response(200, """{"href":"https://downloader.yandex.net/download/photo"}"""),
                response(200, "new photo"),
            )

            assertTrue(client(fake).downloadFile("disk:/photo.jpg", destination))
            assertEquals("Only the destination file should remain", 1, directory.listFiles()?.size)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun downloadFile_httpFailureKeepsExistingFileUntouched() = runBlocking {
        val directory = File(
            System.getProperty("java.io.tmpdir"),
            "onlyforus-download-${UUID.randomUUID()}",
        ).apply { mkdirs() }
        try {
            val destination = File(directory, "photo.jpg").apply { writeText("active photo") }
            val fake = FakeHttpClient(
                response(200, """{"href":"https://downloader.yandex.net/download/photo"}"""),
                response(500, """{"error":"InternalError","message":"Download failed"}"""),
            )

            val result = runCatching {
                client(fake).downloadFile("disk:/photo.jpg", destination)
            }

            assertTrue(result.isFailure)
            assertEquals("active photo", destination.readText())
            assertEquals(1, directory.listFiles()?.size)
        } finally {
            directory.deleteRecursively()
        }
    }

    private fun client(fake: FakeHttpClient) =
        YandexDiskClient(tokenProvider = { "test-token" }, httpClient = fake.client)

    private fun response(code: Int, body: String) = FakeResponse(code, body)

    private data class FakeResponse(val code: Int, val body: String)

    private class FakeHttpClient(vararg responses: FakeResponse) {
        private val queuedResponses = responses.toMutableList()
        val requests = mutableListOf<Request>()

        val client = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val request = chain.request()
                    requests += request
                    val next = queuedResponses.removeAt(0)
                    Response.Builder()
                        .request(request)
                        .protocol(Protocol.HTTP_1_1)
                        .code(next.code)
                        .message("test response")
                        .body(next.body.toResponseBody())
                        .build()
                },
            )
            .build()
    }
}


@Implements(Os::class)
class ShadowOsRename {
    companion object {
        @Implementation
        @JvmStatic
        fun rename(oldPath: String, newPath: String) {
            Files.move(
                File(oldPath).toPath(),
                File(newPath).toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        }
    }
}
