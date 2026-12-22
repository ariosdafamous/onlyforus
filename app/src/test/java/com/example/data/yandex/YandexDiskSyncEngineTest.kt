package com.example.data.yandex

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.CoupleSpaceEntity
import com.example.data.local.OnlyForUsDao
import com.example.data.local.OnlyForUsDatabase
import com.example.data.local.PendingSyncOpEntity
import com.example.data.local.WishlistItemEntity
import kotlinx.coroutines.runBlocking
import okio.Buffer
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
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

    @Test
    fun wishlistCreateUpdateDelete_syncsBetweenTwoIndependentRoomDatabases() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val databaseA = Room.inMemoryDatabaseBuilder(context, OnlyForUsDatabase::class.java)
            .allowMainThreadQueries().build()
        val databaseB = Room.inMemoryDatabaseBuilder(context, OnlyForUsDatabase::class.java)
            .allowMainThreadQueries().build()
        try {
            val daoA = databaseA.dao()
            val daoB = databaseB.dao()
            val sharedSpace = couple()
            daoA.upsertCoupleSpace(sharedSpace)
            daoB.upsertCoupleSpace(sharedSpace)

            val remote = SharedFakeDiskApi(
                initialFiles = mapOf(
                    "$SHARED_ROOT/couple.json" to YandexDiskSyncEngine.serializeCoupleSnapshot(sharedSpace).toByteArray(),
                ),
            )
            val sessionA = YandexSessionStore(context).apply { setSharedFolderPath(SHARED_ROOT) }
            val sessionB = YandexSessionStore(context).apply { setSharedFolderPath("disk:/OnlyForUs") }
            val engineA = engine(context, daoA, sessionA, remote)
            val engineB = engine(context, daoB, sessionB, remote)

            val created = wishlistItem(
                id = "wishlist-shared-1",
                authorUid = "owner",
                title = "Новый геймпад",
                revision = 1L,
                updatedAt = 100L,
            )
            daoA.upsertWishlistItem(created)
            enqueueWishlistEvent(daoA, created, "CREATE")

            assertSyncSuccess("client A create upload", engineA.syncCoupleSpace(COUPLE_ID))
            assertSyncSuccess("client B create download", engineB.syncCoupleSpace(COUPLE_ID))
            assertEquals("Новый геймпад", daoB.getWishlistItemById(created.id)?.title)

            val updated = created.copy(
                title = "Геймпад для двоих",
                purchased = true,
                revision = 2L,
                updatedAt = 200L,
            )
            daoB.upsertWishlistItem(updated)
            enqueueWishlistEvent(daoB, updated, "UPDATE")

            assertSyncSuccess("client B update upload", engineB.syncCoupleSpace(COUPLE_ID))
            assertSyncSuccess("client A update download", engineA.syncCoupleSpace(COUPLE_ID))
            val receivedUpdate = daoA.getWishlistItemById(created.id)
            assertEquals("Геймпад для двоих", receivedUpdate?.title)
            assertEquals(true, receivedUpdate?.purchased)

            val deleted = updated.copy(
                revision = 3L,
                updatedAt = 300L,
                deletedAt = 300L,
            )
            daoB.upsertWishlistItem(deleted)
            enqueueWishlistEvent(daoB, deleted, "DELETE")

            assertSyncSuccess("client B delete upload", engineB.syncCoupleSpace(COUPLE_ID))
            assertSyncSuccess("client A delete download", engineA.syncCoupleSpace(COUPLE_ID))
            assertEquals(300L, daoA.getWishlistItemById(created.id)?.deletedAt)

            // Replaying the same immutable events must not duplicate or resurrect the item.
            assertSyncSuccess("client A idempotent replay", engineA.syncCoupleSpace(COUPLE_ID))
            assertEquals(300L, daoA.getWishlistItemById(created.id)?.deletedAt)
            assertEquals(3, remote.fileCount("$SHARED_ROOT/changes"))
        } finally {
            databaseA.close()
            databaseB.close()
        }
    }


    private fun assertSyncSuccess(label: String, result: Result<Unit>) {
        val error = result.exceptionOrNull()
        assertTrue(
            "$label failed: ${error?.javaClass?.simpleName}: ${error?.message}",
            result.isSuccess,
        )
    }

    private fun wishlistItem(
        id: String,
        authorUid: String,
        title: String,
        revision: Long,
        updatedAt: Long,
        purchased: Boolean = false,
        deletedAt: Long? = null,
    ) = WishlistItemEntity(
        id = id,
        coupleId = COUPLE_ID,
        authorUid = authorUid,
        ownerPartner = "LYOVA",
        memberUidsCsv = "owner,partner",
        title = title,
        notes = "",
        link = "",
        priceHint = "",
        priority = "MEDIUM",
        purchased = purchased,
        revision = revision,
        createdAt = 100L,
        updatedAt = updatedAt,
        deletedAt = deletedAt,
    )

    private suspend fun enqueueWishlistEvent(
        dao: OnlyForUsDao,
        item: WishlistItemEntity,
        opType: String,
    ) {
        val opId = "wish_${item.id}_${item.revision}"
        val payload = JSONObject().apply {
            put("opId", opId)
            put("entityType", YandexDiskSyncEngine.ENTITY_WISHLIST)
            put("data", JSONObject().apply {
                put("id", item.id)
                put("authorUid", item.authorUid)
                put("ownerPartner", item.ownerPartner)
                put("memberUids", JSONArray(item.memberUidsCsv.split(",").filter { it.isNotBlank() }))
                put("title", item.title)
                put("notes", item.notes)
                put("link", item.link)
                put("priceHint", item.priceHint)
                put("priority", item.priority)
                put("purchased", item.purchased)
                put("revision", item.revision)
                put("createdAt", item.createdAt)
                put("updatedAt", item.updatedAt)
                if (item.deletedAt == null) put("deletedAt", JSONObject.NULL) else put("deletedAt", item.deletedAt)
            })
        }.toString()
        dao.enqueueOp(
            PendingSyncOpEntity(
                opId = opId,
                coupleId = COUPLE_ID,
                entityType = YandexDiskSyncEngine.ENTITY_WISHLIST,
                entityId = item.id,
                opType = opType,
                payloadJson = payload,
                createdAt = item.updatedAt,
            ),
        )
    }

    private fun engine(
        context: Context,
        dao: OnlyForUsDao,
        sessionStore: YandexSessionStore,
        api: SharedFakeDiskApi,
    ) = YandexDiskSyncEngine(
        appContext = context,
        dao = dao,
        diskClient = YandexDiskClient(tokenProvider = { "test-token" }, httpClient = api.client),
        sessionStore = sessionStore,
    )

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

    private class SharedFakeDiskApi(
        initialFiles: Map<String, ByteArray> = emptyMap(),
    ) {
        private val files = java.util.concurrent.ConcurrentHashMap<String, ByteArray>().apply {
            putAll(initialFiles)
        }
        private val directories = java.util.concurrent.ConcurrentHashMap.newKeySet<String>().apply {
            add(SHARED_ROOT)
            add("$SHARED_ROOT/changes")
            add("$SHARED_ROOT/media")
        }

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                val path = request.url.encodedPath
                val diskPath = request.url.queryParameter("path")
                when {
                    request.url.host == "uploader.yandex.net" && request.method == "PUT" -> {
                        val buffer = Buffer()
                        request.body?.writeTo(buffer)
                        files[diskPath.orEmpty()] = buffer.readByteArray()
                        response(request, 201, "")
                    }
                    request.url.host == "download.yandex.net" -> {
                        val bytes = files[request.url.queryParameter("path")]
                        if (bytes == null) response(request, 404, """{"error":"NotFoundError"}""")
                        else response(request, 200, bytes)
                    }
                    path.endsWith("/resources/download") -> {
                        if (files.containsKey(diskPath)) {
                            val href = "https://download.yandex.net/file?path=" + java.net.URLEncoder.encode(diskPath, "UTF-8")
                            response(request, 200, """{"href":"$href"}""")
                        } else response(request, 404, """{"error":"NotFoundError"}""")
                    }
                    path.endsWith("/resources/upload") -> {
                        val href = "https://uploader.yandex.net/upload?path=" + java.net.URLEncoder.encode(diskPath, "UTF-8")
                        response(request, 200, """{"href":"$href"}""")
                    }
                    path.endsWith("/resources") && request.url.queryParameter("limit") == "0" -> {
                        if (directories.contains(diskPath)) response(request, 200, """{"name":"shared","type":"dir"}""")
                        else response(request, 404, """{"error":"NotFoundError"}""")
                    }
                    path.endsWith("/resources") && request.method == "PUT" -> {
                        directories.add(diskPath.orEmpty())
                        response(request, 201, "")
                    }
                    path.endsWith("/resources") -> {
                        val items = JSONArray()
                        files.keys.filter { it.substringBeforeLast('/') == diskPath }.sorted().forEach { filePath ->
                            items.put(JSONObject()
                                .put("name", filePath.substringAfterLast('/'))
                                .put("path", filePath)
                                .put("type", "file")
                                .put("modified", "2026-01-01"))
                        }
                        val body = JSONObject().put(
                            "_embedded",
                            JSONObject().put("total", items.length()).put("items", items),
                        ).toString()
                        response(request, 200, body)
                    }
                    else -> response(request, 500, """{"error":"UnexpectedRequest","message":"$path"}""")
                }
            }
            .build()

        fun fileCount(folder: String): Int =
            files.keys.count { it.substringBeforeLast('/') == folder }

        private fun response(request: Request, code: Int, body: String): Response =
            response(request, code, body.toByteArray())

        private fun response(request: Request, code: Int, body: ByteArray): Response =
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("shared fake response")
                .body(body.toResponseBody())
                .build()
    }

    private class FakeDiskApi(
        snapshotId: String,
        private val failUpload: Boolean = false,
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
                    body = """{"id":"$snapshotId"}"""
                }
                request.url.host == "uploader.yandex.net" && request.method == "PUT" -> {
                    code = if (failUpload) 500 else 201
                    body = if (failUpload) """{"error":"InternalError","message":"temporary failure"}""" else ""
                }
                path.endsWith("/resources/download") -> {
                    code = 200
                    body = """{"href":"https://download.yandex.net/couple"}"""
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
        const val SHARED_ROOT = "disk:/onlyforus/onlyforuscloud"
    }
}
