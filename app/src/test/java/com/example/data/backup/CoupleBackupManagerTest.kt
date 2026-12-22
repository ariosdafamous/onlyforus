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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONObject
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CoupleBackupManagerTest {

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
    @Test
    fun failedRestoreDoesNotOverwriteMediaReferencedByCurrentDatabase() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = Room.inMemoryDatabaseBuilder(
            context,
            OnlyForUsDatabase::class.java,
        ).allowMainThreadQueries().build()

        try {
            val dao = database.dao()
            val now = System.currentTimeMillis()
            val sourcePhoto = File(context.cacheDir, "restore_source_photo.jpg").apply {
                writeBytes(byteArrayOf(1, 2, 3, 4))
            }
            dao.upsertMemory(
                MemoryEntity(
                    id = "memory-restore",
                    coupleId = "restore-couple",
                    authorUid = "restore-user",
                    author = "Лёва",
                    memberUidsCsv = "restore-user",
                    title = "Из резервной копии",
                    story = "Архивная запись",
                    epochDay = 20000L,
                    photoRemoteName = "mem_restore.jpg",
                    localPhotoPath = sourcePhoto.absolutePath,
                    revision = 1L,
                    createdAt = now,
                    updatedAt = now,
                ),
            )

            val archive = File(context.cacheDir, "onlyforus-failed-restore.zip")
            val manager = CoupleBackupManager(context, database)
            assertTrue(manager.exportTo(Uri.fromFile(archive)).isSuccess)

            val activePhoto = File(context.filesDir, "memories/mem_restore.jpg").apply {
                parentFile?.mkdirs()
                writeBytes(byteArrayOf(9, 8, 7, 6))
            }
            dao.upsertMemory(
                MemoryEntity(
                    id = "memory-restore",
                    coupleId = "restore-couple",
                    authorUid = "restore-user",
                    author = "Лёва",
                    memberUidsCsv = "restore-user",
                    title = "Текущая запись",
                    story = "Данные до неудачного восстановления",
                    epochDay = 20001L,
                    photoRemoteName = "mem_restore.jpg",
                    localPhotoPath = activePhoto.absolutePath,
                    revision = 2L,
                    createdAt = now,
                    updatedAt = now + 1,
                ),
            )

            val damagedArchive = File(context.cacheDir, "onlyforus-damaged-restore.zip")
            rewriteArchiveWithInvalidMemoryColumn(archive, damagedArchive)

            val result = manager.restoreFrom(Uri.fromFile(damagedArchive))

            assertFalse(result.isSuccess)
            val stillActive = dao.getMemoryById("memory-restore")
            assertEquals("Текущая запись", stillActive?.title)
            assertEquals(activePhoto.absolutePath, stillActive?.localPhotoPath)
            assertTrue(activePhoto.isFile)
            assertEquals(listOf<Byte>(9, 8, 7, 6), activePhoto.readBytes().toList())
        } finally {
            database.close()
        }
    }

    private fun rewriteArchiveWithInvalidMemoryColumn(source: File, destination: File) {
        val entries = linkedMapOf<String, ByteArray>()
        ZipInputStream(source.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entries[entry.name] = zip.readBytes()
                zip.closeEntry()
            }
        }

        val data = JSONObject(entries.getValue("data.json").toString(Charsets.UTF_8))
        val memoryTable = data.getJSONObject("tables").getJSONObject("memories")
        memoryTable.getJSONArray("columns").put(0, "invalid_column")
        val dataBytes = data.toString().toByteArray(Charsets.UTF_8)
        val manifest = JSONObject(entries.getValue("manifest.json").toString(Charsets.UTF_8))
            .put("dataSha256", sha256(dataBytes))

        ZipOutputStream(destination.outputStream()).use { zip ->
            entries.keys.forEach { name ->
                val bytes = when (name) {
                    "data.json" -> dataBytes
                    "manifest.json" -> manifest.toString().toByteArray(Charsets.UTF_8)
                    else -> entries.getValue(name)
                }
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

}
