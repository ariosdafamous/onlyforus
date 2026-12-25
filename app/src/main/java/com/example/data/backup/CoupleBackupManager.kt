package com.example.data.backup

import android.content.Context
import android.net.Uri
import android.system.Os
import android.util.Base64
import android.util.Log
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.local.OnlyForUsDatabase
import com.example.data.migration.PairMigrationState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Portable, versioned backup of app-owned Room tables and locally cached memory photos.
 * Authentication tokens and AI keys are deliberately excluded.
 */
class CoupleBackupManager(
    private val context: Context,
    private val database: OnlyForUsDatabase,
    private val renameFile: (File, File) -> Unit = { source, destination ->
        Os.rename(source.absolutePath, destination.absolutePath)
    },
) {
    private data class MediaRestore(
        val destination: File,
        val rollbackFile: File?,
        val installFile: File,
        var state: MediaRestoreState = MediaRestoreState.PREPARED,
    )

    private enum class MediaRestoreState {
        PREPARED,
        ORIGINAL_MOVED,
        INSTALLED,
        ROLLED_BACK,
        COMMITTED,
    }

    private class RestoreRollbackException(
        message: String,
        cause: Throwable,
    ) : IllegalStateException(message, cause)

    private val legacyTableNames = listOf(
        "user_profiles",
        "couple_spaces",
        "love_notes",
        "date_ideas",
        "special_dates",
        "memories",
        "wishlist_items",
        "games",
        "pending_sync_ops",
        "processed_events",
    )
    // Журнал переноса пары появился в Room v8; в архивах старых версий его нет.
    private val tableNames = legacyTableNames + "pair_migration_journal"

    suspend fun exportTo(uri: Uri): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val db = database.openHelper.writableDatabase
            val mediaFiles = linkedMapOf<String, File>()
            val data = JSONObject()
            val schemaVersion: Int

            db.beginTransaction()
            try {
                schemaVersion = db.version
                val tables = JSONObject()
                tableNames.forEach { table ->
                    val rows = JSONArray()
                    val columns = JSONArray()
                    db.query("SELECT * FROM `$table`").use { cursor ->
                        val names = cursor.columnNames
                        names.forEach(columns::put)
                        val pathColumn = when (table) {
                            "memories" -> "localPhotoPath"
                            "pending_sync_ops" -> "photoLocalPath"
                            "couple_spaces" -> "homePhotoLocalPath"
                            else -> null
                        }
                        val pathIndex = pathColumn?.let(cursor::getColumnIndex) ?: -1
                        val remoteNameIndex = when (table) {
                            "memories", "pending_sync_ops" -> cursor.getColumnIndex("photoRemoteName")
                            "couple_spaces" -> cursor.getColumnIndex("homePhotoRemoteName")
                            else -> -1
                        }

                        while (cursor.moveToNext()) {
                            val row = JSONArray()
                            for (index in names.indices) {
                                if (index == pathIndex) {
                                    val path = if (cursor.isNull(index)) null else cursor.getString(index)
                                    val remoteName = if (remoteNameIndex >= 0 && !cursor.isNull(remoteNameIndex)) {
                                        cursor.getString(remoteNameIndex)
                                    } else {
                                        null
                                    }
                                    val safeName = remoteName?.takeIf {
                                        it.matches(Regex("[A-Za-z0-9._-]{4,120}"))
                                    }
                                    val file = path?.let(::File)
                                    if (table == "pending_sync_ops" && !remoteName.isNullOrBlank()) {
                                        require(safeName != null && file?.isFile == true) {
                                            "В очереди есть фотография для отправки, но её локальный файл недоступен. Сначала восстановите фото или завершите синхронизацию."
                                        }
                                    }
                                    if (table == "couple_spaces" && !remoteName.isNullOrBlank()) {
                                        require(safeName != null && file?.isFile == true) {
                                            "Общая фотография ещё не загружена на устройство. Сначала выполните синхронизацию, затем создайте резервную копию."
                                        }
                                    }
                                    if (table in setOf("memories", "couple_spaces") && !path.isNullOrBlank()) {
                                        require(safeName != null && file?.isFile == true) {
                                            "Не удалось включить фотографию в резервную копию."
                                        }
                                    }
                                    if (safeName != null && file?.isFile == true) {
                                        mediaFiles["media/$safeName"] = file
                                    }
                                    row.put(JSONObject.NULL)
                                } else {
                                    row.put(readCell(cursor, index))
                                }
                            }
                            rows.put(row)
                        }
                    }
                    tables.put(table, JSONObject().put("columns", columns).put("rows", rows))
                }
                data.put("tables", tables)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }

            val distinctMedia = mediaFiles.values.distinct()
            require(distinctMedia.all { it.length() <= MAX_MEDIA_FILE_BYTES }) {
                "Одна из фотографий превышает допустимый размер резервной копии."
            }
            require(distinctMedia.sumOf { it.length() } <= MAX_TOTAL_MEDIA_BYTES) {
                "Общий размер фотографий превышает допустимый размер резервной копии."
            }

            val dataBytes = data.toString().toByteArray(Charsets.UTF_8)
            val manifest = JSONObject()
                .put("formatVersion", FORMAT_VERSION)
                .put("schemaVersion", schemaVersion)
                .put("createdAt", System.currentTimeMillis())
                .put("dataSha256", sha256(dataBytes))
                .put("mediaCount", mediaFiles.size)

            context.contentResolver.openOutputStream(uri, "wt")?.use { output ->
                ZipOutputStream(output).use { zip ->
                    zip.putNextEntry(ZipEntry("manifest.json"))
                    zip.write(manifest.toString().toByteArray(Charsets.UTF_8))
                    zip.closeEntry()

                    zip.putNextEntry(ZipEntry("data.json"))
                    zip.write(dataBytes)
                    zip.closeEntry()

                    mediaFiles.forEach { (entryName, file) ->
                        zip.putNextEntry(ZipEntry(entryName))
                        FileInputStream(file).use { it.copyTo(zip) }
                        zip.closeEntry()
                    }
                }
            } ?: error("Не удалось создать файл резервной копии")
            Result.success(Unit)
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    suspend fun restoreFrom(uri: Uri): Result<Unit> = withContext(Dispatchers.IO) {
        val stagedMedia = linkedMapOf<String, File>()
        val stagingDir = File(context.cacheDir, "backup_restore_${System.currentTimeMillis()}")
        val installedMedia = mutableListOf<MediaRestore>()
        try {
            stagingDir.mkdirs()
            var manifest: JSONObject? = null
            var dataBytes: ByteArray? = null
            var totalMediaBytes = 0L

            context.contentResolver.openInputStream(uri)?.use { input ->
                ZipInputStream(input).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        when {
                            entry.name == "manifest.json" -> {
                                manifest = JSONObject(readBounded(zip, MAX_DATA_BYTES).toString(Charsets.UTF_8))
                            }
                            entry.name == "data.json" -> {
                                dataBytes = readBounded(zip, MAX_DATA_BYTES)
                            }
                            entry.name.startsWith("media/") && !entry.isDirectory -> {
                                val remoteName = entry.name.removePrefix("media/")
                                require(remoteName.matches(Regex("[A-Za-z0-9._-]{4,120}"))) { "Недопустимое имя файла в архиве" }
                                val bytes = readBounded(zip, MAX_MEDIA_FILE_BYTES)
                                totalMediaBytes += bytes.size
                                require(totalMediaBytes <= MAX_TOTAL_MEDIA_BYTES) { "Архив с фотографиями слишком большой" }
                                val staged = File(stagingDir, "${stagedMedia.size}.bin")
                                staged.writeBytes(bytes)
                                stagedMedia[remoteName] = staged
                            }
                        }
                        zip.closeEntry()
                    }
                }
            } ?: error("Не удалось открыть файл резервной копии")

            val backupManifest = manifest ?: error("В архиве отсутствует manifest.json")
            val payload = dataBytes ?: error("В архиве отсутствует data.json")
            require(backupManifest.optInt("formatVersion") == FORMAT_VERSION) { "Неподдерживаемый формат резервной копии" }
            require(backupManifest.optString("dataSha256") == sha256(payload)) { "Контрольная сумма не совпадает. Архив повреждён." }
            require(backupManifest.optInt("mediaCount", -1) == stagedMedia.size) { "Не все фотографии резервной копии найдены в архиве." }

            val data = JSONObject(payload.toString(Charsets.UTF_8))
            val tables = data.optJSONObject("tables") ?: error("В архиве нет таблиц приложения")
            val db = database.openHelper.writableDatabase
            val backupSchemaVersion = backupManifest.optInt("schemaVersion", -1)
            require(
                backupSchemaVersion == db.version ||
                    (backupSchemaVersion in 4..7 && db.version == 8),
            ) {
                "Резервная копия создана для другой версии базы данных. Обновите приложение или используйте совместимую копию."
            }
            val legacyBackup = backupSchemaVersion < db.version
            if (legacyBackup) {
                // Архив старой версии не содержит журнал переноса пары.
                tables.remove("pair_migration_journal")
            }
            val requiredTables = if (legacyBackup) legacyTableNames else tableNames
            require(requiredTables.all { tables.has(it) } && tables.length() == requiredTables.size) {
                "В резервной копии отсутствуют обязательные таблицы"
            }

            if (legacyBackup) {
                migrateBackupSchemaTo8(
                    tables,
                    getTableColumns(db, "couple_spaces"),
                    getTableColumns(db, "pair_migration_journal"),
                    backupSchemaVersion,
                )
            }

            val tablePayloads = mutableMapOf<String, JSONObject>()
            tableNames.forEach { table ->
                val tableData = tables.getJSONObject(table)
                val columns = tableData.getJSONArray("columns")
                val rows = tableData.getJSONArray("rows")
                val actualColumns = getTableColumns(db, table)
                val backupColumns = (0 until columns.length()).map { columns.getString(it) }
                require(backupColumns == actualColumns) { "Структура таблицы $table не совпадает с текущей версией приложения" }
                for (rowIndex in 0 until rows.length()) {
                    val values = rows.getJSONArray(rowIndex)
                    require(values.length() == backupColumns.size) { "Повреждена строка таблицы $table" }
                }
                tablePayloads[table] = tableData
            }

            val restoredMediaPaths = linkedMapOf<String, String>()
            var transactionCommitted = false
            try {
                stagedMedia.forEach { (remoteName, staged) ->
                    val directory = if (remoteName.startsWith("home_")) "home_photo" else "memories"
                    val targetDir = File(context.filesDir, directory).apply { mkdirs() }
                    val destination = File(targetDir, remoteName)
                    val installToken = UUID.randomUUID().toString()
                    val installFile = File(targetDir, ".$remoteName.restore-$installToken")
                    val rollbackFile = if (destination.exists()) {
                        File(targetDir, ".$remoteName.rollback-$installToken")
                    } else null
                    val restore = MediaRestore(destination, rollbackFile, installFile)
                    installedMedia += restore

                    staged.copyTo(installFile, overwrite = false)
                    if (rollbackFile != null) {
                        renameFile(destination, rollbackFile)
                        restore.state = MediaRestoreState.ORIGINAL_MOVED
                    }
                    renameFile(installFile, destination)
                    restore.state = MediaRestoreState.INSTALLED
                    restoredMediaPaths[remoteName] = destination.absolutePath
                }

                db.beginTransaction()
                tableNames.asReversed().forEach { table ->
                    db.execSQL("DELETE FROM `$table`")
                }

                tableNames.forEach { table ->
                    val tableData = tablePayloads.getValue(table)
                    val columns = tableData.getJSONArray("columns")
                    val rows = tableData.getJSONArray("rows")
                    val actualColumns = getTableColumns(db, table)
                    val backupColumns = (0 until columns.length()).map { columns.getString(it) }
                    require(backupColumns == actualColumns) { "Структура таблицы $table не совпадает с текущей версией приложения" }

                    val quotedColumns = backupColumns.joinToString(",") { "`$it`" }
                    val placeholders = backupColumns.joinToString(",") { "?" }
                    val sql = "INSERT INTO `$table` ($quotedColumns) VALUES ($placeholders)"
                    for (rowIndex in 0 until rows.length()) {
                        val row = rows.getJSONArray(rowIndex)
                        require(row.length() == backupColumns.size) { "Повреждена строка таблицы $table" }
                        val args = Array<Any?>(row.length()) { index -> decodeCell(row.get(index)) }
                        db.execSQL(sql, args)
                    }
                }

                restoredMediaPaths.forEach { (remoteName, path) ->
                    if (remoteName.startsWith("home_")) {
                        db.execSQL("UPDATE couple_spaces SET homePhotoLocalPath = ? WHERE homePhotoRemoteName = ?", arrayOf(path, remoteName))
                    } else {
                        db.execSQL("UPDATE memories SET localPhotoPath = ? WHERE photoRemoteName = ?", arrayOf(path, remoteName))
                        db.execSQL("UPDATE pending_sync_ops SET photoLocalPath = ? WHERE photoRemoteName = ?", arrayOf(path, remoteName))
                    }
                }
                db.setTransactionSuccessful()
                transactionCommitted = true
            } catch (error: Exception) {
                throw error
            } finally {
                if (db.inTransaction()) db.endTransaction()
            }

            if (transactionCommitted) {
                installedMedia.forEach { restore ->
                    restore.rollbackFile?.delete()
                    restore.installFile.delete()
                    restore.state = MediaRestoreState.COMMITTED
                }
            }

            stagingDir.deleteRecursively()
            Result.success(Unit)
        } catch (error: Exception) {
            val rollbackErrors = rollbackMedia(installedMedia)
            stagingDir.deleteRecursively()
            if (rollbackErrors.isEmpty()) {
                Result.failure(error)
            } else {
                val recoveryFiles = rollbackErrors.mapNotNull { it.recoveryFile?.absolutePath }
                    .distinct()
                    .joinToString()
                val rollbackMessage = rollbackErrors.joinToString("; ") { it.message.orEmpty() }
                Result.failure(
                    RestoreRollbackException(
                        "Восстановление резервной копии завершилось ошибкой, и откат также не удался: " +
                            "$rollbackMessage. Сохранённая копия: $recoveryFiles",
                        error,
                    ),
                )
            }
        }
    }

    private data class MediaRollbackError(
        val message: String,
        val recoveryFile: File?,
    )

    private fun rollbackMedia(installedMedia: List<MediaRestore>): List<MediaRollbackError> {
        val errors = mutableListOf<MediaRollbackError>()
        installedMedia.asReversed().forEach { restore ->
            when (restore.state) {
                MediaRestoreState.PREPARED,
                MediaRestoreState.ROLLED_BACK,
                MediaRestoreState.COMMITTED,
                -> Unit
                MediaRestoreState.ORIGINAL_MOVED -> {
                    val backup = restore.rollbackFile
                    if (backup == null || !backup.isFile) {
                        errors += MediaRollbackError(
                            "Не найдена резервная копия ${restore.destination.name}",
                            backup,
                        )
                    } else {
                        runCatching { renameFile(backup, restore.destination) }
                            .onSuccess { restore.state = MediaRestoreState.ROLLED_BACK }
                            .onFailure { error ->
                                errors += MediaRollbackError(
                                    "Не удалось восстановить ${restore.destination.name}: ${error.message}",
                                    backup,
                                )
                            }
                    }
                }
                MediaRestoreState.INSTALLED -> {
                    val backup = restore.rollbackFile
                    if (backup != null && backup.isFile) {
                        runCatching { renameFile(backup, restore.destination) }
                            .onSuccess { restore.state = MediaRestoreState.ROLLED_BACK }
                            .onFailure { error ->
                                errors += MediaRollbackError(
                                    "Не удалось восстановить ${restore.destination.name}: ${error.message}",
                                    backup,
                                )
                            }
                    } else if (backup == null && restore.destination.delete()) {
                        restore.state = MediaRestoreState.ROLLED_BACK
                    } else {
                        errors += MediaRollbackError(
                            "Не удалось удалить установленный файл ${restore.destination.name}",
                            backup,
                        )
                    }
                }
            }

            if (restore.installFile.exists() && !restore.installFile.delete()) {
                errors += MediaRollbackError(
                    "Не удалось удалить временный файл ${restore.installFile.name}",
                    restore.rollbackFile?.takeIf { it.isFile },
                )
            }
            if (restore.state == MediaRestoreState.ROLLED_BACK) {
                restore.rollbackFile?.delete()
            }
        }
        errors.forEach { error ->
            Log.e("CoupleBackupManager", error.message)
        }
        return errors
    }

    private fun readCell(cursor: android.database.Cursor, index: Int): Any =
        when (cursor.getType(index)) {
            android.database.Cursor.FIELD_TYPE_NULL -> JSONObject.NULL
            android.database.Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(index)
            android.database.Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(index)
            android.database.Cursor.FIELD_TYPE_STRING -> cursor.getString(index)
            android.database.Cursor.FIELD_TYPE_BLOB -> JSONObject().put(
                BLOB_MARKER,
                Base64.encodeToString(cursor.getBlob(index), Base64.NO_WRAP),
            )
            else -> JSONObject.NULL
        }

    private fun decodeCell(value: Any): Any? {
        if (value == JSONObject.NULL) return null
        if (value is JSONObject && value.has(BLOB_MARKER)) {
            return Base64.decode(value.getString(BLOB_MARKER), Base64.NO_WRAP)
        }
        return value
    }

    /**
     * Brings portable backups from Room v4-v7 to the current v8 table shape.
     * v4/v5 lack homePhotoRevision + homePhotoAuthorUid; v4-v6 lack hug counters.
     * Legacy aggregate hugCount remains intact and becomes the unattributed baseline.
     *
     * An old backup cannot prove that a pair-space migration never ran on the device,
     * so every restored space is marked UNKNOWN: automatic migration is blocked and
     * legacy hugs can never be added twice.
     */
    private fun migrateBackupSchemaTo8(
        tables: JSONObject,
        currentCoupleColumns: List<String>,
        currentJournalColumns: List<String>,
        backupSchemaVersion: Int,
    ) {
        val coupleSpace = tables.getJSONObject("couple_spaces")
        val columns = coupleSpace.getJSONArray("columns")
        val originalNames = (0 until columns.length()).map { columns.getString(it) }
        val addedNames = buildList {
            if (backupSchemaVersion <= 5) {
                add("homePhotoRevision")
                add("homePhotoAuthorUid")
            }
            if (backupSchemaVersion <= 6) {
                add("hugCountersJson")
                add("legacyHugCount")
            }
            add("pairMigrationSourceId")
            add("pairMigrationSourceChecksum")
            add("pairMigrationCompletedAt")
            add("pairMigrationState")
            add("pairMigrationTargetInstanceId")
        }
        require(
            "hugCount" in originalNames &&
                addedNames.none { it in originalNames } &&
                (backupSchemaVersion > 5 || ("ownerUid" in originalNames && "homePhotoRemoteName" in originalNames)) &&
                (backupSchemaVersion < 7 || ("hugCountersJson" in originalNames && "legacyHugCount" in originalNames)),
        ) {
            "Структура резервной копии версии $backupSchemaVersion не распознана."
        }

        val hugCountIndex = originalNames.indexOf("hugCount")
        val ownerUidIndex = originalNames.indexOf("ownerUid")
        val rows = coupleSpace.getJSONArray("rows")
        val migratedRows = JSONArray()
        for (rowIndex in 0 until rows.length()) {
            val oldRow = rows.getJSONArray(rowIndex)
            require(oldRow.length() == originalNames.size) {
                "Повреждена строка couple_spaces в резервной копии."
            }
            val migratedRow = JSONArray()
            for (columnIndex in originalNames.indices) migratedRow.put(oldRow.get(columnIndex))
            if (backupSchemaVersion <= 5) {
                migratedRow.put(0L)
                migratedRow.put(oldRow.getString(ownerUidIndex))
            }
            if (backupSchemaVersion <= 6) {
                migratedRow.put("{}")
                migratedRow.put(oldRow.getLong(hugCountIndex).coerceAtLeast(0L))
            }
            migratedRow.put(JSONObject.NULL)
            migratedRow.put(JSONObject.NULL)
            migratedRow.put(0L)
            migratedRow.put(PairMigrationState.UNKNOWN)
            migratedRow.put(UUID.randomUUID().toString())
            migratedRows.put(migratedRow)
        }

        val migratedNames = originalNames + addedNames
        val orderedIndices = currentCoupleColumns.map { name ->
            migratedNames.indexOf(name).also {
                require(it >= 0) { "В резервной копии отсутствует столбец $name." }
            }
        }
        coupleSpace.put("columns", JSONArray(currentCoupleColumns))
        val orderedRows = JSONArray()
        for (rowIndex in 0 until migratedRows.length()) {
            val migratedRow = migratedRows.getJSONArray(rowIndex)
            val orderedRow = JSONArray()
            orderedIndices.forEach { columnIndex -> orderedRow.put(migratedRow.get(columnIndex)) }
            orderedRows.put(orderedRow)
        }
        coupleSpace.put("rows", orderedRows)

        tables.put(
            "pair_migration_journal",
            JSONObject()
                .put("columns", JSONArray(currentJournalColumns))
                .put("rows", JSONArray()),
        )
    }

    private fun getTableColumns(db: SupportSQLiteDatabase, table: String): List<String> =
        db.query("PRAGMA table_info(`$table`)").use { cursor ->
            buildList {
                val nameIndex = cursor.getColumnIndexOrThrow("name")
                while (cursor.moveToNext()) add(cursor.getString(nameIndex))
            }
        }

    private fun readBounded(input: java.io.InputStream, maxBytes: Long): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0L
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            require(total <= maxBytes) { "Файл в архиве превышает допустимый размер" }
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    companion object {
        private const val FORMAT_VERSION = 1
        private const val BLOB_MARKER = "__onlyforus_blob_base64"
        private const val MAX_DATA_BYTES = 50L * 1024L * 1024L
        private const val MAX_MEDIA_FILE_BYTES = 25L * 1024L * 1024L
        private const val MAX_TOTAL_MEDIA_BYTES = 200L * 1024L * 1024L
    }
}
