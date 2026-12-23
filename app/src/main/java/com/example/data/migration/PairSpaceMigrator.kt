package com.example.data.migration

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.HugCounterState
import com.example.data.local.OnlyForUsDao
import com.example.data.local.OnlyForUsDatabase
import com.example.data.local.PendingSyncOpEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

private const val STAGE_PREPARED = "PREPARED"
private const val STAGE_RECORDS_MERGED = "RECORDS_MERGED"
private const val STAGE_OUTBOX_RECONCILED = "OUTBOX_RECONCILED"
private const val STAGE_COMMITTED = "COMMITTED"

private const val STATUS_IN_PROGRESS = "IN_PROGRESS"
private const val STATUS_BLOCKED = "BLOCKED"
private const val STATUS_COMPLETED = "COMPLETED"

private val STAGE_ORDER = listOf(
    STAGE_PREPARED,
    STAGE_RECORDS_MERGED,
    STAGE_OUTBOX_RECONCILED,
    STAGE_COMMITTED,
)

private fun stageIndex(stage: String): Int = STAGE_ORDER.indexOf(stage).let { if (it < 0) 0 else it }

data class MigrationJournal(
    val migrationId: String,
    val sourceCoupleId: String,
    val targetCoupleId: String,
    val stage: String,
    val status: String,
    val sourceChecksum: String,
    val notesMerged: Int,
    val ideasMerged: Int,
    val datesMerged: Int,
    val memoriesMerged: Int,
    val wishlistMerged: Int,
    val gamesMerged: Int,
    val conflicts: Int,
    val remappedIds: Int,
    val outboxRewired: Int,
    val mediaPending: Int,
    val lastError: String?,
    val createdAt: Long,
    val updatedAt: Long,
)

data class PairMigrationResult(
    val success: Boolean,
    val stage: String,
    val message: String,
    val journal: MigrationJournal?,
)

private class MergeStats {
    var notes = 0
    var ideas = 0
    var dates = 0
    var memories = 0
    var wishlist = 0
    var games = 0
    var conflicts = 0
    var remapped = 0
}

/**
 * Moves records from one local couple space into another without touching the source space.
 *
 * Records in the destination get deterministic new IDs ([migratedId]) because Room tables use
 * the record id alone as a primary key: writing the source id into the destination would
 * overwrite the source row and destroy the source space. Retrying is idempotent: the same
 * deterministic IDs are reused and already existing destination rows are skipped.
 *
 * The journal is stored in a dedicated SQLite table and advanced after every stage, so an
 * interrupted run resumes from the last committed stage.
 */
