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
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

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
}
