package com.example.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.CoupleSpaceEntity
import com.example.data.local.LoveNoteEntity
import com.example.data.local.MemoryEntity
import com.example.data.local.OnlyForUsDao
import com.example.data.local.OnlyForUsDatabase
import com.example.data.local.UserProfileEntity
import com.example.data.migration.PairMigrationState
import com.example.data.yandex.YandexDiskClient
import com.example.data.yandex.YandexDiskSyncEngine
import com.example.data.yandex.YandexSessionStore
import com.example.ui.CoupleScreenState
import com.example.ui.CoupleViewModel
import com.example.ui.TransferOldDataStatus
import com.example.ui.TransferOldDataUiState
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CouplePairMigrationFlowTest {

    @Test
    fun migrationLoadsTargetFromDiskKeepsSourceProfileFolderAndIsIdempotent() = runBlocking {
        val sourceCounters = HugCounterState.increment("{}", Partner.LYOVA, "old-device")
        val targetCounters = HugCounterState.increment("{}", Partner.ULYASHA, "target-device")
        val targetRemote = space(TARGET_ID).copy(
            legacyHugCount = 5L,
            hugCountersJson = targetCounters,
            hugCount = 6L,
            ownerUid = "owner-target",
            memberUidsCsv = "owner-target,partner-target",
        )
        withFixture(
            diskFiles = mapOf("$TARGET_FOLDER/couple.json" to YandexDiskSyncEngine.serializeCoupleSnapshot(targetRemote)),
            diskFolders = setOf(TARGET_FOLDER),
        ) { f ->
            val source = space(SOURCE_ID).copy(
                legacyHugCount = 3L,
                hugCountersJson = sourceCounters,
                hugCount = 4L,
            )
            seedSource(f, source)
            f.dao.upsertNote(note("n1", SOURCE_ID))
            val sourceBefore = f.dao.getCoupleSpace(SOURCE_ID)!!
            val sourceNoteBefore = f.dao.getAllNotesForMigration(SOURCE_ID).single()

            val result = f.repository.migrateCoupleSpace(SOURCE_ID, TARGET_ID)

            assertTrue(result.message, result.success)
            assertEquals("COMMITTED", result.stage)
            val target = f.dao.getCoupleSpace(TARGET_ID)!!
            assertEquals(PairMigrationState.COMPLETED, target.pairMigrationState)
            assertEquals(SOURCE_ID, target.pairMigrationSourceId)
            assertEquals(1, f.dao.countAllNotes(TARGET_ID))
            assertEquals(1, f.dao.countAllNotes(SOURCE_ID))
            assertEquals(8L, target.legacyHugCount)
            assertEquals(2L, HugCounterState.total(target.hugCountersJson))
            assertEquals(10L, target.hugCount)
            assertEquals(sourceBefore, f.dao.getCoupleSpace(SOURCE_ID))
            assertEquals(sourceNoteBefore, f.dao.getAllNotesForMigration(SOURCE_ID).single())
            assertEquals(SOURCE_ID, f.dao.getUserProfile(USER_ID)?.coupleId)
            assertEquals(SOURCE_FOLDER, f.sessionStore.getSharedFolderPath())

            val rerun = f.repository.migrateCoupleSpace(SOURCE_ID, TARGET_ID)

            assertTrue(rerun.message, rerun.success)
            val targetAfterRerun = f.dao.getCoupleSpace(TARGET_ID)!!
            assertEquals(1, f.dao.countAllNotes(TARGET_ID))
            assertEquals(8L, targetAfterRerun.legacyHugCount)
            assertEquals(2L, HugCounterState.total(targetAfterRerun.hugCountersJson))
            assertEquals(10L, targetAfterRerun.hugCount)
            assertEquals(PairMigrationState.COMPLETED, targetAfterRerun.pairMigrationState)
            assertEquals(SOURCE_ID, targetAfterRerun.pairMigrationSourceId)
            assertEquals(sourceBefore, f.dao.getCoupleSpace(SOURCE_ID))
            assertEquals(SOURCE_ID, f.dao.getUserProfile(USER_ID)?.coupleId)
            assertEquals(SOURCE_FOLDER, f.sessionStore.getSharedFolderPath())
        }
    }

    @Test
    fun failedTargetLoadChangesNothingAndReportsError() = runBlocking {
        withFixture { f ->
            val source = space(SOURCE_ID).copy(legacyHugCount = 3L, hugCount = 3L)
            seedSource(f, source)
            val sourceBefore = f.dao.getCoupleSpace(SOURCE_ID)!!

            val result = f.repository.migrateCoupleSpace(SOURCE_ID, TARGET_ID)

            assertFalse(result.success)
            assertTrue(result.message, result.message.contains("Не удалось найти пару с кодом"))
            assertNull(f.dao.getCoupleSpace(TARGET_ID))
            assertEquals(sourceBefore, f.dao.getCoupleSpace(SOURCE_ID))
            assertEquals(SOURCE_ID, f.dao.getUserProfile(USER_ID)?.coupleId)
            assertEquals(SOURCE_FOLDER, f.sessionStore.getSharedFolderPath())
        }
    }

    @Test
    fun invalidTargetCodesAreRejectedBeforeAnyDiskOrStateChange() = runBlocking {
        withFixture { f ->
            val source = space(SOURCE_ID)
            seedSource(f, source)
            val sourceBefore = f.dao.getCoupleSpace(SOURCE_ID)!!
            val requestsBefore = f.disk.requests.size

            val same = f.repository.migrateCoupleSpace(SOURCE_ID, SOURCE_ID.lowercase())
            assertFalse(same.success)
            assertTrue(same.message, same.message.contains("совпадают"))

            val tooShort = f.repository.migrateCoupleSpace(SOURCE_ID, "AB")
            assertFalse(tooShort.success)
            assertEquals("Код приглашения должен состоять из 6–16 латинских букв и цифр", tooShort.message)

            val cyrillic = f.repository.migrateCoupleSpace(SOURCE_ID, "ПРИВЕТ123")
            assertFalse(cyrillic.success)
            assertEquals("Код приглашения должен состоять из 6–16 латинских букв и цифр", cyrillic.message)

            assertEquals(requestsBefore, f.disk.requests.size)
            assertNull(f.dao.getCoupleSpace(TARGET_ID))
            assertEquals(sourceBefore, f.dao.getCoupleSpace(SOURCE_ID))
            assertEquals(SOURCE_ID, f.dao.getUserProfile(USER_ID)?.coupleId)
            assertEquals(SOURCE_FOLDER, f.sessionStore.getSharedFolderPath())

            val viewModel = CoupleViewModel(f.repository, USER_ID, f.context)
            viewModel.startSpaceMigration(SOURCE_ID, SOURCE_ID)
            val state = viewModel.pairMigrationState.value
            assertNotNull(state)
            assertFalse(state!!.isRunning)
            assertTrue(state.message, state.message.contains("совпадают"))
            assertEquals(requestsBefore, f.disk.requests.size)
        }
    }

    @Test
    fun joinIsBlockedBeforeMigrationAndAfterMigrationFromAnotherSpace() = runBlocking {
        val targetRemote = space(TARGET_ID).copy(legacyHugCount = 2L, hugCount = 2L)
        withFixture(
            diskFiles = mapOf("$TARGET_FOLDER/couple.json" to YandexDiskSyncEngine.serializeCoupleSnapshot(targetRemote)),
            diskFolders = setOf(TARGET_FOLDER),
        ) { f ->
            val source = space(SOURCE_ID)
            seedSource(f, source)
            val sourceBefore = f.dao.getCoupleSpace(SOURCE_ID)!!

            val blocked = f.repository.joinCoupleSpace(TARGET_ID, Partner.ULYASHA, TARGET_FOLDER)

            assertTrue(blocked.isFailure)
            assertTrue(
                blocked.exceptionOrNull()?.message.orEmpty().contains("уже есть пара"),
            )
            assertEquals(SOURCE_ID, f.dao.getUserProfile(USER_ID)?.coupleId)
            assertEquals(SOURCE_FOLDER, f.sessionStore.getSharedFolderPath())
            assertNull(f.dao.getCoupleSpace(TARGET_ID))

            // Even a completed marker from a different current space must not unlock switching.
            f.dao.upsertCoupleSpace(
                space(TARGET_ID).copy(
                    pairMigrationState = PairMigrationState.COMPLETED,
                    pairMigrationSourceId = OTHER_ID,
                    pairMigrationSourceChecksum = "checksum-other",
                    pairMigrationCompletedAt = 10L,
                ),
            )
            val foreign = f.repository.joinCoupleSpace(TARGET_ID, Partner.ULYASHA, TARGET_FOLDER)

            assertTrue(foreign.isFailure)
            assertTrue(
                foreign.exceptionOrNull()?.message.orEmpty().contains("уже есть пара"),
            )
            assertEquals(SOURCE_ID, f.dao.getUserProfile(USER_ID)?.coupleId)
            assertEquals(SOURCE_FOLDER, f.sessionStore.getSharedFolderPath())
            assertEquals(sourceBefore, f.dao.getCoupleSpace(SOURCE_ID))
        }
    }

    @Test
    fun joinIsAllowedAfterCompletedMigrationFromCurrentSpaceAndKeepsSource() = runBlocking {
        val targetRemote = space(TARGET_ID).copy(
            legacyHugCount = 2L,
            hugCount = 2L,
            memberUidsCsv = "owner-target,partner-target",
        )
        withFixture(
            diskFiles = mapOf("$TARGET_FOLDER/couple.json" to YandexDiskSyncEngine.serializeCoupleSnapshot(targetRemote)),
            diskFolders = setOf(TARGET_FOLDER, "$TARGET_FOLDER/changes", "$TARGET_FOLDER/media"),
        ) { f ->
            val source = space(SOURCE_ID).copy(legacyHugCount = 3L, hugCount = 3L)
            seedSource(f, source)
            f.dao.upsertNote(note("n1", SOURCE_ID))
            val sourceBefore = f.dao.getCoupleSpace(SOURCE_ID)!!
            val sourceNoteBefore = f.dao.getAllNotesForMigration(SOURCE_ID).single()

            val migration = f.repository.migrateCoupleSpace(SOURCE_ID, TARGET_ID)
            assertTrue(migration.message, migration.success)
            assertEquals(SOURCE_ID, f.dao.getUserProfile(USER_ID)?.coupleId)
            assertEquals(SOURCE_FOLDER, f.sessionStore.getSharedFolderPath())
            val targetAfterMigration = f.dao.getCoupleSpace(TARGET_ID)!!
            assertEquals(PairMigrationState.COMPLETED, targetAfterMigration.pairMigrationState)
            assertEquals(SOURCE_ID, targetAfterMigration.pairMigrationSourceId)

            val joined = f.repository.joinCoupleSpace(TARGET_ID, Partner.ULYASHA, TARGET_FOLDER)

            assertTrue("join failed: ${joined.exceptionOrNull()?.message}", joined.isSuccess)
            assertEquals(TARGET_ID, joined.getOrNull())
            assertEquals(TARGET_ID, f.dao.getUserProfile(USER_ID)?.coupleId)
            assertEquals(TARGET_FOLDER, f.sessionStore.getSharedFolderPath())
            val targetAfterJoin = f.dao.getCoupleSpace(TARGET_ID)!!
            assertEquals(PairMigrationState.COMPLETED, targetAfterJoin.pairMigrationState)
            assertEquals(SOURCE_ID, targetAfterJoin.pairMigrationSourceId)
            assertEquals(1, f.dao.countAllNotes(TARGET_ID))
            assertEquals(sourceBefore, f.dao.getCoupleSpace(SOURCE_ID))
            assertEquals(sourceNoteBefore, f.dao.getAllNotesForMigration(SOURCE_ID).single())
        }
    }

    @Test
    fun createIsBlockedWithoutCompletedMigrationAndAllowedAfterCompletedMigrationFromCurrentSpace() = runBlocking {
        val targetRemote = space(TARGET_ID).copy(legacyHugCount = 2L, hugCount = 2L)
        withFixture(
            diskFiles = mapOf("$TARGET_FOLDER/couple.json" to YandexDiskSyncEngine.serializeCoupleSnapshot(targetRemote)),
            diskFolders = setOf(TARGET_FOLDER),
        ) { f ->
            val source = space(SOURCE_ID).copy(legacyHugCount = 3L, hugCount = 3L)
            seedSource(f, source)
            val sourceBefore = f.dao.getCoupleSpace(SOURCE_ID)!!

            val blocked = f.repository.createCoupleSpace(Partner.ULYASHA, NEW_FOLDER)
            assertTrue(blocked.isFailure)
            assertTrue(blocked.exceptionOrNull()?.message.orEmpty().contains("уже есть пара"))
            assertEquals(SOURCE_ID, f.dao.getUserProfile(USER_ID)?.coupleId)
            assertEquals(SOURCE_FOLDER, f.sessionStore.getSharedFolderPath())
            assertFalse(f.disk.folders.contains(NEW_FOLDER))

            // A completed migration from another space does not unlock creation.
            f.dao.upsertCoupleSpace(
                space("OTHERSPC").copy(
                    pairMigrationState = PairMigrationState.COMPLETED,
                    pairMigrationSourceId = OTHER_ID,
                ),
            )
            val wrongSource = f.repository.createCoupleSpace(Partner.ULYASHA, NEW_FOLDER)
            assertTrue(wrongSource.isFailure)
            assertTrue(wrongSource.exceptionOrNull()?.message.orEmpty().contains("уже есть пара"))

            val migration = f.repository.migrateCoupleSpace(SOURCE_ID, TARGET_ID)
            assertTrue(migration.message, migration.success)
            assertEquals(SOURCE_ID, f.dao.getUserProfile(USER_ID)?.coupleId)
            assertEquals(SOURCE_FOLDER, f.sessionStore.getSharedFolderPath())

            val created = f.repository.createCoupleSpace(Partner.ULYASHA, NEW_FOLDER)

            assertTrue("create failed: ${created.exceptionOrNull()?.message}", created.isSuccess)
            val newCode = created.getOrNull()!!
            assertTrue(newCode.matches(Regex("^[A-Z0-9]{6,16}$")))
            assertEquals(newCode, f.dao.getUserProfile(USER_ID)?.coupleId)
            assertEquals(NEW_FOLDER, f.sessionStore.getSharedFolderPath())
            assertNotNull(f.dao.getCoupleSpace(newCode))
            assertEquals(sourceBefore, f.dao.getCoupleSpace(SOURCE_ID))
            val target = f.dao.getCoupleSpace(TARGET_ID)!!
            assertEquals(PairMigrationState.COMPLETED, target.pairMigrationState)
            assertEquals(SOURCE_ID, target.pairMigrationSourceId)
        }
    }

    @Test
    fun failedMigrationAfterTargetLoadResumesWithoutDuplicatesAndKeepsProfileFolder() = runBlocking {
        val targetRemote = space(TARGET_ID).copy(
            legacyHugCount = 5L,
            hugCountersJson = HugCounterState.increment("{}", Partner.ULYASHA, "target-device"),
            hugCount = 6L,
        )
        withFixture(
            diskFiles = mapOf("$TARGET_FOLDER/couple.json" to YandexDiskSyncEngine.serializeCoupleSnapshot(targetRemote)),
            diskFolders = setOf(TARGET_FOLDER),
        ) { f ->
            val source = space(SOURCE_ID).copy(legacyHugCount = 3L, hugCount = 3L)
            seedSource(f, source)
            f.dao.upsertNote(note("n1", SOURCE_ID))
            f.dao.upsertMemory(
                memory(
                    "m1",
                    SOURCE_ID,
                    photoRemoteName = "photo.jpg",
                    localPhotoPath = "/no/such/photo.jpg",
                ),
            )
            val sourceBefore = f.dao.getCoupleSpace(SOURCE_ID)!!

            val blocked = f.repository.migrateCoupleSpace(SOURCE_ID, TARGET_ID)

            assertFalse(blocked.success)
            assertEquals("BLOCKED", blocked.journal?.status)
            assertEquals(1, blocked.journal?.mediaPending)
            val targetAfterBlocked = f.dao.getCoupleSpace(TARGET_ID)!!
            assertEquals(PairMigrationState.MERGE_COMMITTED, targetAfterBlocked.pairMigrationState)
            assertEquals(SOURCE_ID, targetAfterBlocked.pairMigrationSourceId)
            assertEquals(8L, targetAfterBlocked.legacyHugCount)
            assertEquals(1, f.dao.countAllNotes(TARGET_ID))
            assertEquals(1, f.dao.getAllMemoriesForMigration(TARGET_ID).size)
            assertEquals(sourceBefore, f.dao.getCoupleSpace(SOURCE_ID))
            assertEquals(SOURCE_ID, f.dao.getUserProfile(USER_ID)?.coupleId)
            assertEquals(SOURCE_FOLDER, f.sessionStore.getSharedFolderPath())

            val photo = File(f.context.cacheDir, "pair-migration-test-photo.jpg").apply {
                writeBytes(byteArrayOf(1, 2, 3))
            }
            try {
                f.dao.upsertMemory(
                    memory(
                        "m1",
                        SOURCE_ID,
                        photoRemoteName = "photo.jpg",
                        localPhotoPath = photo.absolutePath,
                    ),
                )

                val resumed = f.repository.migrateCoupleSpace(SOURCE_ID, TARGET_ID)

                assertTrue(resumed.message, resumed.success)
                val targetAfterResume = f.dao.getCoupleSpace(TARGET_ID)!!
                assertEquals(PairMigrationState.COMPLETED, targetAfterResume.pairMigrationState)
                assertEquals(SOURCE_ID, targetAfterResume.pairMigrationSourceId)
                assertEquals(1, f.dao.countAllNotes(TARGET_ID))
                assertEquals(1, f.dao.getAllMemoriesForMigration(TARGET_ID).size)
                assertEquals(8L, targetAfterResume.legacyHugCount)
                assertEquals(1L, HugCounterState.total(targetAfterResume.hugCountersJson))
                assertEquals(9L, targetAfterResume.hugCount)
                assertEquals(sourceBefore, f.dao.getCoupleSpace(SOURCE_ID))
                assertEquals(1, f.dao.countAllNotes(SOURCE_ID))
                assertEquals(1, f.dao.getAllMemoriesForMigration(SOURCE_ID).size)
                assertEquals(SOURCE_ID, f.dao.getUserProfile(USER_ID)?.coupleId)
                assertEquals(SOURCE_FOLDER, f.sessionStore.getSharedFolderPath())
            } finally {
                photo.delete()
            }
        }
    }

    @Test
    fun transferOldDataMigratesThenJoinsSwitchesProfileAndIgnoresRepeatedStart() = runBlocking {
        val targetRemote = space(TARGET_ID).copy(
            legacyHugCount = 2L,
            hugCount = 2L,
            memberUidsCsv = "owner-target,partner-target",
        )
        withFixture(
            diskFiles = mapOf("$TARGET_FOLDER/couple.json" to YandexDiskSyncEngine.serializeCoupleSnapshot(targetRemote)),
            diskFolders = setOf(TARGET_FOLDER, "$TARGET_FOLDER/changes", "$TARGET_FOLDER/media"),
        ) { f ->
            val source = space(SOURCE_ID).copy(legacyHugCount = 3L, hugCount = 3L)
            seedSource(f, source)
            f.dao.upsertNote(note("n1", SOURCE_ID))
            val sourceBefore = f.dao.getCoupleSpace(SOURCE_ID)!!
            val sourceNoteBefore = f.dao.getAllNotesForMigration(SOURCE_ID).single()

            Dispatchers.setMain(UnconfinedTestDispatcher())
            try {
                val viewModel = CoupleViewModel(f.repository, USER_ID, f.context)
                viewModel.startTransferOldData(
                    SOURCE_ID,
                    TARGET_ID,
                    Partner.ULYASHA,
                    SOURCE_FOLDER,
                    confirmed = true,
                )
                viewModel.startTransferOldData(
                    SOURCE_ID,
                    TARGET_ID,
                    Partner.ULYASHA,
                    SOURCE_FOLDER,
                    confirmed = true,
                )

                val state = awaitTransferState(viewModel)

                assertEquals(TransferOldDataStatus.COMPLETED, state.status)
                assertTrue(state.message, state.message.contains("подключились"))
                val profile = f.dao.getUserProfile(USER_ID)!!
                assertEquals(TARGET_ID, profile.coupleId)
                assertEquals(Partner.ULYASHA.name, profile.role)
                assertEquals(TARGET_FOLDER, f.sessionStore.getSharedFolderPath())
                val target = f.dao.getCoupleSpace(TARGET_ID)!!
                assertEquals(PairMigrationState.COMPLETED, target.pairMigrationState)
                assertEquals(SOURCE_ID, target.pairMigrationSourceId)
                assertEquals(1, f.dao.countAllNotes(TARGET_ID))
                assertEquals(1, f.dao.countAllNotes(SOURCE_ID))
                assertEquals(sourceBefore, f.dao.getCoupleSpace(SOURCE_ID))
                assertEquals(sourceNoteBefore, f.dao.getAllNotesForMigration(SOURCE_ID).single())
            } finally {
                Dispatchers.resetMain()
            }
        }
    }

    @Test
    fun transferOldDataWithoutExplicitConfirmationDoesNothing() = runBlocking {
        val targetRemote = space(TARGET_ID).copy(legacyHugCount = 2L, hugCount = 2L)
        withFixture(
            diskFiles = mapOf("$TARGET_FOLDER/couple.json" to YandexDiskSyncEngine.serializeCoupleSnapshot(targetRemote)),
            diskFolders = setOf(TARGET_FOLDER),
        ) { f ->
            val source = space(SOURCE_ID).copy(legacyHugCount = 3L, hugCount = 3L)
            seedSource(f, source)
            f.dao.upsertNote(note("n1", SOURCE_ID))
            val sourceBefore = f.dao.getCoupleSpace(SOURCE_ID)!!
            val requestsBefore = f.disk.requests.size

            val viewModel = CoupleViewModel(f.repository, USER_ID, f.context)
            viewModel.startTransferOldData(
                SOURCE_ID,
                TARGET_ID,
                Partner.ULYASHA,
                SOURCE_FOLDER,
                confirmed = false,
            )

            val state = viewModel.transferOldDataState.value
            assertEquals(TransferOldDataStatus.ERROR, state.status)
            assertTrue(state.message, state.message.contains("подтвердите"))
            assertEquals(requestsBefore, f.disk.requests.size)
            assertNull(f.dao.getCoupleSpace(TARGET_ID))
            assertEquals(sourceBefore, f.dao.getCoupleSpace(SOURCE_ID))
            assertEquals(SOURCE_ID, f.dao.getUserProfile(USER_ID)?.coupleId)
            assertEquals(SOURCE_FOLDER, f.sessionStore.getSharedFolderPath())
            assertEquals(1, f.dao.countAllNotes(SOURCE_ID))
        }
    }

    @Test
    fun transferOldDataStopsOnMigrationFailureWithoutSwitchingProfileOrCallingJoin() = runBlocking {
        withFixture { f ->
            val source = space(SOURCE_ID).copy(legacyHugCount = 3L, hugCount = 3L)
            seedSource(f, source)
            f.dao.upsertNote(note("n1", SOURCE_ID))
            val sourceBefore = f.dao.getCoupleSpace(SOURCE_ID)!!

            Dispatchers.setMain(UnconfinedTestDispatcher())
            try {
                val viewModel = CoupleViewModel(f.repository, USER_ID, f.context)
                viewModel.startTransferOldData(
                    SOURCE_ID,
                    TARGET_ID,
                    Partner.ULYASHA,
                    SOURCE_FOLDER,
                    confirmed = true,
                )

                val state = awaitTransferState(viewModel)

                assertEquals(TransferOldDataStatus.ERROR, state.status)
                assertFalse(state.message, state.message.contains(SOURCE_ID))
                assertFalse(state.message, state.message.contains(TARGET_ID))
                assertFalse(state.message, state.message.contains("PREPARED"))
                assertFalse(state.message, state.message.contains("COMMITTED"))
                assertNull(f.dao.getCoupleSpace(TARGET_ID))
                assertEquals(sourceBefore, f.dao.getCoupleSpace(SOURCE_ID))
                assertEquals(SOURCE_ID, f.dao.getUserProfile(USER_ID)?.coupleId)
                assertEquals(SOURCE_FOLDER, f.sessionStore.getSharedFolderPath())
                assertEquals(1, f.dao.countAllNotes(SOURCE_ID))
            } finally {
                Dispatchers.resetMain()
            }
        }
    }

    @Test
    fun transferOldDataRetryAfterFailedJoinDoesNotDuplicateAndWorksAfterRestart() = runBlocking {
        val targetRemote = space(TARGET_ID).copy(
            legacyHugCount = 2L,
            hugCount = 2L,
            memberUidsCsv = "owner-target,partner-target",
        )
        val targetSnapshot = YandexDiskSyncEngine.serializeCoupleSnapshot(targetRemote)
        withFixture(
            diskFiles = mapOf("$TARGET_FOLDER/couple.json" to targetSnapshot),
            diskFolders = setOf(TARGET_FOLDER, "$TARGET_FOLDER/changes", "$TARGET_FOLDER/media"),
        ) { f ->
            val source = space(SOURCE_ID).copy(legacyHugCount = 3L, hugCount = 3L)
            seedSource(f, source)
            f.dao.upsertNote(note("n1", SOURCE_ID))
            val sourceBefore = f.dao.getCoupleSpace(SOURCE_ID)!!

            val migrated = f.repository.migrateCoupleSpace(SOURCE_ID, TARGET_ID)
            assertTrue(migrated.message, migrated.success)
            assertEquals(1, f.dao.countAllNotes(TARGET_ID))

            // Simulate that the app was closed after migration, before join could finish.
            f.disk.files.clear()
            f.disk.folders.clear()

            Dispatchers.setMain(UnconfinedTestDispatcher())
            try {
                val firstAttempt = CoupleViewModel(f.repository, USER_ID, f.context)
                firstAttempt.startTransferOldData(
                    SOURCE_ID,
                    TARGET_ID,
                    Partner.ULYASHA,
                    SOURCE_FOLDER,
                    confirmed = true,
                )
                val failed = awaitTransferState(firstAttempt)

                assertEquals(TransferOldDataStatus.ERROR, failed.status)
                assertTrue(failed.message, failed.message.contains("Не удалось подключиться"))
                assertEquals(SOURCE_ID, f.dao.getUserProfile(USER_ID)?.coupleId)
                assertEquals(SOURCE_FOLDER, f.sessionStore.getSharedFolderPath())
                assertEquals(1, f.dao.countAllNotes(TARGET_ID))
                assertEquals(sourceBefore, f.dao.getCoupleSpace(SOURCE_ID))

                // Simulate a fresh app process after the target folder becomes available again.
                f.disk.files["$TARGET_FOLDER/couple.json"] = targetSnapshot
                f.disk.folders.add(TARGET_FOLDER)
                val retryAfterRestart = CoupleViewModel(f.repository, USER_ID, f.context)
                retryAfterRestart.startTransferOldData(
                    SOURCE_ID,
                    TARGET_ID,
                    Partner.ULYASHA,
                    SOURCE_FOLDER,
                    confirmed = true,
                )
                val retried = awaitTransferState(retryAfterRestart)

                assertEquals(TransferOldDataStatus.COMPLETED, retried.status)
                assertEquals(TARGET_ID, f.dao.getUserProfile(USER_ID)?.coupleId)
                assertEquals(TARGET_FOLDER, f.sessionStore.getSharedFolderPath())
                assertEquals(1, f.dao.countAllNotes(TARGET_ID))
                assertEquals(1, f.dao.countAllNotes(SOURCE_ID))
                assertEquals(sourceBefore, f.dao.getCoupleSpace(SOURCE_ID))
            } finally {
                Dispatchers.resetMain()
            }
        }
    }

    @Test
    fun createNewPairWhenCurrentSpaceExistsEmitsErrorAndKeepsProfile() = runBlocking {
        withFixture { f ->
            seedSource(f, space(SOURCE_ID))
            val profileBefore = f.dao.getUserProfile(USER_ID)

            Dispatchers.setMain(UnconfinedTestDispatcher())
            try {
                val viewModel = CoupleViewModel(f.repository, USER_ID, f.context)
                val toastMessages = mutableListOf<String>()
                val screenStateJob = launch(start = CoroutineStart.UNDISPATCHED) {
                    viewModel.screenState.collect { }
                }
                val toastJob = launch(start = CoroutineStart.UNDISPATCHED) {
                    viewModel.toastEvents.collect { toastMessages += it }
                }
                withTimeout(3_000) {
                    while (viewModel.screenState.value !is CoupleScreenState.Ready) delay(10)
                }

                viewModel.createCoupleSpace(Partner.ULYASHA, SOURCE_FOLDER)

                withTimeout(3_000) {
                    while (toastMessages.isEmpty()) delay(10)
                }
                assertEquals(profileBefore, f.dao.getUserProfile(USER_ID))
                assertTrue(
                    toastMessages.last(),
                    toastMessages.last().contains("уже есть пара"),
                )
                screenStateJob.cancel()
                toastJob.cancel()
            } finally {
                Dispatchers.resetMain()
            }
        }
    }

    private suspend fun awaitTransferState(viewModel: CoupleViewModel): TransferOldDataUiState {
        var state = viewModel.transferOldDataState.value
        withTimeout(5_000) {
            while (state.isRunning || state.status == TransferOldDataStatus.IDLE) {
                delay(10)
                state = viewModel.transferOldDataState.value
            }
        }
        return state
    }

    private class Fixture(
        val context: Context,
        val db: OnlyForUsDatabase,
        val dao: OnlyForUsDao,
        val sessionStore: YandexSessionStore,
        val disk: FakeDisk,
        val repository: CoupleRepository,
    )

    private suspend fun withFixture(
        diskFiles: Map<String, String> = emptyMap(),
        diskFolders: Set<String> = emptySet(),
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
            val disk = FakeDisk(diskFiles, diskFolders)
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
                backgroundSyncEnqueuer = {},
            )
            block(Fixture(context, database, dao, sessionStore, disk, repository))
        } finally {
            database.close()
        }
    }

    private suspend fun seedSource(f: Fixture, source: CoupleSpaceEntity) {
        f.dao.upsertUserProfile(
            UserProfileEntity(
                userId = USER_ID,
                role = Partner.ULYASHA.name,
                coupleId = SOURCE_ID,
                displayName = Partner.ULYASHA.displayName,
                createdAt = 1L,
                updatedAt = 1L,
            ),
        )
        f.dao.upsertCoupleSpace(source)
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

    private fun memory(
        id: String,
        coupleId: String,
        photoRemoteName: String? = null,
        localPhotoPath: String? = null,
    ) = MemoryEntity(
        id = id,
        coupleId = coupleId,
        authorUid = "u2",
        author = "Ульяша",
        memberUidsCsv = "u1,u2",
        title = "Воспоминание $id",
        story = "История",
        epochDay = 20_000L,
        photoRemoteName = photoRemoteName,
        localPhotoPath = localPhotoPath,
        revision = 1L,
        createdAt = 10L,
        updatedAt = 20L,
    )

    private class FakeDisk(
        initialFiles: Map<String, String> = emptyMap(),
        initialFolders: Set<String> = emptySet(),
    ) {
        val requests = java.util.Collections.synchronizedList(mutableListOf<String>())
        val files = ConcurrentHashMap<String, String>().apply { putAll(initialFiles) }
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
        const val SOURCE_ID = "OLDSPACE"
        const val TARGET_ID = "MAINSPACE"
        const val OTHER_ID = "OTHERSPACE"
        const val SOURCE_FOLDER = "disk:/source-folder"
        const val TARGET_FOLDER = "disk:/onlyforuscloud"
        const val NEW_FOLDER = "disk:/new-pair-folder"
    }
}
