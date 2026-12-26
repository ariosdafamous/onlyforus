package com.example.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.CoupleSpaceEntity
import com.example.data.local.DateIdeaEntity
import com.example.data.local.GameEntity
import com.example.data.local.LoveNoteEntity
import com.example.data.local.MemoryEntity
import com.example.data.local.OnlyForUsDao
import com.example.data.local.OnlyForUsDatabase
import com.example.data.local.PendingSyncOpEntity
import com.example.data.local.SpecialDateEntity
import com.example.data.local.UserProfileEntity
import com.example.data.local.WishlistItemEntity
import com.example.data.yandex.YandexDiskClient
import com.example.data.yandex.YandexDiskSyncEngine
import com.example.data.yandex.YandexSessionStore
import com.example.ui.CoupleViewModel
import com.example.ui.JoinPairUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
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
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CoupleJoinReplacementTest {

    @Test
    fun confirmedReplacementDeletesOnlyOldLocalPairAndSwitchesProfile() = runBlocking {
        val targetRemote = space(TARGET_ID).copy(
            ownerUid = "owner-target",
            memberUidsCsv = "owner-target,partner-target",
        )
        withFixture(
            targetFiles = mapOf("$TARGET_FOLDER/couple.json" to YandexDiskSyncEngine.serializeCoupleSnapshot(targetRemote)),
        ) { f ->
            seedOldPairWithData(f)
            seedOtherPair(f)
            val canceledBefore = f.canceled.toList()
            val enqueuedBefore = f.enqueued.toList()

            val outcome = f.repository.joinCoupleSpaceWithConfirmation(
                rawCode = TARGET_ID,
                role = Partner.ULYASHA,
                folderPath = TARGET_FOLDER,
                confirmedExistingCoupleId = OLD_ID,
            )

            assertTrue("Expected success, got $outcome", outcome is JoinCoupleOutcome.Success)
            assertEquals(TARGET_ID, (outcome as JoinCoupleOutcome.Success).coupleId)
            assertOldPairLocalDataDeleted(f)
            assertEquals(TARGET_ID, f.dao.getUserProfile(USER_ID)?.coupleId)
            assertEquals(Partner.ULYASHA.name, f.dao.getUserProfile(USER_ID)?.role)
            assertEquals(TARGET_FOLDER, f.sessionStore.getSharedFolderPath())
            assertTrue(f.dao.getCoupleSpace(TARGET_ID) != null)
            assertEquals(listOf(OLD_ID), f.canceled.drop(canceledBefore.size))
            assertEquals(listOf(TARGET_ID), f.enqueued.drop(enqueuedBefore.size))
            assertOtherPairUntouched(f)
        }
    }

    @Test
    fun replacementConfirmationRequestChangesNothingUntilUserConfirms() = runBlocking {
        val targetRemote = space(TARGET_ID)
        withFixture(
            targetFiles = mapOf("$TARGET_FOLDER/couple.json" to YandexDiskSyncEngine.serializeCoupleSnapshot(targetRemote)),
        ) { f ->
            seedOldPairWithData(f)
            val requestsBefore = f.disk.requests.size

            val outcome = f.repository.joinCoupleSpaceWithConfirmation(
                rawCode = TARGET_ID,
                role = Partner.ULYASHA,
                folderPath = TARGET_FOLDER,
                confirmedExistingCoupleId = null,
            )

            assertTrue("Expected replacement prompt, got $outcome", outcome is JoinCoupleOutcome.ReplacementRequired)
            outcome as JoinCoupleOutcome.ReplacementRequired
            assertEquals(OLD_ID, outcome.existingCoupleId)
            assertEquals(TARGET_ID, outcome.targetCoupleId)
            assertTrue("Cloud check must happen before prompt", f.disk.requests.size > requestsBefore)
            assertOldPairLocalDataPreserved(f)
            assertNull(f.dao.getCoupleSpace(TARGET_ID))
            assertEquals(OLD_ID, f.dao.getUserProfile(USER_ID)?.coupleId)
            assertEquals(SOURCE_FOLDER, f.sessionStore.getSharedFolderPath())
            assertTrue(f.canceled.isEmpty())
            assertTrue(f.enqueued.isEmpty())
        }
    }

    @Test
    fun cloudValidationFailureDoesNotDeleteOrSwitchEvenWithConfirmation() = runBlocking {
        withFixture(targetFiles = emptyMap()) { f ->
            seedOldPairWithData(f)

            val outcome = f.repository.joinCoupleSpaceWithConfirmation(
                rawCode = TARGET_ID,
                role = Partner.ULYASHA,
                folderPath = TARGET_FOLDER,
                confirmedExistingCoupleId = OLD_ID,
            )

            assertTrue("Expected cloud failure, got $outcome", outcome is JoinCoupleOutcome.Failure)
            val failure = outcome as JoinCoupleOutcome.Failure
            assertTrue(failure.message, failure.message.contains("Не удалось подключиться"))
            assertOldPairLocalDataPreserved(f)
            assertNull(f.dao.getCoupleSpace(TARGET_ID))
            assertEquals(OLD_ID, f.dao.getUserProfile(USER_ID)?.coupleId)
            assertEquals(SOURCE_FOLDER, f.sessionStore.getSharedFolderPath())
            assertTrue(f.canceled.isEmpty())
            assertTrue(f.enqueued.isEmpty())
        }
    }

    @Test
    fun localTransactionFailureRollsBackOldDeletionAndProfileSwitch() = runBlocking {
        val targetRemote = space(TARGET_ID)
        withFixture(
            targetFiles = mapOf("$TARGET_FOLDER/couple.json" to YandexDiskSyncEngine.serializeCoupleSnapshot(targetRemote)),
        ) { f ->
            seedOldPairWithData(f)
            f.database.openHelper.writableDatabase.execSQL(
                "CREATE TRIGGER fail_profile_switch BEFORE INSERT ON user_profiles " +
                    "WHEN NEW.coupleId = '$TARGET_ID' " +
                    "BEGIN SELECT RAISE(ABORT, 'forced local transaction failure'); END",
            )

            val outcome = f.repository.joinCoupleSpaceWithConfirmation(
                rawCode = TARGET_ID,
                role = Partner.ULYASHA,
                folderPath = TARGET_FOLDER,
                confirmedExistingCoupleId = OLD_ID,
            )

            assertTrue("Expected local failure, got $outcome", outcome is JoinCoupleOutcome.Failure)
            assertOldPairLocalDataPreserved(f)
            assertNull(f.dao.getCoupleSpace(TARGET_ID))
            assertEquals(OLD_ID, f.dao.getUserProfile(USER_ID)?.coupleId)
            assertEquals(SOURCE_FOLDER, f.sessionStore.getSharedFolderPath())
            assertTrue(f.enqueued.isEmpty())
        }
    }

    @Test
    fun cancelJoinReplacementClearsPromptAndKeepsOldLocalPair() = runBlocking {
        val targetRemote = space(TARGET_ID)
        withFixture(
            targetFiles = mapOf("$TARGET_FOLDER/couple.json" to YandexDiskSyncEngine.serializeCoupleSnapshot(targetRemote)),
        ) { f ->
            seedOldPairWithData(f)
            Dispatchers.setMain(UnconfinedTestDispatcher())
            try {
                val viewModel = CoupleViewModel(f.repository, USER_ID, f.context)
                viewModel.joinCoupleSpace(TARGET_ID, Partner.ULYASHA, TARGET_FOLDER)
                val promptState = awaitJoinState(viewModel) { it.replacementPrompt != null }

                assertEquals(OLD_ID, promptState.replacementPrompt?.existingCoupleId)
                assertEquals(TARGET_ID, promptState.replacementPrompt?.targetCoupleId)
                assertEquals(OLD_ID, f.dao.getUserProfile(USER_ID)?.coupleId)
                assertOldPairLocalDataPreserved(f)

                viewModel.cancelJoinCoupleReplacement()

                val canceledState = viewModel.joinPairState.value
                assertNull(canceledState.replacementPrompt)
                assertNull(canceledState.isSuccess)
                assertNull(canceledState.message)
                assertOldPairLocalDataPreserved(f)
                assertEquals(OLD_ID, f.dao.getUserProfile(USER_ID)?.coupleId)
                assertEquals(SOURCE_FOLDER, f.sessionStore.getSharedFolderPath())
                assertTrue(f.canceled.isEmpty())
                assertTrue(f.enqueued.isEmpty())
            } finally {
                Dispatchers.resetMain()
            }
        }
    }

    @Test
    fun confirmJoinReplacementFromViewModelPerformsSwitch() = runBlocking {
        val targetRemote = space(TARGET_ID)
        withFixture(
            targetFiles = mapOf("$TARGET_FOLDER/couple.json" to YandexDiskSyncEngine.serializeCoupleSnapshot(targetRemote)),
        ) { f ->
            seedOldPairWithData(f)
            Dispatchers.setMain(UnconfinedTestDispatcher())
            try {
                val viewModel = CoupleViewModel(f.repository, USER_ID, f.context)
                viewModel.joinCoupleSpace(TARGET_ID, Partner.ULYASHA, TARGET_FOLDER)
                awaitJoinState(viewModel) { it.replacementPrompt != null }

                viewModel.confirmJoinCoupleReplacement()
                val successState = awaitJoinState(viewModel) { it.isSuccess == true }

                assertEquals(TARGET_ID, successState.coupleId)
                assertNull(successState.replacementPrompt)
                assertEquals(TARGET_ID, f.dao.getUserProfile(USER_ID)?.coupleId)
                assertEquals(TARGET_FOLDER, f.sessionStore.getSharedFolderPath())
                assertOldPairLocalDataDeleted(f)
            } finally {
                Dispatchers.resetMain()
            }
        }
    }

    @Test
    fun ordinaryJoinWithoutOldPairStillWorksAndDoesNotCancelOtherWork() = runBlocking {
        val targetRemote = space(TARGET_ID)
        withFixture(
            targetFiles = mapOf("$TARGET_FOLDER/couple.json" to YandexDiskSyncEngine.serializeCoupleSnapshot(targetRemote)),
        ) { f ->
            val outcome = f.repository.joinCoupleSpaceWithConfirmation(
                rawCode = TARGET_ID,
                role = Partner.LYOVA,
                folderPath = TARGET_FOLDER,
                confirmedExistingCoupleId = null,
            )

            assertTrue("Expected success, got $outcome", outcome is JoinCoupleOutcome.Success)
            assertEquals(TARGET_ID, f.dao.getUserProfile(USER_ID)?.coupleId)
            assertEquals(Partner.LYOVA.name, f.dao.getUserProfile(USER_ID)?.role)
            assertEquals(TARGET_FOLDER, f.sessionStore.getSharedFolderPath())
            assertTrue(f.dao.getCoupleSpace(TARGET_ID) != null)
            assertTrue(f.canceled.isEmpty())
            assertEquals(listOf(TARGET_ID), f.enqueued)
        }
    }

    private suspend fun awaitJoinState(
        viewModel: CoupleViewModel,
        predicate: (JoinPairUiState) -> Boolean,
    ): JoinPairUiState {
        var state = viewModel.joinPairState.value
        withTimeout(5_000) {
            while (!predicate(state)) {
                delay(10)
                state = viewModel.joinPairState.value
            }
        }
        return state
    }

    private class Fixture(
        val context: Context,
        val database: OnlyForUsDatabase,
        val dao: OnlyForUsDao,
        val sessionStore: YandexSessionStore,
        val disk: FakeDisk,
        val repository: CoupleRepository,
        val canceled: MutableList<String>,
        val enqueued: MutableList<String>,
    )

    private suspend fun withFixture(
        targetFiles: Map<String, String>,
        block: suspend (Fixture) -> Unit,
    ) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = Room.inMemoryDatabaseBuilder(context, OnlyForUsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = database.dao()
            val sessionStore = YandexSessionStore(context)
            sessionStore.setSharedFolderPath(SOURCE_FOLDER)
            val disk = FakeDisk(
                targetFiles = targetFiles,
                initialFolders = setOf(TARGET_FOLDER, "$TARGET_FOLDER/changes", "$TARGET_FOLDER/media"),
            )
            val canceled = mutableListOf<String>()
            val enqueued = mutableListOf<String>()
            val repository = CoupleRepository(
                appContext = context,
                dao = dao,
                sessionStore = sessionStore,
                currentUserId = USER_ID,
                database = database,
                diskClient = YandexDiskClient(
                    tokenProvider = { "test-token" },
                    httpClient = disk.client,
                ),
                backgroundSyncEnqueuer = { enqueued += it },
                backgroundSyncCanceller = { canceled += it },
            )
            block(Fixture(context, database, dao, sessionStore, disk, repository, canceled, enqueued))
        } finally {
            database.close()
        }
    }

    private suspend fun seedOldPairWithData(f: Fixture) {
        f.dao.upsertUserProfile(
            UserProfileEntity(
                userId = USER_ID,
                role = Partner.ULYASHA.name,
                coupleId = OLD_ID,
                displayName = Partner.ULYASHA.displayName,
                createdAt = 1L,
                updatedAt = 1L,
            ),
        )
        f.dao.upsertCoupleSpace(space(OLD_ID))
        f.dao.upsertNote(note("old-note", OLD_ID))
        f.dao.upsertIdea(
            DateIdeaEntity(
                id = "old-idea",
                coupleId = OLD_ID,
                authorUid = USER_ID,
                author = "Ульяша",
                memberUidsCsv = "u1,u2",
                title = "Старая идея",
                details = "Детали",
                category = "DATE",
                done = false,
                favorite = false,
                revision = 1L,
                createdAt = 1L,
                updatedAt = 1L,
            ),
        )
        f.dao.upsertSpecialDate(
            SpecialDateEntity(
                id = "old-date",
                coupleId = OLD_ID,
                authorUid = USER_ID,
                memberUidsCsv = "u1,u2",
                title = "Старая дата",
                epochDay = 20_000L,
                repeatsYearly = false,
                iconKey = "heart",
                revision = 1L,
                createdAt = 1L,
                updatedAt = 1L,
            ),
        )
        f.dao.upsertMemory(
            MemoryEntity(
                id = "old-memory",
                coupleId = OLD_ID,
                authorUid = USER_ID,
                author = "Ульяша",
                memberUidsCsv = "u1,u2",
                title = "Старое воспоминание",
                story = "Текст",
                epochDay = 20_000L,
                photoRemoteName = null,
                localPhotoPath = null,
                revision = 1L,
                createdAt = 1L,
                updatedAt = 1L,
            ),
        )
        f.dao.upsertWishlistItem(
            WishlistItemEntity(
                id = "old-wish",
                coupleId = OLD_ID,
                authorUid = USER_ID,
                ownerPartner = Partner.ULYASHA.name,
                memberUidsCsv = "u1,u2",
                title = "Старое желание",
                notes = "",
                link = "",
                priceHint = "",
                priority = "NORMAL",
                purchased = false,
                revision = 1L,
                createdAt = 1L,
                updatedAt = 1L,
            ),
        )
        f.dao.upsertGame(
            GameEntity(
                id = "old-game",
                coupleId = OLD_ID,
                authorUid = USER_ID,
                addedBy = "Ульяша",
                memberUidsCsv = "u1,u2",
                title = "Старая игра",
                platform = "PC",
                genre = "Coop",
                coop = true,
                status = "PLANNED",
                rating = 0,
                review = "",
                revision = 1L,
                createdAt = 1L,
                updatedAt = 1L,
            ),
        )
        f.dao.enqueueOp(
            PendingSyncOpEntity(
                opId = "old-pending-op",
                coupleId = OLD_ID,
                entityType = "note",
                entityId = "old-note",
                opType = "UPSERT",
                payloadJson = "{}",
                createdAt = 1L,
            ),
        )
        f.database.openHelper.writableDatabase.execSQL(
            "INSERT INTO pair_migration_journal " +
                "(migrationId, sourceCoupleId, targetCoupleId, stage, status, sourceChecksum, " +
                "notesMerged, ideasMerged, datesMerged, memoriesMerged, wishlistMerged, gamesMerged, " +
                "conflicts, remappedIds, outboxRewired, mediaPending, lastError, createdAt, updatedAt) " +
                "VALUES ('old-journal', '$OLD_ID', 'OTHERSPACE2', 'COMMITTED', 'COMMITTED', 'sum', " +
                "0, 0, 0, 0, 0, 0, 0, 0, 0, 0, NULL, 1, 1)",
        )
    }

    private suspend fun seedOtherPair(f: Fixture) {
        f.dao.upsertCoupleSpace(space(OTHER_ID))
        f.dao.upsertNote(note("other-note", OTHER_ID))
        f.dao.enqueueOp(
            PendingSyncOpEntity(
                opId = "other-pending-op",
                coupleId = OTHER_ID,
                entityType = "note",
                entityId = "other-note",
                opType = "UPSERT",
                payloadJson = "{}",
                createdAt = 1L,
            ),
        )
    }

    private suspend fun assertOldPairLocalDataDeleted(f: Fixture) {
        assertNull(f.dao.getCoupleSpace(OLD_ID))
        assertEquals(0, f.dao.countAllNotes(OLD_ID))
        assertEquals(0, f.dao.countAllIdeas(OLD_ID))
        assertEquals(0, f.dao.countAllSpecialDates(OLD_ID))
        assertTrue(f.dao.getAllMemoriesForMigration(OLD_ID).isEmpty())
        assertEquals(0, f.dao.countAllWishlistItems(OLD_ID))
        assertEquals(0, f.dao.countAllGames(OLD_ID))
        assertEquals(0, f.dao.getPendingOpsCount(OLD_ID))
        assertEquals(0, journalCount(f, OLD_ID))
    }

    private suspend fun assertOldPairLocalDataPreserved(f: Fixture) {
        assertTrue(f.dao.getCoupleSpace(OLD_ID) != null)
        assertEquals(1, f.dao.countAllNotes(OLD_ID))
        assertEquals(1, f.dao.countAllIdeas(OLD_ID))
        assertEquals(1, f.dao.countAllSpecialDates(OLD_ID))
        assertEquals(1, f.dao.getAllMemoriesForMigration(OLD_ID).size)
        assertEquals(1, f.dao.countAllWishlistItems(OLD_ID))
        assertEquals(1, f.dao.countAllGames(OLD_ID))
        assertEquals(1, f.dao.getPendingOpsCount(OLD_ID))
        assertEquals(1, journalCount(f, OLD_ID))
    }

    private suspend fun assertOtherPairUntouched(f: Fixture) {
        assertTrue(f.dao.getCoupleSpace(OTHER_ID) != null)
        assertEquals(1, f.dao.countAllNotes(OTHER_ID))
        assertEquals(1, f.dao.getPendingOpsCount(OTHER_ID))
    }

    private fun journalCount(f: Fixture, coupleId: String): Int =
        f.database.openHelper.readableDatabase.query(
            "SELECT COUNT(*) FROM pair_migration_journal WHERE sourceCoupleId = ? OR targetCoupleId = ?",
            arrayOf(coupleId, coupleId),
        ).use { cursor ->
            cursor.moveToFirst()
            cursor.getInt(0)
        }

    private fun space(id: String) = CoupleSpaceEntity(
        id = id,
        ownerUid = "owner-$id",
        memberUidsCsv = "u1,u2",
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

    private fun note(id: String, coupleId: String) = LoveNoteEntity(
        id = id,
        coupleId = coupleId,
        authorUid = "u1",
        author = "Лёва",
        memberUidsCsv = "u1,u2",
        title = "Заметка $id",
        body = "Текст",
        category = "LOVE",
        paperTint = "rose",
        favorite = false,
        revision = 1L,
        createdAt = 10L,
        updatedAt = 20L,
    )

    private class FakeDisk(
        targetFiles: Map<String, String>,
        initialFolders: Set<String>,
    ) {
        val requests = java.util.Collections.synchronizedList(mutableListOf<String>())
        val files = ConcurrentHashMap<String, String>().apply { putAll(targetFiles) }
        val folders = ConcurrentHashMap.newKeySet<String>().apply { addAll(initialFolders) }

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                val path = request.url.encodedPath
                val diskPath = request.url.queryParameter("path")
                requests.add("${request.method} $path?path=$diskPath")
                when {
                    request.url.host == "download.yandex.net" -> {
                        val body = diskPath?.let { files[it] }
                        if (body == null) respond(request, 404, "") else respond(request, 200, body)
                    }
                    request.url.host == "uploader.yandex.net" && request.method == "PUT" -> {
                        val buffer = Buffer()
                        request.body?.writeTo(buffer)
                        if (diskPath != null) files[diskPath] = buffer.readUtf8()
                        respond(request, 201, "")
                    }
                    path.endsWith("/resources/download") -> {
                        if (diskPath != null && files.containsKey(diskPath)) {
                            val href = "https://download.yandex.net/file?path=" +
                                URLEncoder.encode(diskPath, "UTF-8")
                            respond(request, 200, """{"href":"$href"}""")
                        } else {
                            respond(request, 404, """{"error":"NotFoundError"}""")
                        }
                    }
                    path.endsWith("/resources/upload") -> {
                        if (diskPath != null) {
                            val href = "https://uploader.yandex.net/upload?path=" +
                                URLEncoder.encode(diskPath, "UTF-8")
                            respond(request, 200, """{"href":"$href"}""")
                        } else {
                            respond(request, 500, """{"error":"BadRequest"}""")
                        }
                    }
                    path.endsWith("/resources") && request.method == "PUT" -> {
                        if (diskPath != null) folders.add(diskPath)
                        respond(request, 201, "")
                    }
                    path.endsWith("/resources") && request.url.queryParameter("limit") == "0" -> {
                        if (diskPath != null && folders.contains(diskPath)) {
                            respond(request, 200, """{"name":"folder","type":"dir"}""")
                        } else {
                            respond(request, 404, """{"error":"NotFoundError"}""")
                        }
                    }
                    path.endsWith("/resources") -> {
                        val items = JSONArray()
                        if (diskPath != null) {
                            files.keys.filter { it.substringBeforeLast('/') == diskPath }
                                .sorted()
                                .forEach { filePath ->
                                    items.put(
                                        JSONObject()
                                            .put("name", filePath.substringAfterLast('/'))
                                            .put("path", filePath)
                                            .put("type", "file")
                                            .put("modified", "2026-01-01"),
                                    )
                                }
                            folders.filter { it != diskPath && it.substringBeforeLast('/') == diskPath }
                                .sorted()
                                .forEach { folderPath ->
                                    items.put(
                                        JSONObject()
                                            .put("name", folderPath.substringAfterLast('/'))
                                            .put("path", folderPath)
                                            .put("type", "dir")
                                            .put("modified", "2026-01-01"),
                                    )
                                }
                        }
                        val body = JSONObject().put(
                            "_embedded",
                            JSONObject().put("total", items.length()).put("items", items),
                        ).toString()
                        respond(request, 200, body)
                    }
                    else -> respond(request, 500, """{"error":"UnexpectedRequest","message":"$path"}""")
                }
            }
            .build()

        private fun respond(request: Request, code: Int, body: String): Response =
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("fake response")
                .body(body.toResponseBody())
                .build()
    }

    private companion object {
        const val USER_ID = "ulyasha-user"
        const val OLD_ID = "OLDSPACE"
        const val TARGET_ID = "MAINSPACE"
        const val OTHER_ID = "OTHERSPACE"
        const val SOURCE_FOLDER = "disk:/source-folder"
        const val TARGET_FOLDER = "disk:/onlyforuscloud"
    }
}
