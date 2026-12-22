package com.example.data.yandex

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.CoupleSpaceEntity
import com.example.data.local.OnlyForUsDao
import com.example.data.local.OnlyForUsDatabase
import com.example.data.local.PendingSyncOpEntity
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class YandexDiskSyncEngineTest {

    @Test
    fun findSharedFolderPath_discoversRootFolderUsingCoupleId() = runBlocking {
        withFixture { context, dao, sessionStore ->
            sessionStore.setSharedFolderPath("disk:/missing")
            val engine = engine(context, dao, sessionStore, FakeDiskApi(snapshotId = COUPLE_ID))

            assertEquals("disk:/OnlyForUs", engine.findSharedFolderPath(COUPLE_ID))
        }
    }

    @Test
    fun findSharedFolderPath_rejectsFolderWithDifferentCoupleId() = runBlocking {
        withFixture { context, dao, sessionStore ->
            sessionStore.setSharedFolderPath("disk:/missing")
            val engine = engine(context, dao, sessionStore, FakeDiskApi(snapshotId = "another-pair"))

            assertNull(engine.findSharedFolderPath(COUPLE_ID))
        }
    }

    @Test
    fun syncWithUnknownEventType_doesNotMarkEventProcessed() = runBlocking {
        withFixture { context, dao, sessionStore ->
            dao.upsertCoupleSpace(couple())
            val futureEvent = """{"opId":"future-event-1","entityType":"FUTURE_ENTITY","data":{}}"""
            val api = FakeDiskApi(
                snapshotId = COUPLE_ID,
                remoteChangeEvent = futureEvent,
            )
            val engine = engine(context, dao, sessionStore, api)

            val result = engine.syncCoupleSpace(COUPLE_ID)

            assertTrue(result.isSuccess)
            assertFalse(dao.isEventProcessed("future-event-1"))
            assertFalse(dao.isEventProcessed("100_future-event-1"))
        }
    }

    @Test
    fun syncFailureDuringPhotoUpload_keepsFileAndQueuedOperationForRetry() = runBlocking {
        withFixture { context, dao, sessionStore ->
            dao.upsertCoupleSpace(couple())
            val photo = File(context.cacheDir, "memory-photo.jpg").apply {
                writeBytes(byteArrayOf(1, 2, 3, 4))
            }
            val operation = PendingSyncOpEntity(
                opId = "memory-event-1",
                coupleId = COUPLE_ID,
                entityType = "MEMORY",
                entityId = "memory-1",
                opType = "CREATE",
                payloadJson = """{"opId":"memory-event-1","entityType":"MEMORY"}""",
                photoLocalPath = photo.absolutePath,
                photoRemoteName = "memory-photo.jpg",
                createdAt = 100L,
            )
            dao.enqueueOp(operation)
            val engine = engine(context, dao, sessionStore, FakeDiskApi(snapshotId = COUPLE_ID, failUpload = true))

            val result = engine.syncCoupleSpace(COUPLE_ID)

            assertTrue(result.isFailure)
            val pending = dao.getPendingOps(COUPLE_ID).single()
            assertEquals(operation.opId, pending.opId)
            assertEquals(operation.payloadJson, pending.payloadJson)
            assertEquals(1, pending.retryCount)
            assertTrue(photo.isFile)
            assertEquals(4L, photo.length())
            assertFalse(dao.isEventProcessed(operation.opId))
        }
    }

    private fun engine(
        context: Context,
        dao: OnlyForUsDao,
        sessionStore: YandexSessionStore,
        api: FakeDiskApi,
    ) = YandexDiskSyncEngine(
        appContext = context,
        dao = dao,
        diskClient = YandexDiskClient(tokenProvider = { "test-token" }, httpClient = api.client),
        sessionStore = sessionStore,
    )

    private suspend fun withFixture(
        block: suspend (Context, OnlyForUsDao, YandexSessionStore) -> Unit,
    ) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = Room.inMemoryDatabaseBuilder(
            context,
            OnlyForUsDatabase::class.java,
        ).allowMainThreadQueries().build()
        try {
            block(context, database.dao(), YandexSessionStore(context))
        } finally {
            database.close()
        }
    }

    private fun couple() = CoupleSpaceEntity(
        id = COUPLE_ID,
        ownerUid = "owner",
        memberUidsCsv = "owner,partner",
        startDateEpochDay = null,
        startDateUpdatedAt = 0L,
        lyovaMood = null,
        lyovaStatus = "",
        lyovaMoodUpdatedAt = 0L,
        ulyashaMood = null,
        ulyashaStatus = "",
        ulyashaMoodUpdatedAt = 0L,
        hugCount = 0L,
        lastHugBy = null,
        lastHugAt = 0L,
        revision = 1L,
        createdAt = 1L,
        updatedAt = 1L,
    )

    private class FakeDiskApi(
        snapshotId: String,
        private val failUpload: Boolean = false,
        private val remoteChangeEvent: String? = null,
    ) {
        val client = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val request = chain.request()
                    respond(request, snapshotId)
                },
            )
            .build()

        private fun respond(request: Request, snapshotId: String): Response {
            val path = request.url.encodedPath
            val queryPath = request.url.queryParameter("path")
            val body: String
            val code: Int

            when {
                request.url.host == "download.yandex.net" -> {
                    code = 200
                    body = if (path.endsWith("/change-event")) {
                        remoteChangeEvent.orEmpty()
                    } else {
                        """{"id":"$snapshotId"}"""
                    }
                }
                request.url.host == "uploader.yandex.net" && request.method == "PUT" -> {
                    code = if (failUpload) 500 else 201
                    body = if (failUpload) """{"error":"InternalError","message":"temporary failure"}""" else ""
                }
                path.endsWith("/resources/download") -> {
                    code = 200
                    val href = if (queryPath?.contains("/changes/") == true) {
                        "https://download.yandex.net/change-event"
                    } else {
                        "https://download.yandex.net/couple"
                    }
                    body = """{"href":"$href"}"""
                }
                path.endsWith("/resources/upload") -> {
                    code = 200
                    body = """{"href":"https://uploader.yandex.net/upload"}"""
                }
                path.endsWith("/resources") && request.url.queryParameter("limit") == "0" -> {
                    code = if (
                        queryPath == "disk:/OnlyForUs" ||
                        queryPath == "disk:/OnlyForUs/changes" ||
                        queryPath == "disk:/OnlyForUs/media"
                    ) 200 else 404
                    body = if (code == 200) """{"name":"OnlyForUs","type":"dir"}""" else """{"error":"NotFoundError"}"""
                }
                path.endsWith("/resources") && queryPath == "disk:/" -> {
                    code = 200
                    body = """{"_embedded":{"total":1,"items":[{"name":"OnlyForUs","path":"disk:/OnlyForUs","type":"dir","modified":"2026-01-01"}]}}"""
                }
                path.endsWith("/resources") && queryPath == "disk:/OnlyForUs/changes" && remoteChangeEvent != null -> {
                    code = 200
                    body = """{"_embedded":{"total":1,"items":[{"name":"100_future-event-1.json","path":"disk:/OnlyForUs/changes/100_future-event-1.json","type":"file","modified":"2026-01-01"}]}}"""
                }
                path.endsWith("/resources") -> {
                    code = 200
                    body = """{"_embedded":{"total":0,"items":[]}}"""
                }
                else -> {
                    code = 500
                    body = """{"error":"UnexpectedRequest","message":"Unexpected fake request: $path"}"""
                }
            }

            return Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("fake response")
                .body(body.toResponseBody())
                .build()
        }
    }

    private companion object {
        const val COUPLE_ID = "couple-a"
    }
}
