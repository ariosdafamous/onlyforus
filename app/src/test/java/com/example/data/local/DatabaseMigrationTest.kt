package com.example.data.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.example.data.local.LoveNoteEntity
import com.example.data.local.MemoryEntity
import com.example.data.migration.PairMigrationState
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DatabaseMigrationTest {

    @Test
    fun upgradesVersionsOneThroughSevenWithoutLosingLocalData() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()

        for (oldVersion in 1..7) {
            val databaseName = "migration-v$oldVersion.db"
            context.deleteDatabase(databaseName)
            try {
                createCurrentDatabaseWithFixture(context, databaseName)
                downgradeFixtureTo(context, databaseName, oldVersion)

                val migrated = Room.databaseBuilder(
                    context,
                    OnlyForUsDatabase::class.java,
                    databaseName,
                )
                    .addMigrations(
                        OnlyForUsDatabase.MIGRATION_1_2,
                        OnlyForUsDatabase.MIGRATION_2_3,
                        OnlyForUsDatabase.MIGRATION_3_4,
                        OnlyForUsDatabase.MIGRATION_4_5,
                        OnlyForUsDatabase.MIGRATION_5_6,
                        OnlyForUsDatabase.MIGRATION_6_7,
                        OnlyForUsDatabase.MIGRATION_7_8,
                    )
                    .allowMainThreadQueries()
                    .build()

                try {
                    val dao = migrated.dao()
                    val space = dao.getCoupleSpace("migration-couple")
                    assertNotNull("couple_spaces row lost upgrading v$oldVersion", space)
                    assertEquals("owner-1", space!!.ownerUid)
                    assertEquals(7L, space.hugCount)
                    assertEquals(7L, space.legacyHugCount)
                    assertEquals("{}", space.hugCountersJson)
                    assertEquals(
                        if (oldVersion == 1) 0L else 41L,
                        space.helpPingAt,
                    )
                    assertEquals(
                        if (oldVersion >= 3) "lyova-custom" else "default",
                        space.lyovaAvatarKey,
                    )
                    assertEquals(
                        if (oldVersion >= 4) "home-photo.jpg" else null,
                        space.homePhotoRemoteName,
                    )
                    assertEquals(0L, space.homePhotoRevision)
                    assertEquals("owner-1", space.homePhotoAuthorUid)
                    assertEquals(
                        if (oldVersion >= 4) "/tmp/home-photo.jpg" else null,
                        space.homePhotoLocalPath,
                    )
                    // In-place upgrade of a real local database: spaces are NEW, not UNKNOWN,
                    // and each gets a stable target instance identity.
                    assertEquals(PairMigrationState.NEW, space.pairMigrationState)
                    assertNull(space.pairMigrationSourceId)
                    assertNull(space.pairMigrationSourceChecksum)
                    assertEquals(0L, space.pairMigrationCompletedAt)
                    assertTrue(space.pairMigrationTargetInstanceId?.isNotBlank() == true)

                    migrated.openHelper.readableDatabase
                        .query("SELECT COUNT(*) FROM `pair_migration_journal`")
                        .use { cursor ->
                            assertTrue(cursor.moveToFirst())
                            assertEquals(0, cursor.getInt(0))
                        }

                    val note = dao.getNoteById("migration-note")
                    assertNotNull("love_notes row lost upgrading v$oldVersion", note)
                    assertEquals("Не потерять записку", note!!.title)

                    val pending = dao.getPendingOps("migration-couple")
                    assertEquals(1, pending.size)
                    assertEquals("pending-1", pending.single().opId)
                    assertEquals(3, pending.single().retryCount)
                    assertTrue(dao.isEventProcessed("event-1"))

                    // v1 did not contain these tables. Querying them after migration
                    // verifies that 1→2 created both tables with the expected columns.
                    assertNull(dao.getWishlistItemById("not-present"))
                    assertNull(dao.getGameById("not-present"))
                } finally {
                    migrated.close()
                }
            } finally {
                context.deleteDatabase(databaseName)
            }
        }
    }

    @Test
    fun migrationInventoryIncludesSoftDeletedRows() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = Room.inMemoryDatabaseBuilder(
            context,
            OnlyForUsDatabase::class.java,
        ).allowMainThreadQueries().build()

        try {
            val dao = database.dao()
            dao.upsertNote(
                LoveNoteEntity(
                    id = "deleted-note",
                    coupleId = "inventory-space",
                    authorUid = "user-1",
                    author = "Лёва",
                    memberUidsCsv = "user-1,user-2",
                    title = "Удалённая заметка",
                    body = "Должна попасть в инвентаризацию",
                    category = "LOVE",
                    paperTint = "rose",
                    favorite = false,
                    revision = 2L,
                    createdAt = 10L,
                    updatedAt = 20L,
                    deletedAt = 30L,
                ),
            )
            dao.upsertMemory(
                MemoryEntity(
                    id = "deleted-memory",
                    coupleId = "inventory-space",
                    authorUid = "user-2",
                    author = "Ульяша",
                    memberUidsCsv = "user-1,user-2",
                    title = "Удалённое воспоминание",
                    story = "Не терять tombstone",
                    epochDay = 20_000L,
                    photoRemoteName = null,
                    localPhotoPath = null,
                    revision = 3L,
                    createdAt = 10L,
                    updatedAt = 20L,
                    deletedAt = 40L,
                ),
            )

            assertEquals(1, dao.countAllNotes("inventory-space"))
            val memories = dao.getAllMemoriesForMigration("inventory-space")
            assertEquals(1, memories.size)
            assertEquals(40L, memories.single().deletedAt)
            assertEquals(0, dao.countAllNotes("another-space"))
        } finally {
            database.close()
        }
    }

    private suspend fun createCurrentDatabaseWithFixture(context: Context, databaseName: String) {
        val database = Room.databaseBuilder(
            context,
            OnlyForUsDatabase::class.java,
            databaseName,
        ).allowMainThreadQueries().build()

        try {
            val now = 1_800_000_000_000L
            val dao = database.dao()
            dao.upsertCoupleSpace(
                CoupleSpaceEntity(
                    id = "migration-couple",
                    ownerUid = "owner-1",
                    memberUidsCsv = "owner-1,partner-1",
                    startDateEpochDay = 18_000L,
                    startDateUpdatedAt = now,
                    lyovaMood = "happy",
                    lyovaStatus = "Всё хорошо",
                    lyovaMoodUpdatedAt = now,
                    ulyashaMood = "calm",
                    ulyashaStatus = "Спокойно",
                    ulyashaMoodUpdatedAt = now,
                    hugCount = 7L,
                    lastHugBy = "owner-1",
                    lastHugAt = now,
                    helpPingAt = 41L,
                    helpPingMessage = "Проверка",
                    helpPingError = "Нет",
                    helpPingSeenAt = 39L,
                    lyovaAvatarKey = "lyova-custom",
                    lyovaAvatarUpdatedAt = 42L,
                    ulyashaAvatarKey = "ulyasha-custom",
                    ulyashaAvatarUpdatedAt = 43L,
                    homePhotoRemoteName = "home-photo.jpg",
                    homePhotoLocalPath = "/tmp/home-photo.jpg",
                    homePhotoUpdatedAt = 44L,
                    homePhotoAuthorUid = "owner-1",
                    homePhotoDeletedAt = null,
                    revision = 8L,
                    createdAt = now - 100L,
                    updatedAt = now,
                ),
            )
            dao.upsertNote(
                LoveNoteEntity(
                    id = "migration-note",
                    coupleId = "migration-couple",
                    authorUid = "owner-1",
                    author = "Лёва",
                    memberUidsCsv = "owner-1,partner-1",
                    title = "Не потерять записку",
                    body = "Проверка сохранности",
                    category = "LOVE",
                    paperTint = "rose",
                    favorite = true,
                    revision = 2L,
                    createdAt = now - 50L,
                    updatedAt = now,
                ),
            )
            dao.enqueueOp(
                PendingSyncOpEntity(
                    opId = "pending-1",
                    coupleId = "migration-couple",
                    entityType = "NOTE",
                    entityId = "migration-note",
                    opType = "UPDATE",
                    payloadJson = """{"title":"Не потерять записку"}""",
                    retryCount = 3,
                    createdAt = now,
                ),
            )
            dao.markEventProcessed(ProcessedEventEntity("event-1", now))
        } finally {
            database.close()
        }
    }

    private fun downgradeFixtureTo(context: Context, databaseName: String, version: Int) {
        val database = SQLiteDatabase.openDatabase(
            context.getDatabasePath(databaseName).absolutePath,
            null,
            SQLiteDatabase.OPEN_READWRITE,
        )
        try {
            val columns = mutableListOf(
                "`id` TEXT NOT NULL",
                "`ownerUid` TEXT NOT NULL",
                "`memberUidsCsv` TEXT NOT NULL",
                "`startDateEpochDay` INTEGER",
                "`startDateUpdatedAt` INTEGER NOT NULL",
                "`lyovaMood` TEXT",
                "`lyovaStatus` TEXT NOT NULL",
                "`lyovaMoodUpdatedAt` INTEGER NOT NULL",
                "`ulyashaMood` TEXT",
                "`ulyashaStatus` TEXT NOT NULL",
                "`ulyashaMoodUpdatedAt` INTEGER NOT NULL",
                "`hugCount` INTEGER NOT NULL",
                "`lastHugBy` TEXT",
                "`lastHugAt` INTEGER NOT NULL",
            )
            val copiedColumns = mutableListOf(
                "id", "ownerUid", "memberUidsCsv", "startDateEpochDay",
                "startDateUpdatedAt", "lyovaMood", "lyovaStatus",
                "lyovaMoodUpdatedAt", "ulyashaMood", "ulyashaStatus",
                "ulyashaMoodUpdatedAt", "hugCount", "lastHugBy", "lastHugAt",
            )

            if (version >= 2) {
                // Fresh v2-v4 databases lacked SQL defaults; v5 was rebuilt by 4→5.
                val defaults = if (version >= 5) {
                    listOf(
                        "`helpPingAt` INTEGER NOT NULL DEFAULT 0",
                        "`helpPingMessage` TEXT NOT NULL DEFAULT ''",
                        "`helpPingError` TEXT NOT NULL DEFAULT ''",
                        "`helpPingSeenAt` INTEGER NOT NULL DEFAULT 0",
                    )
                } else {
                    listOf(
                        "`helpPingAt` INTEGER NOT NULL",
                        "`helpPingMessage` TEXT NOT NULL",
                        "`helpPingError` TEXT NOT NULL",
                        "`helpPingSeenAt` INTEGER NOT NULL",
                    )
                }
                columns += defaults
                copiedColumns += listOf(
                    "helpPingAt", "helpPingMessage", "helpPingError", "helpPingSeenAt",
                )
            }
            if (version >= 3) {
                columns += listOf(
                    "`lyovaAvatarKey` TEXT NOT NULL DEFAULT 'default'",
                    "`lyovaAvatarUpdatedAt` INTEGER NOT NULL DEFAULT 0",
                    "`ulyashaAvatarKey` TEXT NOT NULL DEFAULT 'default'",
                    "`ulyashaAvatarUpdatedAt` INTEGER NOT NULL DEFAULT 0",
                )
                copiedColumns += listOf(
                    "lyovaAvatarKey", "lyovaAvatarUpdatedAt",
                    "ulyashaAvatarKey", "ulyashaAvatarUpdatedAt",
                )
            }
            if (version >= 4) {
                columns += listOf(
                    "`homePhotoRemoteName` TEXT",
                    "`homePhotoLocalPath` TEXT",
                    "`homePhotoUpdatedAt` INTEGER NOT NULL DEFAULT 0",
                    "`homePhotoDeletedAt` INTEGER",
                )
                copiedColumns += listOf(
                    "homePhotoRemoteName", "homePhotoLocalPath",
                    "homePhotoUpdatedAt", "homePhotoDeletedAt",
                )
            }
            if (version >= 6) {
                columns += listOf(
                    "`homePhotoRevision` INTEGER NOT NULL DEFAULT 0",
                    "`homePhotoAuthorUid` TEXT NOT NULL DEFAULT ''",
                )
                copiedColumns += listOf("homePhotoRevision", "homePhotoAuthorUid")
            }
            if (version >= 7) {
                columns += listOf(
                    "`hugCountersJson` TEXT NOT NULL DEFAULT '{}'",
                    "`legacyHugCount` INTEGER NOT NULL DEFAULT 0",
                )
                copiedColumns += listOf("hugCountersJson", "legacyHugCount")
            }

            columns += listOf(
                "`revision` INTEGER NOT NULL",
                "`createdAt` INTEGER NOT NULL",
                "`updatedAt` INTEGER NOT NULL",
                "PRIMARY KEY(`id`)",
            )
            copiedColumns += listOf("revision", "createdAt", "updatedAt")

            database.execSQL(
                "CREATE TABLE `couple_spaces_legacy` (${columns.joinToString(",")})",
            )
            val names = copiedColumns.joinToString(",") { "`$it`" }
            database.execSQL(
                "INSERT INTO `couple_spaces_legacy` ($names) SELECT $names FROM `couple_spaces`",
            )
            database.execSQL("DROP TABLE `couple_spaces`")
            database.execSQL("ALTER TABLE `couple_spaces_legacy` RENAME TO `couple_spaces`")

            if (version == 1) {
                database.execSQL("DROP TABLE `wishlist_items`")
                database.execSQL("DROP TABLE `games`")
            }
            database.execSQL("DROP TABLE IF EXISTS `room_master_table`")
            database.version = version
        } finally {
            database.close()
        }
    }
}
