package com.example.data.backup

import android.content.Context
import android.net.Uri
import android.system.Os
import android.util.Base64
import android.util.Log
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.local.OnlyForUsDatabase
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

    private val tableNames = listOf(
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
            val canUpgradeV6BackupToV7 = backupSchemaVersion == 6 && db.version == 7
            require(backupSchemaVersion == db.version || canUpgradeV6BackupToV7) {
                "Резервная копия создана для другой версии базы данных. Обновите приложение или используйте совместимую копию."
            }
            require(tableNames.all { tables.has(it) } && tables.length() == tableNames.size) {
                "В резервной копии отсутствуют обязательные таблицы"
            }

            val tablePayloads = mutableMapOf<String, JSONObject>()
            tableNames.forEach { table ->
                val tableData = tables.getJSONObject(table)
                val columns = tableData.getJSONArray("columns")
                val rows = tableData.getJSONArray("rows")
                val actualColumns = getTableColumns(db, table)
                val backupColumns = (0 until columns.length()).map { columns.getString(it) }
                if (canUpgradeV6BackupToV7 && table == "couple_spaces") {
                    // Room v7 adds only these two columns. A v6 aggregate cannot be
                    // attributed to either partner, so preserve it as legacy history.
                    val v6Columns = actualColumns.filterNot {
                        it == "hugCountersJson" || it == "legacyHugCount"
                    }
                    require(backupColumns == v6Columns) {
                        "Структура таблицы $table не соответствует резервной копии v6"
                    }
                    val hugCountIndex = backupColumns.indexOf("hugCount")
                    require(hugCountIndex >= 0) { "В резервной копии v6 отсутствует hugCount" }
                    val upgradedRows = JSONArray()
                    for (rowIndex in 0 until rows.length()) {
                        val values = rows.getJSONArray(rowIndex)
                        require(values.length() == backupColumns.size) { "Повреждена строка таблицы $table" }
                        val upgraded = JSONArray()
                        actualColumns.forEach { column ->
                            when (column) {
                                "hugCountersJson" -> upgraded.put("{}")
                                "legacyHugCount" -> upgraded.put(values.get(hugCountIndex))
                                else -> upgraded.put(values.get(backupColumns.indexOf(column)))
                            }
                        }
                        upgradedRows.put(upgraded)
                    }
                    tablePayloads[table] = JSONObject()
                        .put("columns", JSONArray(actualColumns))
                        .put("rows", upgradedRows)
                } else {
                    require(backupColumns == actualColumns) {
                        "Структура таблицы $table не совпадает с текущей версией приложения"
                    }
                    for (rowIndex in 0 until rows.length()) {
                        val values = rows.getJSONArray(rowIndex)
                        require(values.length() == backupColumns.size) { "Повреждена строка таблицы $table" }
                    }
                    tablePayloads[table] = tableData
                }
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
