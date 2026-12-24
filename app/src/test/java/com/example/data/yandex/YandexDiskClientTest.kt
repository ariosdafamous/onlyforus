package com.example.data.yandex

import com.example.data.SyncApiException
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
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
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
    fun downloadFile_atomicallyReplacesExistingFileAndUsesUniqueTemporaryFiles() = runBlocking {
        val fake = FakeHttpClient(
            response(200, """{"href":"https://download.yandex.net/file"}"""),
            response(200, "first download"),
            response(200, """{"href":"https://download.yandex.net/file"}"""),
            response(200, "replacement"),
        )
        val directory = Files.createTempDirectory("yandex-download-success").toFile()
        val destination = File(directory, "photo.jpg").apply { writeText("old contents") }
        val tempPaths = mutableListOf<String>()
        val client = YandexDiskClient(
            tokenProvider = { "test-token" },
            httpClient = fake.client,
            atomicRename = { source, target ->
                tempPaths += source.absolutePath
                Files.move(
                    source.toPath(),
                    target.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            },
        )

        try {
            assertTrue(client.downloadFile("disk:/photo.jpg", destination))
            assertEquals("first download", destination.readText())
            assertTrue(client.downloadFile("disk:/photo.jpg", destination))
            assertEquals("replacement", destination.readText())
            assertEquals(2, tempPaths.size)
            assertEquals(2, tempPaths.distinct().size)
            assertTrue(tempPaths.all { File(it).parentFile == directory })
            assertEquals(0, temporaryFiles(directory).size)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun downloadFile_httpErrorPreservesExistingFileAndCleansTemporaryFile() = runBlocking {
        val fake = FakeHttpClient(
            response(200, """{"href":"https://download.yandex.net/file"}"""),
            response(503, """{"error":"ServiceUnavailableError","message":"Try later"}"""),
        )
        val directory = Files.createTempDirectory("yandex-download-http-error").toFile()
        val destination = File(directory, "photo.jpg").apply { writeText("old contents") }

        try {
            val error = runCatching {
                client(fake).downloadFile("disk:/photo.jpg", destination)
            }.exceptionOrNull()

            assertTrue(error is SyncApiException)
            assertEquals(503, (error as SyncApiException).httpCode)
            assertEquals("old contents", destination.readText())
            assertEquals(0, temporaryFiles(directory).size)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun downloadFile_renameFailurePreservesExistingFileAndCleansTemporaryFile() = runBlocking {
        val fake = FakeHttpClient(
            response(200, """{"href":"https://download.yandex.net/file"}"""),
            response(200, "new contents"),
        )
        val directory = Files.createTempDirectory("yandex-download-rename-error").toFile()
        val destination = File(directory, "photo.jpg").apply { writeText("old contents") }
        val client = YandexDiskClient(
            tokenProvider = { "test-token" },
            httpClient = fake.client,
            atomicRename = { _, _ -> throw IOException("rename failed") },
        )

        try {
            val error = runCatching {
                client.downloadFile("disk:/photo.jpg", destination)
            }.exceptionOrNull()

            assertTrue(error is IOException)
            assertEquals("old contents", destination.readText())
            assertEquals(0, temporaryFiles(directory).size)
        } finally {
            directory.deleteRecursively()
        }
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
    fun uploadTextImmutable_usesOverwriteFalseAndAcceptsCreatedFile() = runBlocking {
        val fake = FakeHttpClient(
            response(200, """{"href":"https://uploader.yandex.net/upload/event"}"""),
            response(201, ""),
        )

        client(fake).uploadTextImmutable("disk:/shared/changes/event.json", """{"opId":"event-1"}""")

        assertEquals("false", fake.requests[0].url.queryParameter("overwrite"))
        assertEquals("PUT", fake.requests[1].method)
    }

    @Test
    fun uploadTextImmutable_conflictWithIdenticalContentIsSuccessful() = runBlocking {
        val payload = """{"opId":"event-1"}"""
        val fake = FakeHttpClient(
            response(409, """{"error":"ConflictError","message":"Already exists"}"""),
            response(200, """{"href":"https://download.yandex.net/event"}"""),
            response(200, payload),
        )

        client(fake).uploadTextImmutable("disk:/shared/changes/event.json", payload)

        assertEquals(3, fake.requests.size)
        assertEquals("/v1/disk/resources/download", fake.requests[1].url.encodedPath)
    }

    @Test
    fun uploadTextImmutable_conflictWithDifferentContentFailsWithoutOverwrite() = runBlocking {
        val fake = FakeHttpClient(
            response(409, """{"error":"ConflictError","message":"Already exists"}"""),
            response(200, """{"href":"https://download.yandex.net/event"}"""),
            response(200, """{"opId":"different-event"}"""),
        )

        val error = runCatching {
            client(fake).uploadTextImmutable("disk:/shared/changes/event.json", """{"opId":"event-1"}""")
        }.exceptionOrNull()

        assertTrue(error is SyncApiException)
        assertEquals(409, (error as SyncApiException).httpCode)
        assertEquals(3, fake.requests.size)
    }

    @Test
    fun uploadTextImmutable_putConflictWithIdenticalContentIsSuccessful() = runBlocking {
        val payload = """{"opId":"event-1"}"""
        val fake = FakeHttpClient(
            response(200, """{"href":"https://uploader.yandex.net/upload/event"}"""),
            response(409, """{"error":"ConflictError","message":"Already exists"}"""),
            response(200, """{"href":"https://download.yandex.net/event"}"""),
            response(200, payload),
        )

        client(fake).uploadTextImmutable("disk:/shared/changes/event.json", payload)

        assertEquals(4, fake.requests.size)
        assertEquals("PUT", fake.requests[1].method)
        assertEquals("/v1/disk/resources/download", fake.requests[2].url.encodedPath)
    }

    @Test
    fun uploadTextImmutable_conflictWithoutVisibleFileRemainsRetryable() = runBlocking {
        val fake = FakeHttpClient(
            response(409, """{"error":"ConflictError","message":"Already exists"}"""),
            response(404, """{"error":"NotFoundError","message":"Not visible yet"}"""),
        )

        val error = runCatching {
            client(fake).uploadTextImmutable("disk:/shared/changes/event.json", """{"opId":"event-1"}""")
        }.exceptionOrNull()

        assertTrue(error is SyncApiException)
        assertEquals(503, (error as SyncApiException).httpCode)
    }

    @Test
    fun uploadTextImmutable_unexpectedSuccessfulStatusDoesNotAcknowledgeEvent() = runBlocking {
        val fake = FakeHttpClient(
            response(200, """{"href":"https://uploader.yandex.net/upload/event"}"""),
            response(200, ""),
        )

        val error = runCatching {
            client(fake).uploadTextImmutable("disk:/shared/changes/event.json", """{"opId":"event-1"}""")
        }.exceptionOrNull()

        assertTrue(error is SyncApiException)
        assertEquals(502, (error as SyncApiException).httpCode)
    }

    @Test
    fun uploadTextImmutable_acceptedButNotCreatedKeepsOperationPending() = runBlocking {
        val fake = FakeHttpClient(
            response(200, """{"href":"https://uploader.yandex.net/upload/event"}"""),
            response(202, """{"href":"https://cloud-api.yandex.net/v1/disk/operations/operation-id"}"""),
        )

        val error = runCatching {
            client(fake).uploadTextImmutable("disk:/shared/changes/event.json", """{"opId":"event-1"}""")
        }.exceptionOrNull()

        assertTrue(error is SyncApiException)
        assertEquals(503, (error as SyncApiException).httpCode)
        assertEquals(2, fake.requests.size)
    }

    private fun client(fake: FakeHttpClient) =
        YandexDiskClient(tokenProvider = { "test-token" }, httpClient = fake.client)

    private fun response(code: Int, body: String) = FakeResponse(code, body)

    private fun temporaryFiles(directory: File): List<File> =
        directory.listFiles().orEmpty().filter { it.name.startsWith("yandex-download-") }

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
