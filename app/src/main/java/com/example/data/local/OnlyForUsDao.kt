package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface OnlyForUsDao {

    // --- User Profile ---
    @Query("SELECT * FROM user_profiles WHERE userId = :userId LIMIT 1")
    fun observeUserProfile(userId: String): Flow<UserProfileEntity?>

    @Query("SELECT * FROM user_profiles WHERE userId = :userId LIMIT 1")
    suspend fun getUserProfile(userId: String): UserProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertUserProfile(entity: UserProfileEntity)

    // --- Couple Space ---
    @Query("SELECT * FROM couple_spaces WHERE id = :coupleId LIMIT 1")
    fun observeCoupleSpace(coupleId: String): Flow<CoupleSpaceEntity?>

    @Query("SELECT * FROM couple_spaces WHERE id = :coupleId LIMIT 1")
    suspend fun getCoupleSpace(coupleId: String): CoupleSpaceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCoupleSpace(entity: CoupleSpaceEntity)

    @Query(
        "SELECT * FROM couple_spaces " +
            "WHERE pairMigrationSourceId = :sourceId AND pairMigrationState = 'COMPLETED' " +
            "ORDER BY pairMigrationCompletedAt DESC LIMIT 1",
    )
    suspend fun findCompletedMigrationTarget(sourceId: String): CoupleSpaceEntity?

    @Query("UPDATE couple_spaces SET homePhotoLocalPath = :localPath WHERE id = :coupleId")
    suspend fun updateHomePhotoLocalPath(coupleId: String, localPath: String?)

    @Query("DELETE FROM couple_spaces WHERE id = :coupleId")
    suspend fun deleteCoupleSpaceById(coupleId: String): Int

    @Transaction
    suspend fun applyRemoteHug(entity: CoupleSpaceEntity, event: ProcessedEventEntity) {
        upsertCoupleSpace(entity)
        markEventProcessed(event)
    }

    // --- Notes ---
    @Query("SELECT * FROM love_notes WHERE coupleId = :coupleId AND deletedAt IS NULL ORDER BY createdAt DESC")
    fun observeNotes(coupleId: String): Flow<List<LoveNoteEntity>>

    @Query("SELECT * FROM love_notes WHERE id = :id LIMIT 1")
    suspend fun getNoteById(id: String): LoveNoteEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertNote(entity: LoveNoteEntity)

    @Query("DELETE FROM love_notes WHERE coupleId = :coupleId")
    suspend fun deleteNotesForCouple(coupleId: String): Int

    // --- Ideas ---
    @Query("SELECT * FROM date_ideas WHERE coupleId = :coupleId AND deletedAt IS NULL ORDER BY done ASC, favorite DESC, createdAt DESC")
    fun observeIdeas(coupleId: String): Flow<List<DateIdeaEntity>>

    @Query("SELECT * FROM date_ideas WHERE id = :id LIMIT 1")
    suspend fun getIdeaById(id: String): DateIdeaEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertIdea(entity: DateIdeaEntity)

    @Query("DELETE FROM date_ideas WHERE coupleId = :coupleId")
    suspend fun deleteIdeasForCouple(coupleId: String): Int

    // --- Special Dates ---
    @Query("SELECT * FROM special_dates WHERE coupleId = :coupleId AND deletedAt IS NULL")
    fun observeSpecialDates(coupleId: String): Flow<List<SpecialDateEntity>>

    @Query("SELECT * FROM special_dates WHERE id = :id LIMIT 1")
    suspend fun getSpecialDateById(id: String): SpecialDateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSpecialDate(entity: SpecialDateEntity)

    @Query("DELETE FROM special_dates WHERE coupleId = :coupleId")
    suspend fun deleteSpecialDatesForCouple(coupleId: String): Int

    // --- Memories ---
    @Query("SELECT * FROM memories WHERE coupleId = :coupleId AND deletedAt IS NULL ORDER BY epochDay DESC, createdAt DESC")
    fun observeMemories(coupleId: String): Flow<List<MemoryEntity>>

    @Query("SELECT * FROM memories WHERE coupleId = :coupleId AND deletedAt IS NULL")
    suspend fun getActiveMemories(coupleId: String): List<MemoryEntity>

    @Query("SELECT * FROM memories WHERE id = :id LIMIT 1")
    suspend fun getMemoryById(id: String): MemoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMemory(entity: MemoryEntity)

    @Query("UPDATE memories SET localPhotoPath = :localPath WHERE id = :id")
    suspend fun updateMemoryLocalPhoto(id: String, localPath: String?)

    @Query("DELETE FROM memories WHERE coupleId = :coupleId")
    suspend fun deleteMemoriesForCouple(coupleId: String): Int

    // --- Wishlist ---
    @Query("SELECT * FROM wishlist_items WHERE coupleId = :coupleId AND deletedAt IS NULL ORDER BY purchased ASC, createdAt DESC")
    fun observeWishlistItems(coupleId: String): Flow<List<WishlistItemEntity>>

    @Query("SELECT * FROM wishlist_items WHERE id = :id LIMIT 1")
    suspend fun getWishlistItemById(id: String): WishlistItemEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertWishlistItem(entity: WishlistItemEntity)

    @Query("DELETE FROM wishlist_items WHERE coupleId = :coupleId")
    suspend fun deleteWishlistForCouple(coupleId: String): Int

    // --- Games ---
    @Query("SELECT * FROM games WHERE coupleId = :coupleId AND deletedAt IS NULL ORDER BY status DESC, rating DESC, createdAt DESC")
    fun observeGames(coupleId: String): Flow<List<GameEntity>>

    @Query("SELECT * FROM games WHERE id = :id LIMIT 1")
    suspend fun getGameById(id: String): GameEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertGame(entity: GameEntity)

    @Query("DELETE FROM games WHERE coupleId = :coupleId")
    suspend fun deleteGamesForCouple(coupleId: String): Int

    // --- Migration inventory (includes soft-deleted rows) ---
    @Query("SELECT COUNT(*) FROM love_notes WHERE coupleId = :coupleId")
    suspend fun countAllNotes(coupleId: String): Int

    @Query("SELECT COUNT(*) FROM date_ideas WHERE coupleId = :coupleId")
    suspend fun countAllIdeas(coupleId: String): Int

    @Query("SELECT COUNT(*) FROM special_dates WHERE coupleId = :coupleId")
    suspend fun countAllSpecialDates(coupleId: String): Int

    @Query("SELECT * FROM memories WHERE coupleId = :coupleId")
    suspend fun getAllMemoriesForMigration(coupleId: String): List<MemoryEntity>

    @Query("SELECT COUNT(*) FROM wishlist_items WHERE coupleId = :coupleId")
    suspend fun countAllWishlistItems(coupleId: String): Int

    @Query("SELECT COUNT(*) FROM games WHERE coupleId = :coupleId")
    suspend fun countAllGames(coupleId: String): Int

    // Full source rows for a future, transactional couple-space migration.
    // These reads intentionally include soft-deleted rows so tombstones survive transfer.
    @Query("SELECT * FROM love_notes WHERE coupleId = :coupleId")
    suspend fun getAllNotesForMigration(coupleId: String): List<LoveNoteEntity>

    @Query("SELECT * FROM date_ideas WHERE coupleId = :coupleId")
    suspend fun getAllIdeasForMigration(coupleId: String): List<DateIdeaEntity>

    @Query("SELECT * FROM special_dates WHERE coupleId = :coupleId")
    suspend fun getAllSpecialDatesForMigration(coupleId: String): List<SpecialDateEntity>

    @Query("SELECT * FROM wishlist_items WHERE coupleId = :coupleId")
    suspend fun getAllWishlistItemsForMigration(coupleId: String): List<WishlistItemEntity>

    @Query("SELECT * FROM games WHERE coupleId = :coupleId")
    suspend fun getAllGamesForMigration(coupleId: String): List<GameEntity>

    // --- Sync Queue ---
    @Query("SELECT * FROM pending_sync_ops WHERE coupleId = :coupleId ORDER BY createdAt ASC")
    suspend fun getPendingOps(coupleId: String): List<PendingSyncOpEntity>

    @Query("SELECT COUNT(*) FROM pending_sync_ops WHERE coupleId = :coupleId")
    fun observePendingOpsCount(coupleId: String): Flow<Int>

    @Query("SELECT COUNT(*) FROM pending_sync_ops WHERE coupleId = :coupleId")
    suspend fun getPendingOpsCount(coupleId: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun enqueueOp(op: PendingSyncOpEntity)

    @Query("DELETE FROM pending_sync_ops WHERE opId = :opId")
    suspend fun deletePendingOp(opId: String)

    @Query("UPDATE pending_sync_ops SET retryCount = retryCount + 1 WHERE opId = :opId")
    suspend fun incrementRetry(opId: String)

    @Query("DELETE FROM pending_sync_ops WHERE coupleId = :coupleId")
    suspend fun deletePendingOpsForCouple(coupleId: String): Int

    @Query("DELETE FROM pair_migration_journal WHERE sourceCoupleId = :coupleId OR targetCoupleId = :coupleId")
    suspend fun deleteMigrationJournalForCouple(coupleId: String): Int

    // --- Processed Events (idempotent replay & hug deduplication) ---
    @Query("SELECT EXISTS(SELECT 1 FROM processed_events WHERE eventId = :eventId)")
    suspend fun isEventProcessed(eventId: String): Boolean

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun markEventProcessed(event: ProcessedEventEntity)

}
