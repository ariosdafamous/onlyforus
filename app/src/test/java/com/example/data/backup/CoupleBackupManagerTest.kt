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
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.json.JSONObject

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CoupleBackupManagerTest {

    @Test
    fun databaseFailureAfterMediaStagingRestoresExistingMediaAndRows() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = Room.inMemoryDatabaseBuilder(
            context,
            OnlyForUsDatabase::class.java,
        ).allowMainThreadQueries().build()

        try {
            val dao = database.dao()
            val now = System.currentTimeMillis()
            val sourceMedia = File(context.cacheDir, "rollback-source.jpg").apply {
                writeBytes(byteArrayOf(1, 2, 3, 4))
            }
            dao.upsertUserProfile(
                UserProfileEntity(
                    userId = "rollback-user",
                    role = "LYOVA",
                    coupleId = "rollback-couple",
                    displayName = "Лёва",
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            dao.upsertMemory(
                MemoryEntity(
                    id = "rollback-memory",
                    coupleId = "rollback-couple",
                    authorUid = "rollback-user",
                    author = "Лёва",
                    memberUidsCsv = "rollback-user",
                    title = "Rollback",
                    story = "Restore rollback test",
                    epochDay = 20001L,
                    photoRemoteName = "mem_rollback.jpg",
                    localPhotoPath = sourceMedia.absolutePath,
                    revision = 1L,
                    createdAt = now,
                    updatedAt = now,
                ),
            )

            val originalArchive = File(context.cacheDir, "rollback-original.zip")
            val manager = CoupleBackupManager(context, database, ::portableRename)
            assertTrue(manager.exportTo(Uri.fromFile(originalArchive)).isSuccess)

            val invalidArchive = File(context.cacheDir, "rollback-invalid.zip")
            rewriteBackupWithDuplicateUserProfile(originalArchive, invalidArchive)

            val mediaDir = File(context.filesDir, "memories").apply { mkdirs() }
            val existingMedia = File(mediaDir, "mem_rollback.jpg").apply {
                writeBytes(byteArrayOf(9, 9, 9))
            }

            val result = manager.restoreFrom(Uri.fromFile(invalidArchive))

            assertTrue(result.isFailure)
            assertNotNull(dao.getUserProfile("rollback-user"))
            assertTrue(existingMedia.isFile)
            assertEquals(byteArrayOf(9, 9, 9).toList(), existingMedia.readBytes().toList())
        } finally {
            database.close()
        }
    }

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
            val manager = CoupleBackupManager(context, database, ::portableRename)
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

    private fun rewriteBackupWithDuplicateUserProfile(source: File, destination: File) {
        val entries = linkedMapOf<String, ByteArray>()
        ZipInputStream(source.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entries[entry.name] = zip.readBytes()
                zip.closeEntry()
            }
        }

        val manifestBytes = entries["manifest.json"] ?: error("backup lacks manifest")
        val manifest = JSONObject(manifestBytes.toString(Charsets.UTF_8))
        val dataBytes = entries["data.json"] ?: error("backup lacks data")
        val data = JSONObject(dataBytes.toString(Charsets.UTF_8))
        val userProfiles = data.getJSONObject("tables").getJSONObject("user_profiles")
        val rows = userProfiles.getJSONArray("rows")
        if (rows.length() > 0) {
            rows.put(rows.getJSONArray(0))
        }
        val updatedData = data.toString().toByteArray(Charsets.UTF_8)
        manifest.put("dataSha256", sha256(updatedData))
        entries["data.json"] = updatedData
        entries["manifest.json"] = manifest.toString().toByteArray(Charsets.UTF_8)

        ZipOutputStream(destination.outputStream()).use { zip ->
            entries.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private fun portableRename(source: File, destination: File) {
        require(source.renameTo(destination)) {
            "Не удалось заменить ${destination.name}"
        }
    }
}
