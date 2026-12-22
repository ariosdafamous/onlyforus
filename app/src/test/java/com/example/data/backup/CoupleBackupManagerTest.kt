package com.example.data.backup

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.MemoryEntity
import com.example.data.local.OnlyForUsDatabase
import com.example.data.local.PendingSyncOpEntity
import com.example.data.local.UserProfileEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CoupleBackupManagerTest {

    @Test
    fun invalidRestorePreservesExistingRoomRowsAndMedia() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = Room.inMemoryDatabaseBuilder(
            context,
            OnlyForUsDatabase::class.java,
        ).allowMainThreadQueries().build()

        try {
            val dao = database.dao()
            val now = System.currentTimeMillis()
            dao.upsertUserProfile(
                UserProfileEntity(
                    userId = "existing-user",
                    role = "ULYASHA",
                    coupleId = "existing-couple",
                    displayName = "Уляша",
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            val mediaDir = File(context.filesDir, "memories").apply { mkdirs() }
            val existingMedia = File(mediaDir, "mem_existing.jpg").apply {
                writeBytes(byteArrayOf(7, 7, 7))
            }
            val invalidArchive = File(context.cacheDir, "invalid-backup.zip").apply {
                writeText("not a zip archive")
            }

            val result = CoupleBackupManager(context, database)
                .restoreFrom(Uri.fromFile(invalidArchive))

            assertTrue(result.isFailure)
            assertNotNull(dao.getUserProfile("existing-user"))
            assertTrue(existingMedia.isFile)
            assertEquals(byteArrayOf(7, 7, 7).toList(), existingMedia.readBytes().toList())
        } finally {
            database.close()
        }
    }

    @Test
    fun backupRestoresRoomRowsAndQueuedMemoryPhoto() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = Room.inMemoryDatabaseBuilder(
            context,
            OnlyForUsDatabase::class.java,
        ).allowMainThreadQueries().build()

        try {
            val dao = database.dao()
            val now = System.currentTimeMillis()
            val photo = File(context.cacheDir, "backup_test_photo.jpg").apply {
                writeBytes(byteArrayOf(1, 2, 3, 4, 5))
            }

            dao.upsertUserProfile(
                UserProfileEntity(
                    userId = "backup-user",
                    role = "LYOVA",
                    coupleId = "backup-couple",
                    displayName = "Лёва",
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            dao.upsertMemory(
                MemoryEntity(
                    id = "memory-1",
                    coupleId = "backup-couple",
                    authorUid = "backup-user",
                    author = "Лёва",
                    memberUidsCsv = "backup-user",
                    title = "Тестовая фотография",
                    story = "Проверка резервной копии",
                    epochDay = 20000L,
                    photoRemoteName = "mem_memory-1.jpg",
                    localPhotoPath = photo.absolutePath,
                    revision = 1L,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            dao.enqueueOp(
                PendingSyncOpEntity(
                    opId = "memory_pending_1",
                    coupleId = "backup-couple",
                    entityType = "MEMORY",
                    entityId = "memory-1",
                    opType = "CREATE",
                    payloadJson = "{}",
                    photoLocalPath = photo.absolutePath,
                    photoRemoteName = "mem_memory-1.jpg",
                    createdAt = now,
                ),
            )

            val archive = File(context.cacheDir, "onlyforus-test-backup.zip")
            val manager = CoupleBackupManager(context, database)
            assertTrue(manager.exportTo(Uri.fromFile(archive)).isSuccess)

            database.openHelper.writableDatabase.execSQL("DELETE FROM user_profiles")
            database.openHelper.writableDatabase.execSQL("DELETE FROM memories")
            database.openHelper.writableDatabase.execSQL("DELETE FROM pending_sync_ops")
            photo.delete()

            assertTrue(manager.restoreFrom(Uri.fromFile(archive)).isSuccess)

            assertNotNull(dao.getUserProfile("backup-user"))
            val restoredMemory = dao.getMemoryById("memory-1")
            assertNotNull(restoredMemory)
            assertTrue(File(restoredMemory!!.localPhotoPath!!).isFile)
            assertEquals(
                byteArrayOf(1, 2, 3, 4, 5).toList(),
                File(restoredMemory.localPhotoPath!!).readBytes().toList(),
            )

            val pending = dao.getPendingOps("backup-couple").single()
            assertTrue(File(pending.photoLocalPath!!).isFile)
            assertEquals("mem_memory-1.jpg", pending.photoRemoteName)
        } finally {
            database.close()
        }
    }
}