class PairSpaceMigrator(
    private val database: OnlyForUsDatabase,
    private val dao: OnlyForUsDao,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {

    suspend fun migrate(sourceCoupleId: String, targetCoupleId: String): PairMigrationResult =
        withContext(Dispatchers.IO) {
            val sourceId = sourceCoupleId.trim()
            val targetId = targetCoupleId.trim()
            if (sourceId.isBlank() || targetId.isBlank()) {
                return@withContext PairMigrationResult(false, STAGE_PREPARED, "Не указан код пространства", null)
            }
            if (sourceId == targetId) {
                return@withContext PairMigrationResult(false, STAGE_PREPARED, "Исходное и целевое пространство совпадают", null)
            }
            val sourceSpace = dao.getCoupleSpace(sourceId)
            if (sourceSpace == null) {
                return@withContext PairMigrationResult(false, STAGE_PREPARED, "Исходное пространство не найдено", null)
            }
            val targetSpace = dao.getCoupleSpace(targetId)
            if (targetSpace == null) {
                return@withContext PairMigrationResult(false, STAGE_PREPARED, "Целевое пространство не найдено", null)
            }

            val now = nowMs()
            val sqlite = database.openHelper.writableDatabase
            ensureJournalTable(sqlite)
            val migrationId = "mig-$sourceId-$targetId"
            val existing = readJournal(sqlite, migrationId)
            if (existing?.status == STATUS_COMPLETED) {
                return@withContext PairMigrationResult(true, existing.stage, "Перенос уже завершён", existing)
            }

            var journal = existing ?: MigrationJournal(
                migrationId = migrationId,
                sourceCoupleId = sourceId,
                targetCoupleId = targetId,
                stage = STAGE_PREPARED,
                status = STATUS_IN_PROGRESS,
                sourceChecksum = sourceChecksum(sourceId),
                notesMerged = 0,
                ideasMerged = 0,
                datesMerged = 0,
                memoriesMerged = 0,
                wishlistMerged = 0,
                gamesMerged = 0,
                conflicts = 0,
                remappedIds = 0,
                outboxRewired = 0,
                mediaPending = 0,
                lastError = null,
                createdAt = now,
                updatedAt = now,
            )
            writeJournal(sqlite, journal)

            if (stageIndex(journal.stage) < stageIndex(STAGE_RECORDS_MERGED)) {
                val stats = MergeStats()
                database.withTransaction {
                    mergeRecords(sourceId, targetId, stats)
                    mergeHugCounters(targetId, sourceId, now)
                    journal = journal.copy(
                        stage = STAGE_RECORDS_MERGED,
                        status = STATUS_IN_PROGRESS,
                        notesMerged = stats.notes,
                        ideasMerged = stats.ideas,
                        datesMerged = stats.dates,
                        memoriesMerged = stats.memories,
                        wishlistMerged = stats.wishlist,
                        gamesMerged = stats.games,
                        conflicts = stats.conflicts,
                        remappedIds = stats.remapped,
                        lastError = null,
                        updatedAt = nowMs(),
                    )
                    writeJournal(sqlite, journal)
                }
            }

            val mediaPending = countUnavailableMedia(sourceId)
            if (mediaPending > 0) {
                journal = journal.copy(
                    mediaPending = mediaPending,
                    status = STATUS_BLOCKED,
                    lastError = "Недоступно фото исходного пространства: $mediaPending. Перенос не завершён.",
                    updatedAt = nowMs(),
                )
                writeJournal(sqlite, journal)
                return@withContext PairMigrationResult(false, journal.stage, journal.lastError ?: "", journal)
            }

            if (stageIndex(journal.stage) < stageIndex(STAGE_OUTBOX_RECONCILED)) {
                val rewired = reconcileOutbox(sourceId, targetId)
                journal = journal.copy(
                    stage = STAGE_OUTBOX_RECONCILED,
                    status = STATUS_IN_PROGRESS,
                    outboxRewired = rewired,
                    mediaPending = 0,
                    lastError = null,
                    updatedAt = nowMs(),
                )
                writeJournal(sqlite, journal)
            }

            val verificationError = verifyCounts(sourceId, targetId)
            if (verificationError != null) {
                journal = journal.copy(
                    status = STATUS_BLOCKED,
                    lastError = verificationError,
                    updatedAt = nowMs(),
                )
                writeJournal(sqlite, journal)
                return@withContext PairMigrationResult(false, journal.stage, verificationError, journal)
            }

            journal = journal.copy(
                stage = STAGE_COMMITTED,
                status = STATUS_COMPLETED,
                lastError = null,
                updatedAt = nowMs(),
            )
            writeJournal(sqlite, journal)
            PairMigrationResult(true, journal.stage, "Перенос завершён", journal)
        }

    private suspend fun mergeRecords(sourceId: String, targetId: String, stats: MergeStats) {
        dao.getAllNotesForMigration(sourceId).forEach { src ->
            val newId = migratedId(src.id, sourceId)
            if (dao.getNoteById(newId) == null) {
                dao.upsertNote(src.copy(id = newId, coupleId = targetId))
                stats.notes++
            }
            stats.remapped++
        }
        dao.getAllIdeasForMigration(sourceId).forEach { src ->
            val newId = migratedId(src.id, sourceId)
            if (dao.getIdeaById(newId) == null) {
                dao.upsertIdea(src.copy(id = newId, coupleId = targetId))
                stats.ideas++
            }
            stats.remapped++
        }
        dao.getAllSpecialDatesForMigration(sourceId).forEach { src ->
            val newId = migratedId(src.id, sourceId)
            if (dao.getSpecialDateById(newId) == null) {
                dao.upsertSpecialDate(src.copy(id = newId, coupleId = targetId))
                stats.dates++
            }
            stats.remapped++
        }
        dao.getAllMemoriesForMigration(sourceId).forEach { src ->
            val newId = migratedId(src.id, sourceId)
            if (dao.getMemoryById(newId) == null) {
                dao.upsertMemory(src.copy(id = newId, coupleId = targetId))
                stats.memories++
            }
            stats.remapped++
        }
        dao.getAllWishlistItemsForMigration(sourceId).forEach { src ->
            val newId = migratedId(src.id, sourceId)
            if (dao.getWishlistItemById(newId) == null) {
                dao.upsertWishlistItem(src.copy(id = newId, coupleId = targetId))
                stats.wishlist++
            }
            stats.remapped++
        }
        dao.getAllGamesForMigration(sourceId).forEach { src ->
            val newId = migratedId(src.id, sourceId)
            if (dao.getGameById(newId) == null) {
                dao.upsertGame(src.copy(id = newId, coupleId = targetId))
                stats.games++
            }
            stats.remapped++
        }
    }

    private suspend fun mergeHugCounters(targetId: String, sourceId: String, now: Long) {
        val target = dao.getCoupleSpace(targetId) ?: return
        val source = dao.getCoupleSpace(sourceId) ?: return
        val mergedCounters = HugCounterState.mergeFromSeparateSpace(
            target.hugCountersJson,
            source.hugCountersJson,
            sourceId,
        )
        val legacy = target.legacyHugCount + source.legacyHugCount
        dao.upsertCoupleSpace(
            target.copy(
                hugCountersJson = mergedCounters,
                legacyHugCount = legacy,
                hugCount = legacy + HugCounterState.total(mergedCounters),
                lastHugBy = if (source.lastHugAt > target.lastHugAt) source.lastHugBy else target.lastHugBy,
                lastHugAt = maxOf(target.lastHugAt, source.lastHugAt),
                updatedAt = maxOf(target.updatedAt, source.updatedAt, now),
                revision = maxOf(target.revision, source.revision) + 1L,
            ),
        )
    }

    private suspend fun countUnavailableMedia(sourceId: String): Int {
        var pending = 0
        fun available(path: String?): Boolean = path != null && File(path).isFile
        dao.getAllMemoriesForMigration(sourceId).forEach { memory ->
            if (!memory.photoRemoteName.isNullOrBlank() || !memory.localPhotoPath.isNullOrBlank()) {
                if (!available(memory.localPhotoPath)) pending++
            }
        }
        val space = dao.getCoupleSpace(sourceId)
        if (space != null &&
            (!space.homePhotoRemoteName.isNullOrBlank() || !space.homePhotoLocalPath.isNullOrBlank()) &&
            !available(space.homePhotoLocalPath)
        ) {
            pending++
        }
        return pending
    }

    private suspend fun reconcileOutbox(sourceId: String, targetId: String): Int {
        val ops = dao.getPendingOps(sourceId)
        var count = 0
        for (op in ops) {
            val newOpId = migratedOpId(op.opId, sourceId)
            val coupleLevel = op.entityType == "COUPLE" || op.entityType == "HUG"
            val newEntityId = if (coupleLevel) targetId else migratedId(op.entityId, sourceId)
            dao.enqueueOp(
                op.copy(
                    opId = newOpId,
                    coupleId = targetId,
                    entityId = newEntityId,
                    payloadJson = rewritePayload(op, newOpId, newEntityId),
                ),
            )
            count++
        }
        return count
    }

    private fun rewritePayload(op: PendingSyncOpEntity, newOpId: String, newEntityId: String): String {
        val json = runCatching { JSONObject(op.payloadJson) }.getOrNull() ?: return op.payloadJson
        json.put("opId", newOpId)
        val data = json.optJSONObject("data")
        if (data != null && data.has("id")) {
            data.put("id", newEntityId)
        }
        return json.toString()
    }

    private suspend fun verifyCounts(sourceId: String, targetId: String): String? {
        val checks = listOf(
            "заметки" to (dao.countAllNotes(targetId) >= dao.countAllNotes(sourceId)),
            "идеи" to (dao.countAllIdeas(targetId) >= dao.countAllIdeas(sourceId)),
            "даты" to (dao.countAllSpecialDates(targetId) >= dao.countAllSpecialDates(sourceId)),
            "воспоминания" to (dao.getAllMemoriesForMigration(targetId).size >= dao.getAllMemoriesForMigration(sourceId).size),
            "желания" to (dao.countAllWishlistItems(targetId) >= dao.countAllWishlistItems(sourceId)),
            "игры" to (dao.countAllGames(targetId) >= dao.countAllGames(sourceId)),
        )
        val failed = checks.filter { !it.second }.map { it.first }
        return if (failed.isEmpty()) null else "Проверка не пройдена: не хватает записей в целевом пространстве (${failed.joinToString(", ")})"
    }

    private suspend fun sourceChecksum(sourceId: String): String {
        val parts = listOf(
            dao.countAllNotes(sourceId),
            dao.countAllIdeas(sourceId),
            dao.countAllSpecialDates(sourceId),
            dao.getAllMemoriesForMigration(sourceId).size,
            dao.countAllWishlistItems(sourceId),
            dao.countAllGames(sourceId),
            dao.getPendingOps(sourceId).size,
        ).joinToString(":")
        return sha256(parts).take(32)
    }

    private fun migratedId(id: String, sourceCoupleId: String): String {
        val suffix = sha256("$sourceCoupleId:$id").take(12)
        return "$id-mig-$suffix"
    }

    private fun migratedOpId(opId: String, sourceCoupleId: String): String =
        "mig_" + sha256("$sourceCoupleId:$opId").take(16)

    private fun sha256(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun ensureJournalTable(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `pair_migration_journal` (" +
                "`migrationId` TEXT NOT NULL PRIMARY KEY, " +
                "`sourceCoupleId` TEXT NOT NULL, " +
                "`targetCoupleId` TEXT NOT NULL, " +
                "`stage` TEXT NOT NULL, " +
                "`status` TEXT NOT NULL, " +
                "`sourceChecksum` TEXT NOT NULL, " +
                "`notesMerged` INTEGER NOT NULL, " +
                "`ideasMerged` INTEGER NOT NULL, " +
                "`datesMerged` INTEGER NOT NULL, " +
                "`memoriesMerged` INTEGER NOT NULL, " +
                "`wishlistMerged` INTEGER NOT NULL, " +
                "`gamesMerged` INTEGER NOT NULL, " +
                "`conflicts` INTEGER NOT NULL, " +
                "`remappedIds` INTEGER NOT NULL, " +
                "`outboxRewired` INTEGER NOT NULL, " +
                "`mediaPending` INTEGER NOT NULL, " +
                "`lastError` TEXT, " +
                "`createdAt` INTEGER NOT NULL, " +
                "`updatedAt` INTEGER NOT NULL)",
        )
    }

    private fun readJournal(db: SupportSQLiteDatabase, migrationId: String): MigrationJournal? {
        db.query(
            "SELECT * FROM `pair_migration_journal` WHERE `migrationId` = ? LIMIT 1",
            arrayOf(migrationId),
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            fun text(name: String): String = cursor.getString(cursor.getColumnIndexOrThrow(name)) ?: ""
            fun int(name: String): Int = cursor.getInt(cursor.getColumnIndexOrThrow(name))
            val errorIndex = cursor.getColumnIndexOrThrow("lastError")
            return MigrationJournal(
                migrationId = text("migrationId"),
                sourceCoupleId = text("sourceCoupleId"),
                targetCoupleId = text("targetCoupleId"),
                stage = text("stage"),
                status = text("status"),
                sourceChecksum = text("sourceChecksum"),
                notesMerged = int("notesMerged"),
                ideasMerged = int("ideasMerged"),
                datesMerged = int("datesMerged"),
                memoriesMerged = int("memoriesMerged"),
                wishlistMerged = int("wishlistMerged"),
                gamesMerged = int("gamesMerged"),
                conflicts = int("conflicts"),
                remappedIds = int("remappedIds"),
                outboxRewired = int("outboxRewired"),
                mediaPending = int("mediaPending"),
                lastError = if (cursor.isNull(errorIndex)) null else cursor.getString(errorIndex),
                createdAt = cursor.getLong(cursor.getColumnIndexOrThrow("createdAt")),
                updatedAt = cursor.getLong(cursor.getColumnIndexOrThrow("updatedAt")),
            )
        }
    }

    private fun writeJournal(db: SupportSQLiteDatabase, journal: MigrationJournal) {
        val values = ContentValues().apply {
            put("migrationId", journal.migrationId)
            put("sourceCoupleId", journal.sourceCoupleId)
            put("targetCoupleId", journal.targetCoupleId)
            put("stage", journal.stage)
            put("status", journal.status)
            put("sourceChecksum", journal.sourceChecksum)
            put("notesMerged", journal.notesMerged)
            put("ideasMerged", journal.ideasMerged)
            put("datesMerged", journal.datesMerged)
            put("memoriesMerged", journal.memoriesMerged)
            put("wishlistMerged", journal.wishlistMerged)
            put("gamesMerged", journal.gamesMerged)
            put("conflicts", journal.conflicts)
            put("remappedIds", journal.remappedIds)
            put("outboxRewired", journal.outboxRewired)
            put("mediaPending", journal.mediaPending)
            put("lastError", journal.lastError)
            put("createdAt", journal.createdAt)
            put("updatedAt", journal.updatedAt)
        }
        db.insert("pair_migration_journal", SQLiteDatabase.CONFLICT_REPLACE, values)
    }
}
