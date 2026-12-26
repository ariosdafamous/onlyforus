package com.example.data.migration

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.HugCounterState
import com.example.data.Partner
import com.example.data.local.CoupleSpaceEntity
import com.example.data.local.LoveNoteEntity
import com.example.data.local.MemoryEntity
import com.example.data.local.OnlyForUsDatabase
import com.example.data.local.PendingSyncOpEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
class PairSpaceMigratorTest {

    private fun openDb(context: Context): OnlyForUsDatabase =
        Room.inMemoryDatabaseBuilder(context, OnlyForUsDatabase::class.java)
            .allowMainThreadQueries()
            .build()

    private fun space(id: String): CoupleSpaceEntity = CoupleSpaceEntity(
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

    private fun note(id: String, coupleId: String, deletedAt: Long? = null): LoveNoteEntity =
        LoveNoteEntity(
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
            deletedAt = deletedAt,
        )

    private fun memory(
        id: String,
        coupleId: String,
        deletedAt: Long? = null,
        photoRemoteName: String? = null,
        localPhotoPath: String? = null,
    ): MemoryEntity = MemoryEntity(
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
        deletedAt = deletedAt,
    )

    @Test
    fun migratesRecordsAndKeepsSourceAndTombstones() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = openDb(context)
        try {
            val dao = db.dao()
            dao.upsertCoupleSpace(space("OLDSPACE"))
            dao.upsertCoupleSpace(space("MAINSPACE"))
            dao.upsertNote(note("n1", "OLDSPACE"))
            dao.upsertMemory(memory("m1", "OLDSPACE", deletedAt = 77L))

            val result = PairSpaceMigrator(db, dao, nowMs = { 1000L }).migrate("OLDSPACE", "MAINSPACE")

            assertTrue(result.message, result.success)
            assertEquals("COMMITTED", result.stage)
            assertEquals(1, dao.countAllNotes("MAINSPACE"))
            assertEquals(1, dao.countAllNotes("OLDSPACE"))
            val migrated = dao.getAllMemoriesForMigration("MAINSPACE")
            assertEquals(1, migrated.size)
            assertEquals(77L, migrated.single().deletedAt)
            assertEquals(1, dao.getAllMemoriesForMigration("OLDSPACE").size)
            assertEquals("OLDSPACE", dao.getAllNotesForMigration("OLDSPACE").single().coupleId)
        } finally {
            db.close()
        }
    }

