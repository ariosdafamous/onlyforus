package com.example.data.yandex

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.CoupleRepository
import com.example.data.GamePlatform
import com.example.data.GameStatus
import com.example.data.IdeaCategory
import com.example.data.NoteCategory
import com.example.data.NotePaperTint
import com.example.data.MoodType
import com.example.data.Partner
import com.example.data.WishlistPriority
import com.example.data.local.CoupleSpaceEntity
import com.example.data.local.OnlyForUsDao
import com.example.data.local.OnlyForUsDatabase
import com.example.data.local.PendingSyncOpEntity
import com.example.data.local.ProcessedEventEntity
import com.example.data.local.WishlistItemEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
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
import org.junit.Assert.assertNotNull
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
    fun legacyCoupleSnapshotDoesNotDoubleCountKnownPerPartnerHugs() = runBlocking {
        withFixture { context, dao, sessionStore ->
            val counters = com.example.data.HugCounterState.increment(
                "{}",
                Partner.LYOVA,
                "device-a",
            )
            dao.upsertCoupleSpace(
                couple().copy(
                    hugCountersJson = counters,
                    hugCount = 1L,
                    legacyHugCount = 0L,
                ),
            )
            // Exercise the public sync flow with a snapshot written by an older client.
            // The aggregate includes the known CRDT hug plus two historical hugs.
            val oldSnapshot = JSONObject()
                .put("id", COUPLE_ID)
                .put("hugCount", 3L)
                .toString()
            sessionStore.setSharedFolderPath(SHARED_ROOT)
            val remote = SharedFakeDiskApi(
                initialFiles = mapOf("$SHARED_ROOT/couple.json" to oldSnapshot.toByteArray()),
            )
            val syncResult = engine(context, dao, sessionStore, remote).syncCoupleSpace(COUPLE_ID)
            assertTrue("legacy snapshot sync failed: ${syncResult.exceptionOrNull()?.message}", syncResult.isSuccess)

            val merged = dao.getCoupleSpace(COUPLE_ID)!!
            assertEquals(2L, merged.legacyHugCount)
            assertEquals(1L, com.example.data.HugCounterState.count(merged.hugCountersJson, Partner.LYOVA))
            assertEquals(3L, merged.hugCount)
        }
    }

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
    fun failedPendingPhotoDoesNotBlockOtherUploadsOrPullingPartnerChanges() = runBlocking {
        withTwoRepositories { context, _, _, repositoryA, _, daoA, _, remote ->
            val missingPhoto = File(context.cacheDir, "missing-outbox-photo.jpg")
            daoA.enqueueOp(
                PendingSyncOpEntity(
                    opId = "pending-missing-photo",
                    coupleId = COUPLE_ID,
                    entityType = "MEMORY",
                    entityId = "memory-with-missing-photo",
                    opType = "CREATE",
                    payloadJson = """{"opId":"pending-missing-photo","entityType":"MEMORY","data":{"id":"memory-with-missing-photo"}}""",
                    photoLocalPath = missingPhoto.absolutePath,
                    photoRemoteName = "mem_missing.jpg",
                    createdAt = 10L,
                ),
            )
            daoA.enqueueOp(
                PendingSyncOpEntity(
                    opId = "pending-valid-note",
                    coupleId = COUPLE_ID,
                    entityType = "NOTE",
                    entityId = "note-valid",
                    opType = "CREATE",
                    payloadJson = """{"opId":"pending-valid-note","entityType":"NOTE","data":{"id":"note-valid"}}""",
                    createdAt = 20L,
                ),
            )
            val incoming = wishlistItem(
                id = "partner-change-during-outbox-error",
                authorUid = OWNER_B,
                title = "Изменение партнёра",
                revision = 1L,
                updatedAt = 500L,
            )
            remote.replaceFile(
                "$SHARED_ROOT/changes/partner-incoming.json",
                wishlistEvent(incoming.toDoc(), "partner-incoming").toByteArray(),
            )

            val result = repositoryA.syncNow(COUPLE_ID)

            assertTrue(result.isFailure)
            val remaining = daoA.getPendingOps(COUPLE_ID)
            assertEquals(listOf("pending-missing-photo"), remaining.map { it.opId })
            assertTrue(daoA.isEventProcessed("pending-valid-note"))
            assertTrue(remote.fileCount("$SHARED_ROOT/changes") >= 2)
            assertEquals("Изменение партнёра", daoA.getWishlistItemById(incoming.id)?.title)
            assertFalse(missingPhoto.exists())
        }
    }

    @Test
    fun malformedAndUnsupportedRemoteEventsRemainUnprocessedAndCanBeRetried() = runBlocking {
        withTwoRepositories { _, _, _, repositoryA, _, daoA, _, remote ->
            remote.replaceFile(
                "$SHARED_ROOT/changes/000_malformed.json",
                "{".toByteArray(),
            )
            remote.replaceFile(
                "$SHARED_ROOT/changes/001_missing_data.json",
                """{"opId":"missing-data","entityType":"WISHLIST"}""".toByteArray(),
            )
            remote.replaceFile(
                "$SHARED_ROOT/changes/002_unknown_type.json",
                """{"opId":"unknown-type","entityType":"FUTURE_ENTITY","data":{}}""".toByteArray(),
            )

            assertSyncSuccess("malformed remote events are skipped safely", repositoryA.syncNow(COUPLE_ID))
            assertFalse(daoA.isEventProcessed("000_malformed"))
            assertFalse(daoA.isEventProcessed("missing-data"))
            assertFalse(daoA.isEventProcessed("001_missing_data"))
            assertFalse(daoA.isEventProcessed("unknown-type"))
            assertFalse(daoA.isEventProcessed("002_unknown_type"))

            val recovered = wishlistItem(
                id = "recovered-after-corrupt-event",
                authorUid = OWNER_B,
                title = "Восстановленное событие",
                revision = 1L,
                updatedAt = 500L,
            )
            remote.replaceFile(
                "$SHARED_ROOT/changes/000_malformed.json",
                wishlistEvent(recovered.toDoc(), "recovered-event").toByteArray(),
            )

            assertSyncSuccess("repaired event is applied on retry", repositoryA.syncNow(COUPLE_ID))
            assertEquals("Восстановленное событие", daoA.getWishlistItemById(recovered.id)?.title)
            assertTrue(daoA.isEventProcessed("recovered-event"))
            assertFalse(daoA.isEventProcessed("000_malformed"))
            assertFalse(daoA.isEventProcessed("001_missing_data"))
            assertFalse(daoA.isEventProcessed("002_unknown_type"))
        }
    }

    @Test
    fun alreadyProcessedRemoteEvent_usesPayloadOpIdInsteadOfFileName() = runBlocking {
        withTwoRepositories { _, _, _, repositoryA, _, daoA, _, remote ->
            val original = wishlistItem(
                id = "processed-event-item",
                authorUid = OWNER_B,
                title = "Исходное значение",
                revision = 1L,
                updatedAt = 100L,
            )
            daoA.upsertWishlistItem(original)
            daoA.markEventProcessed(ProcessedEventEntity("already-applied-op", 100L))

            val replayed = original.copy(
                title = "Не должно примениться повторно",
                revision = 2L,
                updatedAt = 200L,
            )
            remote.replaceFile(
                "$SHARED_ROOT/changes/000_different-file-key.json",
                wishlistEvent(replayed.toDoc(), "already-applied-op").toByteArray(),
            )

            assertSyncSuccess("already processed event is skipped", repositoryA.syncNow(COUPLE_ID))
            assertEquals("Исходное значение", daoA.getWishlistItemById(original.id)?.title)
        }
    }

    @Test
    fun coupleProfileMoodAndHug_syncBetweenTwoIndependentRoomDatabases() = runBlocking {
        withTwoRepositories { _, _, _, repositoryA, repositoryB, _, daoB, _ ->
            assertSyncSuccess(
                "A updates shared avatar",
                repositoryA.setPartnerAvatar(COUPLE_ID, Partner.LYOVA, "cat"),
            )
            assertSyncSuccess(
                "A updates shared mood",
                repositoryA.updateMood(COUPLE_ID, Partner.LYOVA, MoodType.HAPPY, "Сегодня хороший день"),
            )
            assertSyncSuccess("A publishes profile and mood", repositoryA.syncNow(COUPLE_ID))
            assertSyncSuccess("B receives profile and mood", repositoryB.syncNow(COUPLE_ID))

            val afterProfile = daoB.getCoupleSpace(COUPLE_ID)
            assertEquals("cat", afterProfile?.lyovaAvatarKey)
            assertEquals(MoodType.HAPPY.name, afterProfile?.lyovaMood)
            assertEquals("Сегодня хороший день", afterProfile?.lyovaStatus)

            assertSyncSuccess("A sends hug", repositoryA.sendHug(COUPLE_ID, Partner.LYOVA))
            assertSyncSuccess("A publishes hug event", repositoryA.syncNow(COUPLE_ID))
            assertSyncSuccess("B receives hug event", repositoryB.syncNow(COUPLE_ID))
            assertEquals(1L, daoB.getCoupleSpace(COUPLE_ID)?.hugCount)
            assertEquals(1L, com.example.data.HugCounterState.count(
                daoB.getCoupleSpace(COUPLE_ID)?.hugCountersJson ?: "{}",
                Partner.LYOVA,
            ))
            assertEquals(0L, com.example.data.HugCounterState.count(
                daoB.getCoupleSpace(COUPLE_ID)?.hugCountersJson ?: "{}",
                Partner.ULYASHA,
            ))
            assertEquals(Partner.LYOVA.name, daoB.getCoupleSpace(COUPLE_ID)?.lastHugBy)

            assertSyncSuccess("B replays hug without double counting", repositoryB.syncNow(COUPLE_ID))
            assertEquals(1L, daoB.getCoupleSpace(COUPLE_ID)?.hugCount)

            assertSyncSuccess("B sends hug back", repositoryB.sendHug(COUPLE_ID, Partner.ULYASHA))
            assertSyncSuccess("B publishes own hug", repositoryB.syncNow(COUPLE_ID))
            assertSyncSuccess("A receives hug back", repositoryA.syncNow(COUPLE_ID))
            val finalState = daoB.getCoupleSpace(COUPLE_ID)
            assertEquals(1L, com.example.data.HugCounterState.count(finalState?.hugCountersJson ?: "{}", Partner.LYOVA))
            assertEquals(1L, com.example.data.HugCounterState.count(finalState?.hugCountersJson ?: "{}", Partner.ULYASHA))
            assertEquals(2L, finalState?.hugCount)
            assertSyncSuccess("A replays both counters without duplication", repositoryA.syncNow(COUPLE_ID))
            assertEquals(2L, daoB.getCoupleSpace(COUPLE_ID)?.hugCount)
        }
    }

    @Test
    fun legacyHugEventWithOlderTimestampIsCountedOnce() = runBlocking {
        withTwoRepositories { _, _, _, repositoryA, _, daoA, _, remote ->
            val snapshot = couple().copy(
                hugCount = 2L,
                legacyHugCount = 2L,
                lastHugAt = 500L,
            )
            remote.replaceFile(
                "$SHARED_ROOT/couple.json",
                YandexDiskSyncEngine.serializeCoupleSnapshot(snapshot).toByteArray(),
            )
            // Two older events are already represented by the snapshot. The third
            // event has a skewed timestamp but is present in the append-only journal.
            listOf("hug_legacy-old-1", "hug_legacy-old-2", "hug_legacy-clock-skew").forEachIndexed { index, opId ->
                val event = JSONObject()
                    .put("opId", opId)
                    .put("entityType", YandexDiskSyncEngine.ENTITY_HUG)
                    .put(
                        "data",
                        JSONObject()
                            .put("sender", Partner.ULYASHA.name)
                            .put("lastHugAt", if (index == 2) 400L else 450L + index),
                    )
                remote.replaceFile(
                    "$SHARED_ROOT/changes/$opId.json",
                    event.toString().toByteArray(),
                )
            }

            assertSyncSuccess("legacy event with older timestamp is still counted", repositoryA.syncNow(COUPLE_ID))
            assertEquals(3L, daoA.getCoupleSpace(COUPLE_ID)?.legacyHugCount)
            assertEquals(3L, daoA.getCoupleSpace(COUPLE_ID)?.hugCount)
            assertTrue(daoA.isEventProcessed("hug_legacy-clock-skew"))

            assertSyncSuccess("replayed legacy event is not counted twice", repositoryA.syncNow(COUPLE_ID))
            assertEquals(3L, daoA.getCoupleSpace(COUPLE_ID)?.legacyHugCount)
            assertEquals(3L, daoA.getCoupleSpace(COUPLE_ID)?.hugCount)
        }
    }

    @Test
    fun oldClientSnapshotKeepsLegacyHugsSeparateFromLocalNewHugs() = runBlocking {
        withTwoRepositories { _, _, _, repositoryA, _, daoA, _, remote ->
            val localCounters = com.example.data.HugCounterState.increment(
                "{}",
                Partner.LYOVA,
                "new-client-device",
            )
            daoA.upsertCoupleSpace(
                couple().copy(
                    hugCountersJson = localCounters,
                    legacyHugCount = 0L,
                    hugCount = 1L,
                ),
            )
            // A 1.0.8 client cannot see the new CRDT hug. Its aggregate of five
            // therefore represents five legacy hugs, not four.
            val oldSnapshot = JSONObject()
                .put("id", COUPLE_ID)
                .put("hugCount", 5L)
                .toString()
            remote.replaceFile("$SHARED_ROOT/couple.json", oldSnapshot.toByteArray())
            repeat(5) { index ->
                val opId = "hug_old-client-baseline-$index"
                val event = JSONObject()
                    .put("opId", opId)
                    .put("entityType", YandexDiskSyncEngine.ENTITY_HUG)
                    .put(
                        "data",
                        JSONObject()
                            .put("sender", Partner.ULYASHA.name)
                            .put("lastHugAt", 100L + index),
                    )
                remote.replaceFile(
                    "$SHARED_ROOT/changes/$opId.json",
                    event.toString().toByteArray(),
                )
            }

            assertSyncSuccess("old client snapshot preserves legacy baseline", repositoryA.syncNow(COUPLE_ID))
            val state = daoA.getCoupleSpace(COUPLE_ID)!!
            assertEquals(5L, state.legacyHugCount)
            assertEquals(1L, com.example.data.HugCounterState.count(state.hugCountersJson, Partner.LYOVA))
            assertEquals(6L, state.hugCount)
        }
    }

    @Test
    fun memoryPhotoReplacementClearsStaleLocalPathAndDownloadsNewPhoto() = runBlocking {
        withTwoRepositories { _, _, _, repositoryA, _, daoA, _, remote ->
            val oldPhoto = File(ApplicationProvider.getApplicationContext<Context>().filesDir, "old-memory-photo.jpg")
                .apply { writeBytes(byteArrayOf(1, 1, 1)) }
            val localMemory = com.example.data.local.MemoryEntity(
                id = "memory-photo-replacement",
                coupleId = COUPLE_ID,
                authorUid = OWNER_A,
                author = "Лёва",
                memberUidsCsv = "$OWNER_A,$OWNER_B",
                title = "Фото",
                story = "Старое фото",
                epochDay = 20000L,
                photoRemoteName = "mem_old.jpg",
                localPhotoPath = oldPhoto.absolutePath,
                revision = 1L,
                createdAt = 100L,
                updatedAt = 100L,
            )
            daoA.upsertMemory(localMemory)
            val newPhotoBytes = byteArrayOf(9, 8, 7, 6)
            remote.replaceFile("$SHARED_ROOT/media/mem_new.jpg", newPhotoBytes)
            val memoryData = JSONObject()
                .put("id", localMemory.id)
                .put("authorUid", OWNER_B)
                .put("author", "Уляша")
                .put("memberUids", org.json.JSONArray().put(OWNER_A).put(OWNER_B))
                .put("title", "Фото")
                .put("story", "Новое фото")
                .put("epochDay", 20000L)
                .put("photoRemoteName", "mem_new.jpg")
                .put("revision", 2L)
                .put("createdAt", 100L)
                .put("updatedAt", 200L)
            val event = JSONObject()
                .put("opId", "memory-photo-replacement-event")
                .put("entityType", YandexDiskSyncEngine.ENTITY_MEMORY)
                .put("data", memoryData)
            remote.replaceFile(
                "$SHARED_ROOT/changes/memory-photo-replacement.json",
                event.toString().toByteArray(),
            )

            assertSyncSuccess("memory photo replacement is applied", repositoryA.syncNow(COUPLE_ID))
            val updated = daoA.getMemoryById(localMemory.id)!!
            assertEquals("mem_new.jpg", updated.photoRemoteName)
            assertTrue(updated.localPhotoPath != oldPhoto.absolutePath)
            assertTrue(File(updated.localPhotoPath!!).isFile)
            assertEquals(newPhotoBytes.toList(), File(updated.localPhotoPath!!).readBytes().toList())
        }
    }

    @Test
    fun cleanInstallDoesNotAddLegacyJournalEventsOnTopOfSnapshot() = runBlocking {
        withTwoRepositories { _, _, _, repositoryA, _, daoA, _, remote ->
            val snapshot = couple().copy(hugCount = 10L, legacyHugCount = 10L)
            remote.replaceFile(
                "$SHARED_ROOT/couple.json",
                YandexDiskSyncEngine.serializeCoupleSnapshot(snapshot).toByteArray(),
            )
            repeat(10) { index ->
                val opId = "hug_legacy-history-$index"
                val event = JSONObject()
                    .put("opId", opId)
                    .put("entityType", YandexDiskSyncEngine.ENTITY_HUG)
                    .put("data", JSONObject().put("sender", Partner.LYOVA.name).put("lastHugAt", 100L + index))
                remote.replaceFile(
                    "$SHARED_ROOT/changes/$opId.json",
                    event.toString().toByteArray(),
                )
            }

            assertSyncSuccess("clean install pulls existing legacy journal", repositoryA.syncNow(COUPLE_ID))
            val state = daoA.getCoupleSpace(COUPLE_ID)!!
            assertEquals(10L, state.legacyHugCount)
            assertEquals(10L, state.hugCount)
        }
    }

    @Test
    fun oldClientSnapshotAndLegacyJournalAreReconciledWithoutAddition() = runBlocking {
        withTwoRepositories { _, _, _, repositoryA, _, daoA, _, remote ->
            // A 1.0.8 snapshot has only hugCount. Its journal contains the same
            // eleven events, including the latest hug from the old client.
            val oldSnapshot = JSONObject()
                .put("id", COUPLE_ID)
                .put("hugCount", 11L)
                .toString()
            remote.replaceFile("$SHARED_ROOT/couple.json", oldSnapshot.toByteArray())
            repeat(11) { index ->
                val opId = "hug_old-client-$index"
                val event = JSONObject()
                    .put("opId", opId)
                    .put("entityType", YandexDiskSyncEngine.ENTITY_HUG)
                    .put("data", JSONObject().put("sender", Partner.ULYASHA.name).put("lastHugAt", 200L + index))
                remote.replaceFile(
                    "$SHARED_ROOT/changes/$opId.json",
                    event.toString().toByteArray(),
                )
            }

            assertSyncSuccess("mixed-version sync reconciles old snapshot and events", repositoryA.syncNow(COUPLE_ID))
            val state = daoA.getCoupleSpace(COUPLE_ID)!!
            assertEquals(11L, state.legacyHugCount)
            assertEquals(11L, state.hugCount)
        }
    }

    @Test
    fun concurrentHugsFromBothPartners_areMergedWithoutLossOrDoubleCount() = runBlocking {
        withTwoRepositories { _, _, _, repositoryA, repositoryB, _, daoB, _ ->
            val sends = listOf(
                async(Dispatchers.IO) { repositoryA.sendHug(COUPLE_ID, Partner.LYOVA) },
                async(Dispatchers.IO) { repositoryB.sendHug(COUPLE_ID, Partner.ULYASHA) },
            ).awaitAll()
            assertTrue(sends.all { it.isSuccess })

            assertSyncSuccess("A uploads its concurrent hug", repositoryA.syncNow(COUPLE_ID))
            assertSyncSuccess("B merges both concurrent hugs", repositoryB.syncNow(COUPLE_ID))
            assertSyncSuccess("A receives B's counter", repositoryA.syncNow(COUPLE_ID))

            val state = daoB.getCoupleSpace(COUPLE_ID)
            val counters = state?.hugCountersJson ?: "{}"
            assertEquals(1L, com.example.data.HugCounterState.count(counters, Partner.LYOVA))
            assertEquals(1L, com.example.data.HugCounterState.count(counters, Partner.ULYASHA))
            assertEquals(2L, state?.hugCount)

            assertSyncSuccess("replay keeps both counters stable", repositoryB.syncNow(COUPLE_ID))
            val replayed = daoB.getCoupleSpace(COUPLE_ID)
            assertEquals(1L, com.example.data.HugCounterState.count(replayed?.hugCountersJson ?: "{}", Partner.LYOVA))
            assertEquals(1L, com.example.data.HugCounterState.count(replayed?.hugCountersJson ?: "{}", Partner.ULYASHA))
            assertEquals(2L, replayed?.hugCount)
        }
    }

    @Test
    fun homePhotoDeletionWinsOverActiveSnapshotWithSameVersion() = runBlocking {
        withTwoRepositories { _, _, _, repositoryA, _, daoA, _, remote ->
            daoA.upsertCoupleSpace(
                couple().copy(
                    homePhotoRemoteName = "home_old.jpg",
                    homePhotoLocalPath = "/tmp/home_old.jpg",
                    homePhotoRevision = 2L,
                    homePhotoAuthorUid = OWNER_A,
                    homePhotoDeletedAt = null,
                ),
            )
            val remoteSnapshot = couple().copy(
                homePhotoRemoteName = null,
                homePhotoRevision = 2L,
                homePhotoAuthorUid = OWNER_A,
                homePhotoDeletedAt = 300L,
            )
            remote.replaceFile(
                "$SHARED_ROOT/couple.json",
                YandexDiskSyncEngine.serializeCoupleSnapshot(remoteSnapshot).toByteArray(),
            )

            assertSyncSuccess("home photo tombstone wins", repositoryA.syncNow(COUPLE_ID))
            val state = daoA.getCoupleSpace(COUPLE_ID)
            assertEquals(null, state?.homePhotoRemoteName)
            assertEquals(300L, state?.homePhotoDeletedAt)
            assertEquals(null, state?.homePhotoLocalPath)
        }
    }

    @Test
    fun coupleSnapshotEqualTimestampUsesDeterministicFieldTieBreak() = runBlocking {
        withTwoRepositories { _, _, _, repositoryA, repositoryB, daoA, daoB, remote ->
            daoA.upsertCoupleSpace(
                couple().copy(
                    lyovaStatus = "Z локальная правка",
                    lyovaMoodUpdatedAt = 100L,
                ),
            )
            daoB.upsertCoupleSpace(
                couple().copy(
                    lyovaStatus = "A локальная правка",
                    lyovaMoodUpdatedAt = 100L,
                ),
            )
            val remoteSnapshot = couple().copy(
                lyovaStatus = "M удалённая правка",
                lyovaMoodUpdatedAt = 100L,
            )
            remote.replaceFile(
                "$SHARED_ROOT/couple.json",
                YandexDiskSyncEngine.serializeCoupleSnapshot(remoteSnapshot).toByteArray(),
            )

            assertSyncSuccess("device A resolves equal timestamp", repositoryA.syncNow(COUPLE_ID))
            assertSyncSuccess("device B resolves equal timestamp", repositoryB.syncNow(COUPLE_ID))
            assertEquals(
                daoA.getCoupleSpace(COUPLE_ID)?.lyovaStatus,
                daoB.getCoupleSpace(COUPLE_ID)?.lyovaStatus,
            )
            assertEquals("Z локальная правка", daoA.getCoupleSpace(COUPLE_ID)?.lyovaStatus)
        }
    }

    @Test
    fun noteDeletionWinsEvenWhenItsDeviceClockIsBehind() = runBlocking {
        withTwoRepositories { _, _, _, repositoryA, _, daoA, _, remote ->
            val local = com.example.data.local.LoveNoteEntity(
                id = "clock-skew-delete-note",
                coupleId = COUPLE_ID,
                authorUid = OWNER_A,
                author = "Лёва",
                memberUidsCsv = "$OWNER_A,$OWNER_B",
                title = "Записка",
                body = "Активная запись",
                category = "LOVE",
                paperTint = "PINK",
                favorite = false,
                revision = 2L,
                createdAt = 100L,
                updatedAt = 900L,
            )
            daoA.upsertNote(local)
            val deleted = JSONObject()
                .put("id", local.id)
                .put("authorUid", OWNER_B)
                .put("author", "Уляша")
                .put("memberUids", org.json.JSONArray().put(OWNER_A).put(OWNER_B))
                .put("title", local.title)
                .put("body", local.body)
                .put("category", local.category)
                .put("paperTint", local.paperTint)
                .put("favorite", false)
                .put("revision", 3L)
                .put("createdAt", 100L)
                .put("updatedAt", 100L)
                .put("deletedAt", 100L)
            val event = JSONObject()
                .put("opId", "clock-skew-delete-event")
                .put("entityType", YandexDiskSyncEngine.ENTITY_NOTE)
                .put("data", deleted)
            remote.replaceFile(
                "$SHARED_ROOT/changes/clock-skew-delete.json",
                event.toString().toByteArray(),
            )

            assertSyncSuccess("tombstone wins over newer active timestamp", repositoryA.syncNow(COUPLE_ID))
            assertEquals(100L, daoA.getNoteById(local.id)?.deletedAt)
        }
    }

    @Test
    fun higherRevisionWinsWhenRemoteDeviceClockIsBehind() = runBlocking {
        withTwoRepositories { _, _, _, repositoryA, _, daoA, _, remote ->
            val local = com.example.data.local.LoveNoteEntity(
                id = "clock-skew-revision-note",
                coupleId = COUPLE_ID,
                authorUid = OWNER_A,
                author = "Лёва",
                memberUidsCsv = "$OWNER_A,$OWNER_B",
                title = "Старая версия",
                body = "Текст",
                category = "LOVE",
                paperTint = "PINK",
                favorite = false,
                revision = 2L,
                createdAt = 100L,
                updatedAt = 900L,
            )
            daoA.upsertNote(local)
            val remoteData = JSONObject()
                .put("id", local.id)
                .put("authorUid", OWNER_B)
                .put("author", "Уляша")
                .put("memberUids", org.json.JSONArray().put(OWNER_A).put(OWNER_B))
                .put("title", "Более новая версия")
                .put("body", "Текст")
                .put("category", "LOVE")
                .put("paperTint", "PINK")
                .put("favorite", false)
                .put("revision", 3L)
                .put("createdAt", 100L)
                .put("updatedAt", 100L)
            val event = JSONObject()
                .put("opId", "clock-skew-revision-event")
                .put("entityType", YandexDiskSyncEngine.ENTITY_NOTE)
                .put("data", remoteData)
            remote.replaceFile(
                "$SHARED_ROOT/changes/clock-skew-revision.json",
                event.toString().toByteArray(),
            )

            assertSyncSuccess("higher logical revision wins over device clock", repositoryA.syncNow(COUPLE_ID))
            val updated = daoA.getNoteById(local.id)
            assertEquals("Более новая версия", updated?.title)
            assertEquals(3L, updated?.revision)
        }
    }

    @Test
    fun simultaneousSameAuthorEditsConvergeAcrossTwoDevices() = runBlocking {
        withTwoRepositories { _, _, _, repositoryA, repositoryB, daoA, daoB, remote ->
            val base = com.example.data.local.LoveNoteEntity(
                id = "same-author-concurrent-note",
                coupleId = COUPLE_ID,
                authorUid = OWNER_A,
                author = "Лёва",
                memberUidsCsv = "$OWNER_A,$OWNER_B",
                title = "Исходная",
                body = "Исходный текст",
                category = "LOVE",
                paperTint = "PINK",
                favorite = false,
                revision = 1L,
                createdAt = 100L,
                updatedAt = 100L,
            )
            val editA = base.copy(title = "Правка устройства A", revision = 2L, updatedAt = 200L)
            val editB = base.copy(body = "Правка устройства B", revision = 2L, updatedAt = 200L)
            daoA.upsertNote(editA)
            daoB.upsertNote(editB)
            daoA.markEventProcessed(com.example.data.local.ProcessedEventEntity("same-author-event-a", 200L))
            daoB.markEventProcessed(com.example.data.local.ProcessedEventEntity("same-author-event-b", 200L))

            fun noteEvent(note: com.example.data.local.LoveNoteEntity, opId: String): String {
                val data = JSONObject()
                    .put("id", note.id)
                    .put("authorUid", note.authorUid)
                    .put("author", note.author)
                    .put("memberUids", org.json.JSONArray().put(OWNER_A).put(OWNER_B))
                    .put("title", note.title)
                    .put("body", note.body)
                    .put("category", note.category)
                    .put("paperTint", note.paperTint)
                    .put("favorite", note.favorite)
                    .put("revision", note.revision)
                    .put("createdAt", note.createdAt)
                    .put("updatedAt", note.updatedAt)
                return JSONObject()
                    .put("opId", opId)
                    .put("entityType", YandexDiskSyncEngine.ENTITY_NOTE)
                    .put("data", data)
                    .toString()
            }

            remote.replaceFile(
                "$SHARED_ROOT/changes/same-author-a.json",
                noteEvent(editA, "same-author-event-a").toByteArray(),
            )
            remote.replaceFile(
                "$SHARED_ROOT/changes/same-author-b.json",
                noteEvent(editB, "same-author-event-b").toByteArray(),
            )

            assertSyncSuccess("device A resolves same-author conflict", repositoryA.syncNow(COUPLE_ID))
            assertSyncSuccess("device B resolves same-author conflict", repositoryB.syncNow(COUPLE_ID))
            val finalA = daoA.getNoteById(base.id)
            val finalB = daoB.getNoteById(base.id)
            assertEquals(finalA?.toDoc(), finalB?.toDoc())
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

    @Test
    fun coupleRepositories_syncWishlistBothWaysWithAllFieldsAndNoResurrection() = runBlocking {
        withTwoRepositories { _, _, _, repositoryA, repositoryB, daoA, daoB, remote ->
            assertSyncSuccess(
                "initial A sync",
                repositoryA.syncNow(COUPLE_ID),
            )
            assertSyncSuccess(
                "initial B sync",
                repositoryB.syncNow(COUPLE_ID),
            )

            assertTrue(
                repositoryA.addWishlistItem(
                    coupleId = COUPLE_ID,
                    memberUids = listOf(OWNER_A, OWNER_B),
                    owner = Partner.LYOVA,
                    title = "Книга",
                    notes = "Первоначальные заметки",
                    link = "https://example.com/book",
                    priceHint = "до 2000",
                    priority = WishlistPriority.NORMAL,
                ).isSuccess,
            )
            val createdOnA = repositoryA.observeWishlistItems(COUPLE_ID).first().single()
            assertSyncSuccess("A publishes wishlist create", repositoryA.syncNow(COUPLE_ID))
            assertSyncSuccess("B receives wishlist create", repositoryB.syncNow(COUPLE_ID))
            val receivedOnB = repositoryB.observeWishlistItems(COUPLE_ID).first().single()
            assertEquals(createdOnA.id, receivedOnB.id)
            assertEquals("Книга", receivedOnB.title)
            assertEquals("Первоначальные заметки", receivedOnB.notes)
            assertEquals("https://example.com/book", receivedOnB.link)
            assertEquals("до 2000", receivedOnB.priceHint)
            assertEquals(WishlistPriority.NORMAL.name, receivedOnB.priority)
            assertEquals(Partner.LYOVA.name, receivedOnB.ownerPartner)

            val editedByB = receivedOnB.copy(
                ownerPartner = Partner.ULYASHA.name,
                memberUids = listOf(OWNER_A, OWNER_B),
                title = "Книга для двоих",
                notes = "Обновлённые заметки",
                link = "https://example.com/book-new",
                priceHint = "до 3000",
                priority = WishlistPriority.DREAM.name,
            )
            assertTrue(repositoryB.updateWishlistItem(COUPLE_ID, editedByB).isSuccess)
            assertSyncSuccess("B publishes all wishlist field edits", repositoryB.syncNow(COUPLE_ID))
            assertSyncSuccess("A receives all wishlist field edits", repositoryA.syncNow(COUPLE_ID))
            val editedOnA = repositoryA.observeWishlistItems(COUPLE_ID).first().single()
            assertEquals(Partner.ULYASHA.name, editedOnA.ownerPartner)
            assertEquals("Книга для двоих", editedOnA.title)
            assertEquals("Обновлённые заметки", editedOnA.notes)
            assertEquals("https://example.com/book-new", editedOnA.link)
            assertEquals("до 3000", editedOnA.priceHint)
            assertEquals(WishlistPriority.DREAM.name, editedOnA.priority)

            assertTrue(repositoryA.toggleWishlistPurchased(COUPLE_ID, editedOnA).isSuccess)
            assertSyncSuccess("A publishes purchase state", repositoryA.syncNow(COUPLE_ID))
            assertSyncSuccess("B receives purchase state", repositoryB.syncNow(COUPLE_ID))
            assertTrue(repositoryB.observeWishlistItems(COUPLE_ID).first().single().purchased)

            assertTrue(
                repositoryB.addWishlistItem(
                    coupleId = COUPLE_ID,
                    memberUids = listOf(OWNER_A, OWNER_B),
                    owner = Partner.ULYASHA,
                    title = "Настольная игра",
                    notes = "Добавлено со второго устройства",
                    link = "",
                    priceHint = "",
                    priority = WishlistPriority.HIGH,
                ).isSuccess,
            )
            val createdOnB = repositoryB.observeWishlistItems(COUPLE_ID).first()
                .single { it.title == "Настольная игра" }
            assertSyncSuccess("B publishes second wishlist create", repositoryB.syncNow(COUPLE_ID))
            assertSyncSuccess("A receives second wishlist create", repositoryA.syncNow(COUPLE_ID))
            assertTrue(repositoryA.observeWishlistItems(COUPLE_ID).first().any { it.id == createdOnB.id })

            assertTrue(repositoryA.deleteWishlistItem(COUPLE_ID, createdOnA.id).isSuccess)
            assertSyncSuccess("A publishes wishlist tombstone", repositoryA.syncNow(COUPLE_ID))
            assertSyncSuccess("B receives wishlist tombstone", repositoryB.syncNow(COUPLE_ID))
            assertFalse(repositoryB.observeWishlistItems(COUPLE_ID).first().any { it.id == createdOnA.id })
            assertTrue((daoB.getWishlistItemById(createdOnA.id)?.deletedAt ?: 0L) > 0L)

            remote.replaceFile(
                "$SHARED_ROOT/changes/000_stale_wishlist.json",
                wishlistEvent(createdOnA, "stale-wishlist-replay").toByteArray(),
            )
            assertSyncSuccess("B replays after delete", repositoryB.syncNow(COUPLE_ID))
            assertSyncSuccess("A replays after delete", repositoryA.syncNow(COUPLE_ID))
            assertFalse(repositoryA.observeWishlistItems(COUPLE_ID).first().any { it.id == createdOnA.id })
            assertFalse(repositoryB.observeWishlistItems(COUPLE_ID).first().any { it.id == createdOnA.id })
            assertEquals(6, remote.fileCount("$SHARED_ROOT/changes"))
        }
    }

    @Test
    fun coupleRepositories_remoteWishlistDeletionWinsOverRepeatedOfflineEdits() = runBlocking {
        withTwoRepositories { _, _, _, repositoryA, repositoryB, daoA, daoB, remote ->
            assertTrue(
                repositoryA.addWishlistItem(
                    coupleId = COUPLE_ID,
                    memberUids = listOf(OWNER_A, OWNER_B),
                    owner = Partner.LYOVA,
                    title = "Удаляемое желание",
                    notes = "Старая версия",
                    link = "",
                    priceHint = "",
                    priority = WishlistPriority.NORMAL,
                ).isSuccess,
            )
            assertSyncSuccess("A publishes wishlist item", repositoryA.syncNow(COUPLE_ID))
            assertSyncSuccess("B receives wishlist item", repositoryB.syncNow(COUPLE_ID))
            val initialOnA = repositoryA.observeWishlistItems(COUPLE_ID).first().single()
            val initialOnB = repositoryB.observeWishlistItems(COUPLE_ID).first().single()

            assertTrue(repositoryA.deleteWishlistItem(COUPLE_ID, initialOnA.id).isSuccess)
            assertSyncSuccess("A publishes wishlist deletion", repositoryA.syncNow(COUPLE_ID))
            assertEquals(2L, daoA.getWishlistItemById(initialOnA.id)?.revision)
            assertFalse(repositoryA.observeWishlistItems(COUPLE_ID).first().any { it.id == initialOnA.id })

            assertTrue(
                repositoryB.updateWishlistItem(
                    COUPLE_ID,
                    initialOnB.copy(title = "Офлайн-правка 1", revision = 50L),
                ).isSuccess,
            )
            val firstOfflineEdit = repositoryB.observeWishlistItems(COUPLE_ID).first().single()
            assertTrue(
                repositoryB.updateWishlistItem(
                    COUPLE_ID,
                    firstOfflineEdit.copy(title = "Офлайн-правка 2", revision = 100L),
                ).isSuccess,
            )
            val latestOfflineEdit = repositoryB.observeWishlistItems(COUPLE_ID).first().single()
            assertEquals(3L, latestOfflineEdit.revision)
            assertEquals(2, daoB.getPendingOps(COUPLE_ID).size)

            remote.failApiRequests = true
            assertTrue(repositoryB.syncNow(COUPLE_ID).isFailure)
            assertTrue(repositoryB.syncNow(COUPLE_ID).isFailure)
            assertEquals(2, daoB.getPendingOps(COUPLE_ID).size)
            assertEquals("Офлайн-правка 2", repositoryB.observeWishlistItems(COUPLE_ID).first().single().title)

            remote.failApiRequests = false
            assertSyncSuccess("B reconnects with stale offline edits", repositoryB.syncNow(COUPLE_ID))
            assertTrue(daoB.getPendingOps(COUPLE_ID).isEmpty())
            assertTrue(daoB.getWishlistItemById(initialOnB.id)?.deletedAt != null)
            assertFalse(repositoryB.observeWishlistItems(COUPLE_ID).first().any { it.id == initialOnB.id })

            assertSyncSuccess("A reconciles offline edit events", repositoryA.syncNow(COUPLE_ID))
            assertSyncSuccess("B repeats sync after deletion", repositoryB.syncNow(COUPLE_ID))
            assertTrue(daoA.getWishlistItemById(initialOnA.id)?.deletedAt != null)
            assertTrue(daoB.getWishlistItemById(initialOnB.id)?.deletedAt != null)
            assertFalse(repositoryA.observeWishlistItems(COUPLE_ID).first().any { it.id == initialOnA.id })
            assertFalse(repositoryB.observeWishlistItems(COUPLE_ID).first().any { it.id == initialOnB.id })
        }
    }

    @Test
    fun coupleRepository_rejectsWishlistChangesForAnotherCouple() = runBlocking {
        withTwoRepositories { _, _, _, repositoryA, _, daoA, _, _ ->
            val foreignCoupleId = "foreign-couple"
            daoA.upsertCoupleSpace(
                couple().copy(
                    id = foreignCoupleId,
                    ownerUid = "foreign-owner",
                    memberUidsCsv = "foreign-owner,foreign-partner",
                ),
            )
            val foreignItem = wishlistItem(
                id = "foreign-wishlist",
                authorUid = "foreign-owner",
                title = "Чужая запись",
                revision = 1L,
                updatedAt = 100L,
            ).copy(coupleId = foreignCoupleId, memberUidsCsv = "foreign-owner,foreign-partner")
            daoA.upsertWishlistItem(foreignItem)

            assertTrue(
                repositoryA.addWishlistItem(
                    coupleId = foreignCoupleId,
                    memberUids = listOf("foreign-owner", "foreign-partner"),
                    owner = Partner.LYOVA,
                    title = "Не должно добавиться",
                    notes = "",
                    link = "",
                    priceHint = "",
                    priority = WishlistPriority.NORMAL,
                ).isFailure,
            )
            assertTrue(repositoryA.updateWishlistItem(COUPLE_ID, foreignItem.toDoc()).isFailure)
            assertTrue(repositoryA.toggleWishlistPurchased(COUPLE_ID, foreignItem.toDoc()).isFailure)
            assertTrue(repositoryA.deleteWishlistItem(COUPLE_ID, foreignItem.id).isFailure)
            assertTrue(repositoryA.updateWishlistItem(foreignCoupleId, foreignItem.toDoc()).isFailure)
            assertTrue(repositoryA.toggleWishlistPurchased(foreignCoupleId, foreignItem.toDoc()).isFailure)
            assertTrue(repositoryA.deleteWishlistItem(foreignCoupleId, foreignItem.id).isFailure)

            assertEquals(foreignItem, daoA.getWishlistItemById(foreignItem.id))
            assertTrue(daoA.getPendingOps(foreignCoupleId).isEmpty())
            assertTrue(daoA.getPendingOps(COUPLE_ID).isEmpty())
        }
    }

    @Test
    fun coupleRepository_rejectsHomePhotoChangeForAnotherCouple() = runBlocking {
        withTwoRepositories { context, _, _, repositoryA, _, daoA, _, _ ->
            val foreignCoupleId = "foreign-couple"
            daoA.upsertCoupleSpace(
                couple().copy(
                    id = foreignCoupleId,
                    ownerUid = "foreign-owner",
                    memberUidsCsv = "foreign-owner,foreign-partner",
                ),
            )
            val foreignPhoto = File(context.cacheDir, "foreign-home.jpg").apply {
                writeBytes(byteArrayOf(1, 2, 3))
            }

            assertTrue(repositoryA.setHomePhoto(foreignCoupleId, Uri.fromFile(foreignPhoto)).isFailure)
            assertNull(daoA.getCoupleSpace(foreignCoupleId)?.homePhotoRemoteName)
            assertTrue(daoA.getPendingOps(foreignCoupleId).isEmpty())
        }
    }

    @Test
    fun coupleRepository_keepsWishlistOutboxAcrossUploadFailureAndRetriesAfterRecovery() = runBlocking {
        withTwoRepositories { _, _, _, repositoryA, repositoryB, daoA, _, remote ->
            assertTrue(
                repositoryA.addWishlistItem(
                    coupleId = COUPLE_ID,
                    memberUids = listOf(OWNER_A, OWNER_B),
                    owner = Partner.LYOVA,
                    title = "Ожидает сети",
                    notes = "Не потерять",
                    link = "",
                    priceHint = "",
                    priority = WishlistPriority.HIGH,
                ).isSuccess,
            )
            val item = repositoryA.observeWishlistItems(COUPLE_ID).first().single()
            remote.failApiRequests = true
            assertTrue(repositoryA.syncNow(COUPLE_ID).isFailure)
            assertEquals(item.id, daoA.getPendingOps(COUPLE_ID).single().entityId)
            assertEquals("Ожидает сети", repositoryA.observeWishlistItems(COUPLE_ID).first().single().title)

            remote.failApiRequests = false
            remote.failUploads = true

            assertTrue(repositoryA.syncNow(COUPLE_ID).isFailure)
            val pending = daoA.getPendingOps(COUPLE_ID).single()
            assertTrue(pending.retryCount > 0)
            assertEquals(item.id, pending.entityId)
            assertEquals("Ожидает сети", repositoryA.observeWishlistItems(COUPLE_ID).first().single().title)

            remote.failUploads = false
            assertSyncSuccess("A retries after network recovery", repositoryA.syncNow(COUPLE_ID))
            assertTrue(daoA.getPendingOps(COUPLE_ID).isEmpty())
            assertSyncSuccess("B receives retried item", repositoryB.syncNow(COUPLE_ID))
            assertEquals("Не потерять", repositoryB.observeWishlistItems(COUPLE_ID).first().single().notes)
        }
    }

    @Test
    fun repositories_syncNotesIdeasDatesAndGamesBothWaysIncludingDeletion() = runBlocking {
        withTwoRepositories { _, _, _, repositoryA, repositoryB, _, _, _ ->
            assertTrue(
                repositoryA.addNote(
                    coupleId = COUPLE_ID,
                    memberUids = listOf(OWNER_A, OWNER_B),
                    author = Partner.LYOVA,
                    title = "Записка",
                    body = "Привет, Уляша",
                    category = NoteCategory.COMPLIMENT,
                    paperTint = NotePaperTint.CREAM,
                ).isSuccess,
            )
            assertTrue(
                repositoryA.addIdea(
                    coupleId = COUPLE_ID,
                    memberUids = listOf(OWNER_A, OWNER_B),
                    author = Partner.LYOVA,
                    title = "Вечер кино",
                    details = "Выбрать фильм вместе",
                    category = IdeaCategory.DATE,
                ).isSuccess,
            )
            assertTrue(
                repositoryA.addSpecialDate(
                    coupleId = COUPLE_ID,
                    memberUids = listOf(OWNER_A, OWNER_B),
                    title = "Наш день",
                    epochDay = 20_100L,
                    repeatsYearly = true,
                    iconKey = "HEART",
                ).isSuccess,
            )
            assertTrue(
                repositoryA.addGame(
                    coupleId = COUPLE_ID,
                    memberUids = listOf(OWNER_A, OWNER_B),
                    addedBy = Partner.LYOVA,
                    title = "It Takes Two",
                    platform = GamePlatform.PC,
                    genre = "Приключение",
                    coop = true,
                    status = GameStatus.WANT_TO_PLAY,
                ).isSuccess,
            )

            assertSyncSuccess("A publishes notes, ideas, dates and games", repositoryA.syncNow(COUPLE_ID))
            assertSyncSuccess("B receives notes, ideas, dates and games", repositoryB.syncNow(COUPLE_ID))
            val note = repositoryB.observeNotes(COUPLE_ID).first().single()
            val idea = repositoryB.observeIdeas(COUPLE_ID).first().single()
            val specialDate = repositoryB.observeSpecialDates(COUPLE_ID).first().single()
            val game = repositoryB.observeGames(COUPLE_ID).first().single()
            assertEquals("Привет, Уляша", note.body)
            assertEquals("Вечер кино", idea.title)
            assertEquals("Наш день", specialDate.title)
            assertEquals("It Takes Two", game.title)

            assertTrue(repositoryB.deleteNote(COUPLE_ID, note.id).isSuccess)
            assertTrue(repositoryB.deleteIdea(COUPLE_ID, idea.id).isSuccess)
            assertTrue(repositoryB.deleteSpecialDate(COUPLE_ID, specialDate.id).isSuccess)
            assertTrue(repositoryB.deleteGame(COUPLE_ID, game.id).isSuccess)
            assertSyncSuccess("B publishes four deletions", repositoryB.syncNow(COUPLE_ID))
            assertSyncSuccess("A receives four deletions", repositoryA.syncNow(COUPLE_ID))

            assertTrue(repositoryA.observeNotes(COUPLE_ID).first().isEmpty())
            assertTrue(repositoryA.observeIdeas(COUPLE_ID).first().isEmpty())
            assertTrue(repositoryA.observeSpecialDates(COUPLE_ID).first().isEmpty())
            assertTrue(repositoryA.observeGames(COUPLE_ID).first().isEmpty())
        }
    }

    @Test
    fun deletingMemoryBeforeFirstSync_keepsPhotoUntilCreateAndDeleteEventsAreUploaded() = runBlocking {
        withTwoRepositories { context, _, _, repositoryA, repositoryB, daoA, _, remote ->
            val sourcePhoto = File(context.cacheDir, "memory-delete-${System.nanoTime()}.jpg").apply {
                writeBytes(byteArrayOf(10, 20, 30, 40, 50))
            }
            assertTrue(
                repositoryA.addMemory(
                    coupleId = COUPLE_ID,
                    memberUids = listOf(OWNER_A, OWNER_B),
                    author = Partner.LYOVA,
                    title = "Удалённое до синхронизации",
                    story = "Проверка очереди",
                    epochDay = 20_000L,
                    photoUri = Uri.fromFile(sourcePhoto),
                ).isSuccess,
            )

            val created = daoA.getActiveMemories(COUPLE_ID).single()
            val createOp = daoA.getPendingOps(COUPLE_ID).single()
            val queuedPhoto = File(requireNotNull(createOp.photoLocalPath))
            assertTrue(queuedPhoto.isFile)

            assertTrue(repositoryA.deleteMemory(COUPLE_ID, created.id).isSuccess)
            assertTrue(
                "The queued CREATE must retain its photo until it is uploaded",
                queuedPhoto.isFile,
            )
            assertEquals(2, daoA.getPendingOps(COUPLE_ID).size)

            assertSyncSuccess("A uploads CREATE then DELETE", repositoryA.syncNow(COUPLE_ID))
            assertTrue(daoA.getPendingOps(COUPLE_ID).isEmpty())
            assertFalse("Deleted memory photo should be cleaned after DELETE upload", queuedPhoto.exists())
            assertTrue(repositoryA.observeMemories(COUPLE_ID).first().isEmpty())
            assertTrue(repositoryB.observeMemories(COUPLE_ID).first().isEmpty())
            assertEquals(2, remote.fileCount("$SHARED_ROOT/changes"))
        }
    }

    @Test
    fun remoteMemoryDeletion_removesDownloadedPhotoFromSecondDevice() = runBlocking {
        withTwoRepositories { context, _, _, repositoryA, repositoryB, daoA, daoB, _ ->
            val sourcePhoto = File(context.cacheDir, "memory-remote-delete-${System.nanoTime()}.jpg").apply {
                writeBytes(byteArrayOf(3, 6, 9, 12))
            }
            assertTrue(
                repositoryA.addMemory(
                    coupleId = COUPLE_ID,
                    memberUids = listOf(OWNER_A, OWNER_B),
                    author = Partner.LYOVA,
                    title = "Общее воспоминание",
                    story = "Проверка удаления",
                    epochDay = 20_001L,
                    photoUri = Uri.fromFile(sourcePhoto),
                ).isSuccess,
            )
            assertSyncSuccess("A publishes memory", repositoryA.syncNow(COUPLE_ID))
            assertSyncSuccess("B downloads memory and photo", repositoryB.syncNow(COUPLE_ID))

            val received = daoB.getActiveMemories(COUPLE_ID).single()
            val downloadedPhoto = File(requireNotNull(received.localPhotoPath))
            assertTrue(downloadedPhoto.isFile)

            assertTrue(repositoryA.deleteMemory(COUPLE_ID, received.id).isSuccess)
            assertSyncSuccess("A publishes memory deletion", repositoryA.syncNow(COUPLE_ID))
            assertSyncSuccess("B receives memory deletion", repositoryB.syncNow(COUPLE_ID))

            assertFalse(downloadedPhoto.exists())
            assertTrue(repositoryB.observeMemories(COUPLE_ID).first().isEmpty())
            assertNull(daoB.getMemoryById(received.id)?.localPhotoPath)
            assertNotNull(daoB.getMemoryById(received.id)?.deletedAt)
        }
    }

    @Test
    fun coupleRepositories_syncHomePhotoReplaceDeleteAndRetryEndToEnd() = runBlocking {
        withTwoRepositories { context, _, _, repositoryA, repositoryB, daoA, daoB, remote ->
            val firstPhoto = File(context.cacheDir, "home-a-${System.nanoTime()}.jpg").apply {
                writeBytes(byteArrayOf(1, 2, 3, 4))
            }
            assertTrue(repositoryA.setHomePhoto(COUPLE_ID, Uri.fromFile(firstPhoto)).isSuccess)
            val aLocalAfterPick = daoA.getCoupleSpace(COUPLE_ID)!!
            assertEquals(1L, aLocalAfterPick.homePhotoRevision)
            assertEquals(OWNER_A, aLocalAfterPick.homePhotoAuthorUid)
            val firstRemoteName = aLocalAfterPick.homePhotoRemoteName!!

            assertSyncSuccess("A uploads first home photo", repositoryA.syncNow(COUPLE_ID))
            assertSyncSuccess("B receives first home photo", repositoryB.syncNow(COUPLE_ID))
            val firstOnB = daoB.getCoupleSpace(COUPLE_ID)!!
            assertEquals(firstRemoteName, firstOnB.homePhotoRemoteName)
            assertEquals(firstPhoto.readBytes().toList(), File(firstOnB.homePhotoLocalPath!!).readBytes().toList())
            assertEquals(firstOnB.homePhotoLocalPath, repositoryB.observeCoupleSpace(COUPLE_ID).first()!!.homePhotoLocalPath)

            val replacement = File(context.cacheDir, "home-b-${System.nanoTime()}.jpg").apply {
                writeBytes(byteArrayOf(9, 8, 7, 6, 5))
            }
            assertTrue(repositoryB.setHomePhoto(COUPLE_ID, Uri.fromFile(replacement)).isSuccess)
            val bLocalAfterPick = daoB.getCoupleSpace(COUPLE_ID)!!
            val replacementName = bLocalAfterPick.homePhotoRemoteName!!
            assertTrue(firstRemoteName != replacementName)
            assertSyncSuccess("B uploads replacement home photo", repositoryB.syncNow(COUPLE_ID))
            assertSyncSuccess("A receives replacement home photo", repositoryA.syncNow(COUPLE_ID))
            assertEquals(replacementName, daoA.getCoupleSpace(COUPLE_ID)!!.homePhotoRemoteName)
            assertEquals(replacement.readBytes().toList(), File(daoA.getCoupleSpace(COUPLE_ID)!!.homePhotoLocalPath!!).readBytes().toList())

            val staleSnapshot = YandexDiskSyncEngine.serializeCoupleSnapshot(aLocalAfterPick)
            remote.replaceFile("$SHARED_ROOT/couple.json", staleSnapshot.toByteArray())
            assertSyncSuccess("A repairs stale photo snapshot", repositoryA.syncNow(COUPLE_ID))
            assertEquals(replacementName, daoA.getCoupleSpace(COUPLE_ID)!!.homePhotoRemoteName)
            assertSyncSuccess("B does not restore stale home photo", repositoryB.syncNow(COUPLE_ID))
            assertEquals(replacementName, daoB.getCoupleSpace(COUPLE_ID)!!.homePhotoRemoteName)

            assertTrue(repositoryA.setHomePhoto(COUPLE_ID, null).isSuccess)
            assertSyncSuccess("A uploads photo deletion", repositoryA.syncNow(COUPLE_ID))
            assertSyncSuccess("B receives photo deletion", repositoryB.syncNow(COUPLE_ID))
            val deletedOnA = daoA.getCoupleSpace(COUPLE_ID)!!
            val deletedOnB = daoB.getCoupleSpace(COUPLE_ID)!!
            assertNull(deletedOnA.homePhotoRemoteName)
            assertNull(deletedOnA.homePhotoLocalPath)
            assertNotNull(deletedOnA.homePhotoDeletedAt)
            assertNull(deletedOnB.homePhotoRemoteName)
            assertNull(deletedOnB.homePhotoLocalPath)
            assertEquals(deletedOnA.homePhotoRevision, deletedOnB.homePhotoRevision)
            assertEquals(2, remote.fileCount("$SHARED_ROOT/media"))
        }
    }

    @Test
    fun coupleRepository_concurrentHomePhotoChangesReceiveDistinctRevisionsAndConverge() = runBlocking {
        withTwoRepositories { context, _, _, repositoryA, repositoryB, daoA, daoB, _ ->
            val photoA = File(context.cacheDir, "concurrent-home-a-${System.nanoTime()}.jpg").apply {
                writeBytes(ByteArray(8 * 1024 * 1024) { 0x31 })
            }
            val photoB = File(context.cacheDir, "concurrent-home-b-${System.nanoTime()}.jpg").apply {
                writeBytes(ByteArray(8 * 1024 * 1024) { 0x52 })
            }

            val results = listOf(
                async(Dispatchers.IO) {
                    repositoryA.setHomePhoto(COUPLE_ID, Uri.fromFile(photoA))
                },
                async(Dispatchers.IO) {
                    repositoryA.setHomePhoto(COUPLE_ID, Uri.fromFile(photoB))
                },
            ).awaitAll()

            assertTrue(results.all { it.isSuccess })
            val local = daoA.getCoupleSpace(COUPLE_ID)!!
            assertEquals(2L, local.homePhotoRevision)
            val pendingPhotoRevisions = daoA.getPendingOps(COUPLE_ID)
                .map { JSONObject(it.payloadJson).getJSONObject("data").getLong("homePhotoRevision") }
                .sorted()
            assertEquals(listOf(1L, 2L), pendingPhotoRevisions)

            assertSyncSuccess("A publishes both concurrent photo changes", repositoryA.syncNow(COUPLE_ID))
            assertSyncSuccess("B receives the final photo revision", repositoryB.syncNow(COUPLE_ID))

            val remote = daoB.getCoupleSpace(COUPLE_ID)!!
            assertEquals(2L, remote.homePhotoRevision)
            assertEquals(local.homePhotoRemoteName, remote.homePhotoRemoteName)
            assertEquals(
                File(local.homePhotoLocalPath!!).readBytes().toList(),
                File(remote.homePhotoLocalPath!!).readBytes().toList(),
            )
        }
    }

    @Test
    fun coupleRepositories_preserveHomePhotoAndOutboxOnFailureAndResolveOfflineConflictDeterministically() = runBlocking {
        withTwoRepositories { context, _, _, repositoryA, repositoryB, daoA, daoB, remote ->
            val photoA = File(context.cacheDir, "offline-a-${System.nanoTime()}.jpg").apply {
                writeBytes(byteArrayOf(11, 12, 13))
            }
            val photoB = File(context.cacheDir, "offline-b-${System.nanoTime()}.jpg").apply {
                writeBytes(byteArrayOf(21, 22, 23))
            }
            assertTrue(repositoryA.setHomePhoto(COUPLE_ID, Uri.fromFile(photoA)).isSuccess)
            assertTrue(repositoryB.setHomePhoto(COUPLE_ID, Uri.fromFile(photoB)).isSuccess)
            val localNameA = daoA.getCoupleSpace(COUPLE_ID)!!.homePhotoRemoteName!!
            val localNameB = daoB.getCoupleSpace(COUPLE_ID)!!.homePhotoRemoteName!!

            remote.failUploads = true
            assertTrue(repositoryA.syncNow(COUPLE_ID).isFailure)
            assertTrue(daoA.getCoupleSpace(COUPLE_ID)!!.homePhotoLocalPath?.let(::File)?.isFile == true)
            assertEquals(1, daoA.getPendingOps(COUPLE_ID).size)

            remote.failUploads = false
            assertSyncSuccess("A publishes offline photo", repositoryA.syncNow(COUPLE_ID))
            assertSyncSuccess("B publishes offline photo conflict", repositoryB.syncNow(COUPLE_ID))
            assertSyncSuccess("A merges conflict", repositoryA.syncNow(COUPLE_ID))
            assertSyncSuccess("B merges conflict", repositoryB.syncNow(COUPLE_ID))

            val expectedAuthor = maxOf(OWNER_A, OWNER_B)
            val expectedName = if (expectedAuthor == OWNER_A) localNameA else localNameB
            assertEquals(expectedAuthor, daoA.getCoupleSpace(COUPLE_ID)!!.homePhotoAuthorUid)
            assertEquals(expectedAuthor, daoB.getCoupleSpace(COUPLE_ID)!!.homePhotoAuthorUid)
            assertEquals(expectedName, daoA.getCoupleSpace(COUPLE_ID)!!.homePhotoRemoteName)
            assertEquals(expectedName, daoB.getCoupleSpace(COUPLE_ID)!!.homePhotoRemoteName)
            assertEquals(0, daoA.getPendingOps(COUPLE_ID).size)
            assertEquals(0, daoB.getPendingOps(COUPLE_ID).size)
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
        val payload = wishlistEvent(item.toDoc(), opId)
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

    private fun wishlistEvent(item: com.example.data.WishlistItemDoc, opId: String): String =
        JSONObject().apply {
            put("opId", opId)
            put("entityType", YandexDiskSyncEngine.ENTITY_WISHLIST)
            put("data", JSONObject().apply {
                put("id", item.id)
                put("authorUid", item.authorUid)
                put("ownerPartner", item.ownerPartner)
                put("memberUids", JSONArray(item.memberUids))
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

    private suspend fun withTwoRepositories(
        block: suspend (
            Context,
            OnlyForUsDatabase,
            OnlyForUsDatabase,
            CoupleRepository,
            CoupleRepository,
            OnlyForUsDao,
            OnlyForUsDao,
            SharedFakeDiskApi,
        ) -> Unit,
    ) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val databaseA = Room.inMemoryDatabaseBuilder(context, OnlyForUsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val databaseB = Room.inMemoryDatabaseBuilder(context, OnlyForUsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val daoA = databaseA.dao()
            val daoB = databaseB.dao()
            val sharedSpace = couple().copy(
                ownerUid = OWNER_A,
                memberUidsCsv = "$OWNER_A,$OWNER_B",
            )
            daoA.upsertCoupleSpace(sharedSpace)
            daoB.upsertCoupleSpace(sharedSpace)
            val remote = SharedFakeDiskApi(
                initialFiles = mapOf(
                    "$SHARED_ROOT/couple.json" to
                        YandexDiskSyncEngine.serializeCoupleSnapshot(sharedSpace).toByteArray(),
                ),
            )
            val sessionA = YandexSessionStore(context).apply { setSharedFolderPath(SHARED_ROOT) }
            val sessionB = YandexSessionStore(context).apply { setSharedFolderPath(SHARED_ROOT) }
            val clientA = YandexDiskClient(tokenProvider = { "test-token" }, httpClient = remote.client)
            val clientB = YandexDiskClient(tokenProvider = { "test-token" }, httpClient = remote.client)
            val repositoryA = CoupleRepository(
                appContext = context,
                dao = daoA,
                sessionStore = sessionA,
                currentUserId = OWNER_A,
                database = databaseA,
                diskClient = clientA,
                backgroundSyncEnqueuer = {},
            )
            val repositoryB = CoupleRepository(
                appContext = context,
                dao = daoB,
                sessionStore = sessionB,
                currentUserId = OWNER_B,
                database = databaseB,
                diskClient = clientB,
                backgroundSyncEnqueuer = {},
            )
            block(context, databaseA, databaseB, repositoryA, repositoryB, daoA, daoB, remote)
        } finally {
            databaseA.close()
            databaseB.close()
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
        @Volatile
        var failUploads: Boolean = false

        @Volatile
        var failApiRequests: Boolean = false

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
                    failApiRequests && request.url.host == "cloud-api.yandex.net" ->
                        response(request, 503, """{"error":"ServiceUnavailableError","message":"temporary failure"}""")
                    request.url.host == "uploader.yandex.net" && request.method == "PUT" -> {
                        if (failUploads) {
                            response(request, 503, """{"error":"ServiceUnavailableError","message":"temporary failure"}""")
                        } else {
                            val buffer = Buffer()
                            request.body?.writeTo(buffer)
                            files[diskPath.orEmpty()] = buffer.readByteArray()
                            response(request, 201, "")
                        }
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

        fun replaceFile(path: String, bytes: ByteArray) {
            files[path] = bytes
        }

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
        const val OWNER_A = "owner-a"
        const val OWNER_B = "owner-b"
        const val SHARED_ROOT = "disk:/onlyforus/onlyforuscloud"
    }
}
