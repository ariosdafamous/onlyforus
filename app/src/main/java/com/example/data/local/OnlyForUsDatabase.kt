package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        UserProfileEntity::class,
        CoupleSpaceEntity::class,
        LoveNoteEntity::class,
        DateIdeaEntity::class,
        SpecialDateEntity::class,
        MemoryEntity::class,
        WishlistItemEntity::class,
        GameEntity::class,
        PendingSyncOpEntity::class,
        ProcessedEventEntity::class,
    ],
    version = 4,
    exportSchema = false,
)
abstract class OnlyForUsDatabase : RoomDatabase() {
    abstract fun dao(): OnlyForUsDao

    companion object {
        @Volatile
        private var instance: OnlyForUsDatabase? = null

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `wishlist_items` (
                        `id` TEXT NOT NULL,
                        `coupleId` TEXT NOT NULL,
                        `authorUid` TEXT NOT NULL,
                        `ownerPartner` TEXT NOT NULL,
                        `memberUidsCsv` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `notes` TEXT NOT NULL,
                        `link` TEXT NOT NULL,
                        `priceHint` TEXT NOT NULL,
                        `priority` TEXT NOT NULL,
                        `purchased` INTEGER NOT NULL,
                        `revision` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        `deletedAt` INTEGER,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `games` (
                        `id` TEXT NOT NULL,
                        `coupleId` TEXT NOT NULL,
                        `authorUid` TEXT NOT NULL,
                        `addedBy` TEXT NOT NULL,
                        `memberUidsCsv` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `platform` TEXT NOT NULL,
                        `genre` TEXT NOT NULL,
                        `coop` INTEGER NOT NULL,
                        `status` TEXT NOT NULL,
                        `rating` INTEGER NOT NULL,
                        `review` TEXT NOT NULL,
                        `completedAt` INTEGER,
                        `revision` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        `deletedAt` INTEGER,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent(),
                )
                db.execSQL("ALTER TABLE `couple_spaces` ADD COLUMN `helpPingAt` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `couple_spaces` ADD COLUMN `helpPingMessage` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `couple_spaces` ADD COLUMN `helpPingError` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `couple_spaces` ADD COLUMN `helpPingSeenAt` INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `couple_spaces` ADD COLUMN `lyovaAvatarKey` TEXT NOT NULL DEFAULT 'default'")
                db.execSQL("ALTER TABLE `couple_spaces` ADD COLUMN `lyovaAvatarUpdatedAt` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `couple_spaces` ADD COLUMN `ulyashaAvatarKey` TEXT NOT NULL DEFAULT 'default'")
                db.execSQL("ALTER TABLE `couple_spaces` ADD COLUMN `ulyashaAvatarUpdatedAt` INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `couple_spaces` ADD COLUMN `homePhotoRemoteName` TEXT")
                db.execSQL("ALTER TABLE `couple_spaces` ADD COLUMN `homePhotoLocalPath` TEXT")
                db.execSQL("ALTER TABLE `couple_spaces` ADD COLUMN `homePhotoUpdatedAt` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `couple_spaces` ADD COLUMN `homePhotoDeletedAt` INTEGER")
            }
        }

        fun getInstance(context: Context): OnlyForUsDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    OnlyForUsDatabase::class.java,
                    "onlyforus.db",
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