    @Test
    fun rerunIsIdempotentAndDoesNotDoubleHugCounters() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = openDb(context)
        try {
            val dao = db.dao()
            val sourceCounters = HugCounterState.increment("{}", Partner.LYOVA, "dev")
            val targetCounters = HugCounterState.increment("{}", Partner.LYOVA, "dev")
            dao.upsertCoupleSpace(
                space("OLDSPACE").copy(
                    hugCountersJson = sourceCounters,
                    legacyHugCount = 3L,
                    hugCount = 4L,
                ),
            )
            dao.upsertCoupleSpace(
                space("MAINSPACE").copy(
                    hugCountersJson = targetCounters,
                    legacyHugCount = 5L,
                    hugCount = 6L,
                ),
            )
            dao.upsertNote(note("n1", "OLDSPACE"))

            val migrator = PairSpaceMigrator(db, dao, nowMs = { 1000L })
            assertTrue(migrator.migrate("OLDSPACE", "MAINSPACE").success)
            val after = dao.getCoupleSpace("MAINSPACE")!!
            assertEquals(8L, after.legacyHugCount)
            assertEquals(2L, HugCounterState.total(after.hugCountersJson))
            assertEquals(10L, after.hugCount)

            assertTrue(migrator.migrate("OLDSPACE", "MAINSPACE").success)
            val again = dao.getCoupleSpace("MAINSPACE")!!
            assertEquals(8L, again.legacyHugCount)
            assertEquals(2L, HugCounterState.total(again.hugCountersJson))
            assertEquals(10L, again.hugCount)
            assertEquals(1, dao.countAllNotes("MAINSPACE"))
        } finally {
            db.close()
        }
    }

    @Test
    fun rewiresOutboxAndKeepsSourceQueue() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = openDb(context)
        try {
            val dao = db.dao()
            dao.upsertCoupleSpace(space("OLDSPACE"))
            dao.upsertCoupleSpace(space("MAINSPACE"))
            dao.upsertNote(note("n1", "OLDSPACE"))
            dao.enqueueOp(
                PendingSyncOpEntity(
                    opId = "op-1",
                    coupleId = "OLDSPACE",
                    entityType = "NOTE",
                    entityId = "n1",
                    opType = "UPSERT",
                    payloadJson = JSONObject()
                        .put("opId", "op-1")
                        .put("entityType", "NOTE")
                        .put("data", JSONObject().put("id", "n1").put("title", "t"))
                        .toString(),
                    createdAt = 5L,
                ),
            )

            val result = PairSpaceMigrator(db, dao, nowMs = { 1000L }).migrate("OLDSPACE", "MAINSPACE")

            assertTrue(result.message, result.success)
            assertEquals(1, dao.getPendingOps("OLDSPACE").size)
            val copied = dao.getPendingOps("MAINSPACE")
            assertEquals(1, copied.size)
            assertNotEquals("op-1", copied.single().opId)
            assertEquals("MAINSPACE", copied.single().coupleId)
            val data = JSONObject(copied.single().payloadJson).getJSONObject("data")
            assertTrue(data.getString("id").startsWith("n1-mig-"))
            assertEquals(copied.single().opId, JSONObject(copied.single().payloadJson).getString("opId"))
        } finally {
            db.close()
        }
    }

    @Test
    fun unavailableSourcePhotoBlocksCommit() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = openDb(context)
        try {
            val dao = db.dao()
            dao.upsertCoupleSpace(space("OLDSPACE"))
            dao.upsertCoupleSpace(space("MAINSPACE"))
            dao.upsertMemory(
                memory(
                    "m1",
                    "OLDSPACE",
                    photoRemoteName = "photo.jpg",
                    localPhotoPath = "/no/such/photo.jpg",
                ),
            )

            val result = PairSpaceMigrator(db, dao, nowMs = { 1000L }).migrate("OLDSPACE", "MAINSPACE")

            assertFalse(result.success)
            assertEquals("BLOCKED", result.journal?.status)
            assertEquals(1, result.journal?.mediaPending)
            assertEquals(1, dao.getAllMemoriesForMigration("MAINSPACE").size)
        } finally {
            db.close()
        }
    }

    @Test
    fun successfulMigrationWritesMarkerAndInstanceIdToTarget() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = openDb(context)
        try {
            val dao = db.dao()
            dao.upsertCoupleSpace(space("OLDSPACE"))
            dao.upsertCoupleSpace(space("MAINSPACE"))
            dao.upsertNote(note("n1", "OLDSPACE"))

            val result = PairSpaceMigrator(db, dao, nowMs = { 1000L }).migrate("OLDSPACE", "MAINSPACE")

            assertTrue(result.message, result.success)
            val target = dao.getCoupleSpace("MAINSPACE")!!
            assertEquals(PairMigrationState.COMPLETED, target.pairMigrationState)
            assertEquals("OLDSPACE", target.pairMigrationSourceId)
            assertNotNull(target.pairMigrationSourceChecksum)
            assertEquals(1000L, target.pairMigrationCompletedAt)
            assertNotNull(target.pairMigrationTargetInstanceId)
            assertTrue(target.pairMigrationTargetInstanceId!!.isNotBlank())
        } finally {
            db.close()
        }
    }

    @Test
    fun restoredOldBackupTargetInUnknownStateIsBlocked() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = openDb(context)
        try {
            val dao = db.dao()
            val sourceCounters = HugCounterState.increment("{}", Partner.LYOVA, "dev")
            val targetCounters = HugCounterState.increment("{}", Partner.LYOVA, "dev")
            dao.upsertCoupleSpace(
                space("OLDSPACE").copy(
                    hugCountersJson = sourceCounters,
                    legacyHugCount = 3L,
                    hugCount = 4L,
                ),
            )
            dao.upsertCoupleSpace(
                space("MAINSPACE").copy(
                    hugCountersJson = targetCounters,
                    legacyHugCount = 5L,
                    hugCount = 6L,
                    pairMigrationState = PairMigrationState.UNKNOWN,
                    pairMigrationTargetInstanceId = "restored-instance",
                ),
            )
            dao.upsertNote(note("n1", "OLDSPACE"))

            val result = PairSpaceMigrator(db, dao, nowMs = { 1000L }).migrate("OLDSPACE", "MAINSPACE")

            assertFalse(result.success)
            assertTrue(result.message, result.message.contains("не определено"))
            val target = dao.getCoupleSpace("MAINSPACE")!!
            assertEquals(5L, target.legacyHugCount)
            assertEquals(1L, HugCounterState.total(target.hugCountersJson))
            assertEquals(0, dao.countAllNotes("MAINSPACE"))
            assertEquals(PairMigrationState.UNKNOWN, target.pairMigrationState)
            assertEquals("restored-instance", target.pairMigrationTargetInstanceId)
        } finally {
            db.close()
        }
    }

    @Test
    fun markerPreventsDoubleHugCountersWhenJournalIsLost() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = openDb(context)
        try {
            val dao = db.dao()
            val sourceCounters = HugCounterState.increment("{}", Partner.LYOVA, "dev")
            val targetCounters = HugCounterState.increment("{}", Partner.LYOVA, "dev")
            dao.upsertCoupleSpace(
                space("OLDSPACE").copy(
                    hugCountersJson = sourceCounters,
                    legacyHugCount = 3L,
                    hugCount = 4L,
                ),
            )
            dao.upsertCoupleSpace(
                space("MAINSPACE").copy(
                    hugCountersJson = targetCounters,
                    legacyHugCount = 5L,
                    hugCount = 6L,
                ),
            )
            dao.upsertNote(note("n1", "OLDSPACE"))

            val migrator = PairSpaceMigrator(db, dao, nowMs = { 1000L })
            assertTrue(migrator.migrate("OLDSPACE", "MAINSPACE").success)
            val completed = dao.getCoupleSpace("MAINSPACE")!!
            val markerSource = completed.pairMigrationSourceId
            val instanceId = completed.pairMigrationTargetInstanceId
            assertEquals(PairMigrationState.COMPLETED, completed.pairMigrationState)

            // Журнал потерян (например, восстановлена копия без таблицы журнала).
            db.openHelper.writableDatabase.execSQL("DELETE FROM pair_migration_journal")

            val rerun = migrator.migrate("OLDSPACE", "MAINSPACE")
            assertTrue(rerun.message, rerun.success)
            val after = dao.getCoupleSpace("MAINSPACE")!!
            assertEquals(8L, after.legacyHugCount)
            assertEquals(2L, HugCounterState.total(after.hugCountersJson))
            assertEquals(10L, after.hugCount)
            assertEquals(1, dao.countAllNotes("MAINSPACE"))
            assertEquals(markerSource, after.pairMigrationSourceId)
            assertEquals(instanceId, after.pairMigrationTargetInstanceId)
            assertEquals(PairMigrationState.COMPLETED, after.pairMigrationState)
        } finally {
            db.close()
        }
    }

    @Test
    fun changedSourceAfterMergeIsBlockedAndMarksTargetUnknown() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = openDb(context)
        try {
            val dao = db.dao()
            val sourceCounters = HugCounterState.increment("{}", Partner.LYOVA, "dev")
            val targetCounters = HugCounterState.increment("{}", Partner.LYOVA, "dev")
            dao.upsertCoupleSpace(
                space("OLDSPACE").copy(
                    hugCountersJson = sourceCounters,
                    legacyHugCount = 3L,
                    hugCount = 4L,
                ),
            )
            dao.upsertCoupleSpace(
                space("MAINSPACE").copy(
                    hugCountersJson = targetCounters,
                    legacyHugCount = 5L,
                    hugCount = 6L,
                ),
            )
            dao.upsertNote(note("n1", "OLDSPACE"))

            val migrator = PairSpaceMigrator(db, dao, nowMs = { 1000L })
            assertTrue(migrator.migrate("OLDSPACE", "MAINSPACE").success)
            db.openHelper.writableDatabase.execSQL("DELETE FROM pair_migration_journal")
            dao.upsertNote(note("n2", "OLDSPACE"))

            val rerun = migrator.migrate("OLDSPACE", "MAINSPACE")

            assertFalse(rerun.success)
            val after = dao.getCoupleSpace("MAINSPACE")!!
            assertEquals(8L, after.legacyHugCount)
            assertEquals(PairMigrationState.UNKNOWN, after.pairMigrationState)
            // Повторная попытка остаётся заблокированной, legacy не удваивается.
            assertFalse(migrator.migrate("OLDSPACE", "MAINSPACE").success)
            assertEquals(8L, dao.getCoupleSpace("MAINSPACE")!!.legacyHugCount)
        } finally {
            db.close()
        }
    }

    @Test
    fun targetAlreadyMigratedFromAnotherSourceIsBlocked() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = openDb(context)
        try {
            val dao = db.dao()
            dao.upsertCoupleSpace(space("OLDSPACE").copy(legacyHugCount = 3L, hugCount = 3L))
            dao.upsertCoupleSpace(space("MAINSPACE").copy(legacyHugCount = 5L, hugCount = 5L))
            dao.upsertCoupleSpace(space("OTHERSPACE").copy(legacyHugCount = 4L, hugCount = 4L))
            dao.upsertNote(note("n1", "OLDSPACE"))
            dao.upsertNote(note("n2", "OTHERSPACE"))

            val migrator = PairSpaceMigrator(db, dao, nowMs = { 1000L })
            assertTrue(migrator.migrate("OLDSPACE", "MAINSPACE").success)

            val foreign = migrator.migrate("OTHERSPACE", "MAINSPACE")

            assertFalse(foreign.success)
            assertEquals(8L, dao.getCoupleSpace("MAINSPACE")!!.legacyHugCount)
            assertEquals(1, dao.countAllNotes("MAINSPACE"))
        } finally {
            db.close()
        }
    }

    @Test
    fun journalLossAfterMergeCommittedResumesWithoutDoubleMerge() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = openDb(context)
        val photo = File(context.cacheDir, "pair-migration-photo.jpg").apply {
            writeBytes(byteArrayOf(1, 2, 3))
        }
        try {
            val dao = db.dao()
            val sourceCounters = HugCounterState.increment("{}", Partner.LYOVA, "dev")
            val targetCounters = HugCounterState.increment("{}", Partner.LYOVA, "dev")
            dao.upsertCoupleSpace(
                space("OLDSPACE").copy(
                    hugCountersJson = sourceCounters,
                    legacyHugCount = 3L,
                    hugCount = 4L,
                ),
            )
            dao.upsertCoupleSpace(
                space("MAINSPACE").copy(
                    hugCountersJson = targetCounters,
                    legacyHugCount = 5L,
                    hugCount = 6L,
                ),
            )
            dao.upsertMemory(
                memory(
                    "m1",
                    "OLDSPACE",
                    photoRemoteName = "photo.jpg",
                    localPhotoPath = "/no/such/photo.jpg",
                ),
            )
            val migrator = PairSpaceMigrator(db, dao, nowMs = { 1000L })

            val blocked = migrator.migrate("OLDSPACE", "MAINSPACE")
            assertFalse(blocked.success)
            assertEquals("BLOCKED", blocked.journal?.status)
            val merged = dao.getCoupleSpace("MAINSPACE")!!
            assertEquals(PairMigrationState.MERGE_COMMITTED, merged.pairMigrationState)
            assertEquals("OLDSPACE", merged.pairMigrationSourceId)
            assertEquals(8L, merged.legacyHugCount)

            // Фото появилось на месте, а журнал потерян.
            dao.upsertMemory(
                memory(
                    "m1",
                    "OLDSPACE",
                    photoRemoteName = "photo.jpg",
                    localPhotoPath = photo.absolutePath,
                ),
            )
            db.openHelper.writableDatabase.execSQL("DELETE FROM pair_migration_journal")

            val resumed = migrator.migrate("OLDSPACE", "MAINSPACE")

            assertTrue(resumed.message, resumed.success)
            val after = dao.getCoupleSpace("MAINSPACE")!!
            assertEquals(8L, after.legacyHugCount)
            assertEquals(2L, HugCounterState.total(after.hugCountersJson))
            assertEquals(10L, after.hugCount)
            assertEquals(PairMigrationState.COMPLETED, after.pairMigrationState)
        } finally {
            photo.delete()
            db.close()
        }
    }

    @Test
    fun concurrentMigrationRunsDoNotDoubleCounters() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = openDb(context)
        try {
            val dao = db.dao()
            dao.upsertCoupleSpace(
                space("OLDSPACE").copy(
                    hugCountersJson = HugCounterState.increment("{}", Partner.LYOVA, "dev"),
                    legacyHugCount = 3L,
                    hugCount = 4L,
                ),
            )
            dao.upsertCoupleSpace(
                space("MAINSPACE").copy(
                    hugCountersJson = HugCounterState.increment("{}", Partner.LYOVA, "dev"),
                    legacyHugCount = 5L,
                    hugCount = 6L,
                ),
            )
            dao.upsertNote(note("n1", "OLDSPACE"))

            val results = listOf(
                async(Dispatchers.IO) {
                    PairSpaceMigrator(db, dao, nowMs = { 1000L }).migrate("OLDSPACE", "MAINSPACE")
                },
                async(Dispatchers.IO) {
                    PairSpaceMigrator(db, dao, nowMs = { 1000L }).migrate("OLDSPACE", "MAINSPACE")
                },
            ).awaitAll()

            assertTrue(results.all { it.success })
            val target = dao.getCoupleSpace("MAINSPACE")!!
            assertEquals(8L, target.legacyHugCount)
            assertEquals(2L, HugCounterState.total(target.hugCountersJson))
            assertEquals(10L, target.hugCount)
            assertEquals(1, dao.countAllNotes("MAINSPACE"))
            assertEquals(PairMigrationState.COMPLETED, target.pairMigrationState)
        } finally {
            db.close()
        }
    }

    @Test
    fun completedJournalWithMergeCommittedStateSelfHealsOnRerun() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = openDb(context)
        try {
            val dao = db.dao()
            val sourceCounters = HugCounterState.increment("{}", Partner.LYOVA, "dev")
            val targetCounters = HugCounterState.increment("{}", Partner.LYOVA, "dev")
            dao.upsertCoupleSpace(
                space("OLDSPACE").copy(
                    hugCountersJson = sourceCounters,
                    legacyHugCount = 3L,
                    hugCount = 4L,
                ),
            )
            dao.upsertCoupleSpace(
                space("MAINSPACE").copy(
                    hugCountersJson = targetCounters,
                    legacyHugCount = 5L,
                    hugCount = 6L,
                ),
            )
            dao.upsertNote(note("n1", "OLDSPACE"))
            val migrator = PairSpaceMigrator(db, dao, nowMs = { 1000L })
            assertTrue(migrator.migrate("OLDSPACE", "MAINSPACE").success)

            // Имитируем сбой между записью журнала COMPLETED и обновлением состояния цели.
            val completed = dao.getCoupleSpace("MAINSPACE")!!
            dao.upsertCoupleSpace(completed.copy(pairMigrationState = PairMigrationState.MERGE_COMMITTED))

            val rerun = migrator.migrate("OLDSPACE", "MAINSPACE")

            assertTrue(rerun.message, rerun.success)
            val after = dao.getCoupleSpace("MAINSPACE")!!
            assertEquals(PairMigrationState.COMPLETED, after.pairMigrationState)
            assertEquals(8L, after.legacyHugCount)
            assertEquals(2L, HugCounterState.total(after.hugCountersJson))
            assertEquals(10L, after.hugCount)
        } finally {
            db.close()
        }
    }

    @Test
    fun legacyHugOverflowRollsBackMigration() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = openDb(context)
        try {
            val dao = db.dao()
            dao.upsertCoupleSpace(space("OLDSPACE").copy(legacyHugCount = 5L, hugCount = 5L))
            dao.upsertCoupleSpace(
                space("MAINSPACE").copy(
                    legacyHugCount = Long.MAX_VALUE - 1,
                    hugCount = Long.MAX_VALUE - 1,
                ),
            )
            dao.upsertNote(note("n1", "OLDSPACE"))

            val result = PairSpaceMigrator(db, dao, nowMs = { 1000L }).migrate("OLDSPACE", "MAINSPACE")

            assertFalse(result.success)
            val target = dao.getCoupleSpace("MAINSPACE")!!
            assertEquals(Long.MAX_VALUE - 1, target.legacyHugCount)
            assertEquals(0, dao.countAllNotes("MAINSPACE"))
            assertNull(target.pairMigrationSourceId)
            assertEquals(PairMigrationState.NEW, target.pairMigrationState)
            assertTrue(dao.getPendingOps("MAINSPACE").isEmpty())
        } finally {
            db.close()
        }
    }
}
