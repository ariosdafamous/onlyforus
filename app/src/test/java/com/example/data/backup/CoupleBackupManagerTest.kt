package com.example.data.backup

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.MemoryEntity
import com.example.data.local.CoupleSpaceEntity
import com.example.data.local.OnlyForUsDatabase
import com.example.data.local.PendingSyncOpEntity
import com.example.data.local.UserProfileEntity
import com.example.data.migration.PairMigrationState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun installRenameFailureRestoresOriginalAndCleansTemporaryFiles() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = Room.inMemoryDatabaseBuilder(
            context,
            OnlyForUsDatabase::class.java,
        ).allowMainThreadQueries().build()

        try {
            val fixture = createBackupFixture(context, database, "install")
            val mediaDir = File(context.filesDir, "memories").apply { mkdirs() }
            val existingMedia = File(mediaDir, fixture.remoteName).apply {
                writeBytes(fixture.originalBytes)
            }
            val preRestoreCacheEntries = restoreStagingEntries(context)
            var renameCount = 0
            val manager = CoupleBackupManager(context, database) { source, destination ->
                renameCount++
                if (renameCount == 2) error("simulated install rename failure")
                portableRename(source, destination)
            }

            val result = manager.restoreFrom(Uri.fromFile(fixture.archive))

            assertTrue(result.isFailure)
            assertEquals("Лёва", database.dao().getUserProfile(fixture.userId)?.displayName)
            assertEquals(fixture.originalBytes.toList(), File(existingMedia.absolutePath).readBytes().toList())
            assertFalse(mediaRestoreEntries(mediaDir).any { it.name.contains(".rollback-") })
            assertFalse(mediaRestoreEntries(mediaDir).any { it.name.contains(".restore-") })
            assertEquals(preRestoreCacheEntries, restoreStagingEntries(context))
            assertEquals(3, renameCount)
        } finally {
            database.close()
        }
    }

    @Test
    fun rollbackRenameFailurePreservesRecoveryCopyAndReturnsRecoveryError() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = Room.inMemoryDatabaseBuilder(
            context,
            OnlyForUsDatabase::class.java,
        ).allowMainThreadQueries().build()

        try {
            val fixture = createBackupFixture(context, database, "rollback")
            val archiveBytes = fixture.archive.readBytes()
            val mediaDir = File(context.filesDir, "memories").apply { mkdirs() }
            val existingMedia = File(mediaDir, fixture.remoteName).apply {
                writeBytes(fixture.originalBytes)
            }
            val preRestoreCacheEntries = restoreStagingEntries(context)
            var renameCount = 0
            val manager = CoupleBackupManager(context, database) { source, destination ->
                renameCount++
                if (renameCount == 2) error("simulated install rename failure")
                if (renameCount == 3) error("simulated rollback rename failure")
                portableRename(source, destination)
            }

            val result = manager.restoreFrom(Uri.fromFile(fixture.archive))

            assertTrue(result.isFailure)
            assertEquals("Лёва", database.dao().getUserProfile(fixture.userId)?.displayName)
            assertEquals(
                fixture.memoryTitle,
                database.dao().getMemoryById(fixture.memoryId)?.title,
            )
            val recoveryFile = mediaRestoreEntries(mediaDir).single { it.name.contains(".rollback-") }
            assertEquals(fixture.originalBytes.toList(), recoveryFile.readBytes().toList())
            assertFalse(existingMedia.exists())
            assertFalse(mediaRestoreEntries(mediaDir).any { it.name.contains(".restore-") })
            assertEquals(preRestoreCacheEntries, restoreStagingEntries(context))
            assertEquals(3, renameCount)
            val failureMessage = result.exceptionOrNull()?.message.orEmpty()
            assertTrue(failureMessage.contains("откат также не удался"))
            assertTrue(failureMessage.contains(recoveryFile.absolutePath))
            assertTrue(fixture.archive.isFile)
            assertEquals(archiveBytes.toList(), fixture.archive.readBytes().toList())
        } finally {
            database.close()
        }
    }

    @Test
    fun databaseFailureAfterMediaStagingRestoresOriginalMediaAndRoomRows() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = Room.inMemoryDatabaseBuilder(
            context,
            OnlyForUsDatabase::class.java,
        ).allowMainThreadQueries().build()

        try {
            val fixture = createBackupFixture(context, database, "db-failure")
            val invalidArchive = File(context.cacheDir, "rollback-db-invalid.zip")
            rewriteBackupWithDuplicateUserProfile(fixture.archive, invalidArchive)
            val mediaDir = File(context.filesDir, "memories").apply { mkdirs() }
            val existingMedia = File(mediaDir, fixture.remoteName).apply {
                writeBytes(fixture.originalBytes)
            }
            val preRestoreCacheEntries = restoreStagingEntries(context)
            val result = CoupleBackupManager(context, database, ::portableRename)
                .restoreFrom(Uri.fromFile(invalidArchive))

            assertTrue(result.isFailure)
            assertEquals("Лёва", database.dao().getUserProfile(fixture.userId)?.displayName)
            assertEquals(
                fixture.memoryTitle,
                database.dao().getMemoryById(fixture.memoryId)?.title,
            )
            assertTrue(existingMedia.isFile)
            assertEquals(fixture.originalBytes.toList(), existingMedia.readBytes().toList())
            assertFalse(mediaRestoreEntries(mediaDir).any { it.name.contains(".rollback-") })
            assertFalse(mediaRestoreEntries(mediaDir).any { it.name.contains(".restore-") })
            assertEquals(preRestoreCacheEntries, restoreStagingEntries(context))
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

    @Test
    fun version6BackupRestoresIntoVersion7AndPreservesLegacyHugCount() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = Room.inMemoryDatabaseBuilder(
            context,
            OnlyForUsDatabase::class.java,
        ).allowMainThreadQueries().build()

        try {
            val dao = database.dao()
            dao.upsertCoupleSpace(
                CoupleSpaceEntity(
                    id = "legacy-backup-couple",
                    ownerUid = "legacy-owner",
                    memberUidsCsv = "legacy-owner,legacy-partner",
                    startDateEpochDay = null,
                    startDateUpdatedAt = 0L,
                    lyovaMood = null,
                    lyovaStatus = "",
                    lyovaMoodUpdatedAt = 0L,
                    ulyashaMood = null,
                    ulyashaStatus = "",
                    ulyashaMoodUpdatedAt = 0L,
                    hugCount = 7L,
                    lastHugBy = null,
                    lastHugAt = 0L,
                    revision = 1L,
                    createdAt = 1L,
                    updatedAt = 1L,
                ),
            )
            val manager = CoupleBackupManager(context, database, ::portableRename)
            val currentArchive = File(context.cacheDir, "backup-v7-source.zip")
            val legacyArchive = File(context.cacheDir, "backup-v6-legacy.zip")
            assertTrue(manager.exportTo(Uri.fromFile(currentArchive)).isSuccess)
            rewriteBackupAsSchema6(currentArchive, legacyArchive)

            database.openHelper.writableDatabase.execSQL("DELETE FROM couple_spaces")
            val restored = manager.restoreFrom(Uri.fromFile(legacyArchive))

            assertTrue("v6 restore failed: ${restored.exceptionOrNull()?.message}", restored.isSuccess)
            val couple = dao.getCoupleSpace("legacy-backup-couple")!!
            assertEquals(7L, couple.legacyHugCount)
            assertEquals("{}", couple.hugCountersJson)
            assertEquals(7L, couple.hugCount)
        } finally {
            database.close()
        }
    }

    @Test
    fun version4BackupFromApp108RestoresIntoVersion7AndPreservesLegacyHugs() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = Room.inMemoryDatabaseBuilder(
            context,
            OnlyForUsDatabase::class.java,
        ).allowMainThreadQueries().build()

        try {
            val dao = database.dao()
            dao.upsertCoupleSpace(
                CoupleSpaceEntity(
                    id = "v4-backup-couple",
                    ownerUid = "v4-owner",
                    memberUidsCsv = "v4-owner,v4-partner",
                    startDateEpochDay = null,
                    startDateUpdatedAt = 0L,
                    lyovaMood = null,
                    lyovaStatus = "",
                    lyovaMoodUpdatedAt = 0L,
                    ulyashaMood = null,
                    ulyashaStatus = "",
                    ulyashaMoodUpdatedAt = 0L,
                    hugCount = 10L,
                    lastHugBy = null,
                    lastHugAt = 0L,
                    revision = 1L,
                    createdAt = 1L,
                    updatedAt = 1L,
                ),
            )
            val manager = CoupleBackupManager(context, database, ::portableRename)
            val currentArchive = File(context.cacheDir, "backup-v7-v4-source.zip")
            val legacyArchive = File(context.cacheDir, "backup-v4-app108.zip")
            assertTrue(manager.exportTo(Uri.fromFile(currentArchive)).isSuccess)
            rewriteBackupAsSchema4(currentArchive, legacyArchive)

            database.openHelper.writableDatabase.execSQL("DELETE FROM couple_spaces")
            val restored = manager.restoreFrom(Uri.fromFile(legacyArchive))

            assertTrue("v4 restore failed: ${restored.exceptionOrNull()?.message}", restored.isSuccess)
            val couple = dao.getCoupleSpace("v4-backup-couple")!!
            assertEquals(10L, couple.legacyHugCount)
            assertEquals("{}", couple.hugCountersJson)
            assertEquals(10L, couple.hugCount)
            assertEquals("v4-owner", couple.homePhotoAuthorUid)
        } finally {
            database.close()
        }
    }

    @Test
    fun version7BackupRestoresIntoVersion8AsUnknownMigrationState() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = Room.inMemoryDatabaseBuilder(
            context,
            OnlyForUsDatabase::class.java,
        ).allowMainThreadQueries().build()

        try {
            val dao = database.dao()
            dao.upsertCoupleSpace(
                CoupleSpaceEntity(
                    id = "v7-backup-couple",
                    ownerUid = "v7-owner",
                    memberUidsCsv = "v7-owner,v7-partner",
                    startDateEpochDay = null,
                    startDateUpdatedAt = 0L,
                    lyovaMood = null,
                    lyovaStatus = "",
                    lyovaMoodUpdatedAt = 0L,
                    ulyashaMood = null,
                    ulyashaStatus = "",
                    ulyashaMoodUpdatedAt = 0L,
                    hugCount = 12L,
                    lastHugBy = null,
                    lastHugAt = 0L,
                    revision = 1L,
                    createdAt = 1L,
                    updatedAt = 1L,
                ),
            )
            val manager = CoupleBackupManager(context, database, ::portableRename)
            val currentArchive = File(context.cacheDir, "backup-v8-source.zip")
            val legacyArchive = File(context.cacheDir, "backup-v7-legacy.zip")
            assertTrue(manager.exportTo(Uri.fromFile(currentArchive)).isSuccess)
            rewriteBackupAsSchema7(currentArchive, legacyArchive)

            database.openHelper.writableDatabase.execSQL("DELETE FROM couple_spaces")
            val restored = manager.restoreFrom(Uri.fromFile(legacyArchive))

            assertTrue("v7 restore failed: ${restored.exceptionOrNull()?.message}", restored.isSuccess)
            val couple = dao.getCoupleSpace("v7-backup-couple")!!
            assertEquals(12L, couple.legacyHugCount)
            assertEquals("{}", couple.hugCountersJson)
            assertEquals(12L, couple.hugCount)
            // Старый архив не доказывает, что перенос не выполнялся.
            assertEquals(PairMigrationState.UNKNOWN, couple.pairMigrationState)
            assertTrue(couple.pairMigrationTargetInstanceId?.isNotBlank() == true)
        } finally {
            database.close()
        }
    }

    @Test
    fun version8BackupPreservesPairMigrationMarkerAndJournal() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = Room.inMemoryDatabaseBuilder(
            context,
            OnlyForUsDatabase::class.java,
        ).allowMainThreadQueries().build()

        try {
            val dao = database.dao()
            dao.upsertCoupleSpace(
                CoupleSpaceEntity(
                    id = "marker-couple",
                    ownerUid = "marker-owner",
                    memberUidsCsv = "marker-owner,marker-partner",
                    startDateEpochDay = null,
                    startDateUpdatedAt = 0L,
                    lyovaMood = null,
                    lyovaStatus = "",
                    lyovaMoodUpdatedAt = 0L,
                    ulyashaMood = null,
                    ulyashaStatus = "",
                    ulyashaMoodUpdatedAt = 0L,
                    hugCount = 9L,
                    lastHugBy = null,
                    lastHugAt = 0L,
                    revision = 1L,
                    createdAt = 1L,
                    updatedAt = 1L,
                    pairMigrationSourceId = "old-space",
                    pairMigrationSourceChecksum = "checksum-1",
                    pairMigrationCompletedAt = 99L,
                    pairMigrationState = PairMigrationState.MERGE_COMMITTED,
                    pairMigrationTargetInstanceId = "instance-1",
                ),
            )
            database.openHelper.writableDatabase.execSQL(
                "INSERT INTO `pair_migration_journal` (" +
                    "`migrationId`, `sourceCoupleId`, `targetCoupleId`, `stage`, `status`, `sourceChecksum`, " +
                    "`notesMerged`, `ideasMerged`, `datesMerged`, `memoriesMerged`, `wishlistMerged`, `gamesMerged`, " +
                    "`conflicts`, `remappedIds`, `outboxRewired`, `mediaPending`, `lastError`, `createdAt`, `updatedAt`) " +
                    "VALUES ('mig-old-space-marker-couple', 'old-space', 'marker-couple', 'RECORDS_MERGED', " +
                    "'IN_PROGRESS', 'checksum-1', 1, 0, 0, 0, 0, 0, 0, 1, 0, 0, NULL, 10, 20)",
            )
            val manager = CoupleBackupManager(context, database, ::portableRename)
            val archive = File(context.cacheDir, "backup-v8-marker.zip")
            assertTrue(manager.exportTo(Uri.fromFile(archive)).isSuccess)

            database.openHelper.writableDatabase.execSQL("DELETE FROM couple_spaces")
            database.openHelper.writableDatabase.execSQL("DELETE FROM pair_migration_journal")
            val restored = manager.restoreFrom(Uri.fromFile(archive))

            assertTrue("v8 restore failed: ${restored.exceptionOrNull()?.message}", restored.isSuccess)
            val couple = dao.getCoupleSpace("marker-couple")!!
            assertEquals("old-space", couple.pairMigrationSourceId)
            assertEquals("checksum-1", couple.pairMigrationSourceChecksum)
            assertEquals(99L, couple.pairMigrationCompletedAt)
            assertEquals(PairMigrationState.MERGE_COMMITTED, couple.pairMigrationState)
            assertEquals("instance-1", couple.pairMigrationTargetInstanceId)
            database.openHelper.readableDatabase
                .query(
                    "SELECT `status` FROM `pair_migration_journal` WHERE `migrationId` = ?",
                    arrayOf("mig-old-space-marker-couple"),
                )
                .use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals("IN_PROGRESS", cursor.getString(0))
                }
        } finally {
            database.close()
        }
    }

    private data class RestoreFixture(
        val archive: File,
        val memoryId: String,
        val memoryTitle: String,
        val originalBytes: ByteArray,
        val remoteName: String,
        val userId: String,
    )

    private suspend fun createBackupFixture(
        context: Context,
        database: OnlyForUsDatabase,
        suffix: String,
    ): RestoreFixture {
        val now = System.currentTimeMillis()
        val userId = "restore-user-$suffix"
        val memoryId = "restore-memory-$suffix"
        val remoteName = "mem_$suffix.jpg"
        val memoryTitle = "Rollback"
        val originalBytes = byteArrayOf(1, 2, 3, 4)
        val sourceMedia = File(context.cacheDir, "restore-source-$suffix.jpg").apply {
            writeBytes(originalBytes)
        }
        database.dao().upsertUserProfile(
            UserProfileEntity(
                userId = userId,
                role = "LYOVA",
                coupleId = "restore-couple-$suffix",
                displayName = "Лёва",
                createdAt = now,
                updatedAt = now,
            ),
        )
        database.dao().upsertMemory(
            MemoryEntity(
                id = memoryId,
                coupleId = "restore-couple-$suffix",
                authorUid = userId,
                author = "Лёва",
                memberUidsCsv = userId,
                title = memoryTitle,
                story = "Restore rollback test",
                epochDay = 20001L,
                photoRemoteName = remoteName,
                localPhotoPath = sourceMedia.absolutePath,
                revision = 1L,
                createdAt = now,
                updatedAt = now,
            ),
        )
        val archive = File(context.cacheDir, "restore-fixture-$suffix.zip")
        val exportResult = CoupleBackupManager(context, database)
            .exportTo(Uri.fromFile(archive))
        require(exportResult.isSuccess) {
            "Could not create fixture archive: ${exportResult.exceptionOrNull()?.message}"
        }
        return RestoreFixture(
            archive = archive,
            memoryId = memoryId,
            memoryTitle = memoryTitle,
            originalBytes = originalBytes,
            remoteName = remoteName,
            userId = userId,
        )
    }

    private fun restoreStagingEntries(context: Context): Set<String> =
        context.cacheDir.listFiles()
            .orEmpty()
            .filter { it.name.startsWith("backup_restore_") }
            .map { it.name }
            .toSet()

    private fun mediaRestoreEntries(directory: File): List<File> =
        directory.listFiles()
            .orEmpty()
            .filter { it.name.contains(".restore-") || it.name.contains(".rollback-") }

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

    private fun rewriteBackupAsSchema6(source: File, destination: File) {
        val entries = linkedMapOf<String, ByteArray>()
        ZipInputStream(source.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entries[entry.name] = zip.readBytes()
                zip.closeEntry()
            }
        }

        val manifest = JSONObject((entries["manifest.json"] ?: error("backup lacks manifest")).toString(Charsets.UTF_8))
        val data = JSONObject((entries["data.json"] ?: error("backup lacks data")).toString(Charsets.UTF_8))
        val coupleSpace = data.getJSONObject("tables").getJSONObject("couple_spaces")
        val columns = coupleSpace.getJSONArray("columns")
        val removeIndices = listOf(
            "hugCountersJson",
            "legacyHugCount",
            "pairMigrationSourceId",
            "pairMigrationSourceChecksum",
            "pairMigrationCompletedAt",
            "pairMigrationState",
            "pairMigrationTargetInstanceId",
        ).map { name ->
            (0 until columns.length()).first { columns.getString(it) == name }
        }.sortedDescending()
        val rows = coupleSpace.getJSONArray("rows")
        for (rowIndex in 0 until rows.length()) {
            val row = rows.getJSONArray(rowIndex)
            removeIndices.forEach { columnIndex -> row.remove(columnIndex) }
        }
        removeIndices.forEach { columnIndex -> columns.remove(columnIndex) }
        data.getJSONObject("tables").remove("pair_migration_journal")

        val updatedData = data.toString().toByteArray(Charsets.UTF_8)
        manifest.put("schemaVersion", 6)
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

    private fun rewriteBackupAsSchema7(source: File, destination: File) {
        val entries = linkedMapOf<String, ByteArray>()
        ZipInputStream(source.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entries[entry.name] = zip.readBytes()
                zip.closeEntry()
            }
        }

        val manifest = JSONObject((entries["manifest.json"] ?: error("backup lacks manifest")).toString(Charsets.UTF_8))
        val data = JSONObject((entries["data.json"] ?: error("backup lacks data")).toString(Charsets.UTF_8))
        val coupleSpace = data.getJSONObject("tables").getJSONObject("couple_spaces")
        val columns = coupleSpace.getJSONArray("columns")
        val removeIndices = listOf(
            "pairMigrationSourceId",
            "pairMigrationSourceChecksum",
            "pairMigrationCompletedAt",
            "pairMigrationState",
            "pairMigrationTargetInstanceId",
        ).map { name ->
            (0 until columns.length()).first { columns.getString(it) == name }
        }.sortedDescending()
        val rows = coupleSpace.getJSONArray("rows")
        for (rowIndex in 0 until rows.length()) {
            val row = rows.getJSONArray(rowIndex)
            removeIndices.forEach { columnIndex -> row.remove(columnIndex) }
        }
        removeIndices.forEach { columnIndex -> columns.remove(columnIndex) }
        data.getJSONObject("tables").remove("pair_migration_journal")

        val updatedData = data.toString().toByteArray(Charsets.UTF_8)
        manifest.put("schemaVersion", 7)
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

    private fun rewriteBackupAsSchema4(source: File, destination: File) {
        val entries = linkedMapOf<String, ByteArray>()
        ZipInputStream(source.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entries[entry.name] = zip.readBytes()
                zip.closeEntry()
            }
        }

        val manifest = JSONObject((entries["manifest.json"] ?: error("backup lacks manifest")).toString(Charsets.UTF_8))
        val data = JSONObject((entries["data.json"] ?: error("backup lacks data")).toString(Charsets.UTF_8))
        val coupleSpace = data.getJSONObject("tables").getJSONObject("couple_spaces")
        val columns = coupleSpace.getJSONArray("columns")
        val removeIndices = listOf(
            "homePhotoRevision",
            "homePhotoAuthorUid",
            "hugCountersJson",
            "legacyHugCount",
            "pairMigrationSourceId",
            "pairMigrationSourceChecksum",
            "pairMigrationCompletedAt",
            "pairMigrationState",
            "pairMigrationTargetInstanceId",
        ).map { name ->
            (0 until columns.length()).first { columns.getString(it) == name }
        }.sortedDescending()
        val rows = coupleSpace.getJSONArray("rows")
        for (rowIndex in 0 until rows.length()) {
            val row = rows.getJSONArray(rowIndex)
            removeIndices.forEach { columnIndex -> row.remove(columnIndex) }
        }
        removeIndices.forEach { columnIndex -> columns.remove(columnIndex) }
        data.getJSONObject("tables").remove("pair_migration_journal")

        val updatedData = data.toString().toByteArray(Charsets.UTF_8)
        manifest.put("schemaVersion", 4)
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
