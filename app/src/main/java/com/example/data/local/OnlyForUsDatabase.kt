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
    version = 7,
    exportSchema = true,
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

        val MIGRATION_4_5: Migration = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Earlier installs could have different SQLite defaults for helpPing*:
                // migrated v1 databases got SQL defaults, while fresh v2+ databases did not.
                // Rebuild once so every supported database has the same Room schema.
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `couple_spaces_new` (
                        `id` TEXT NOT NULL,
                        `ownerUid` TEXT NOT NULL,
                        `memberUidsCsv` TEXT NOT NULL,
                        `startDateEpochDay` INTEGER,
                        `startDateUpdatedAt` INTEGER NOT NULL,
                        `lyovaMood` TEXT,
                        `lyovaStatus` TEXT NOT NULL,
                        `lyovaMoodUpdatedAt` INTEGER NOT NULL,
                        `ulyashaMood` TEXT,
                        `ulyashaStatus` TEXT NOT NULL,
                        `ulyashaMoodUpdatedAt` INTEGER NOT NULL,
                        `hugCount` INTEGER NOT NULL,
                        `lastHugBy` TEXT,
                        `lastHugAt` INTEGER NOT NULL,
                        `helpPingAt` INTEGER NOT NULL DEFAULT 0,
                        `helpPingMessage` TEXT NOT NULL DEFAULT '',
                        `helpPingError` TEXT NOT NULL DEFAULT '',
                        `helpPingSeenAt` INTEGER NOT NULL DEFAULT 0,
                        `lyovaAvatarKey` TEXT NOT NULL DEFAULT 'default',
                        `lyovaAvatarUpdatedAt` INTEGER NOT NULL DEFAULT 0,
                        `ulyashaAvatarKey` TEXT NOT NULL DEFAULT 'default',
                        `ulyashaAvatarUpdatedAt` INTEGER NOT NULL DEFAULT 0,
                        `homePhotoRemoteName` TEXT,
                        `homePhotoLocalPath` TEXT,
                        `homePhotoUpdatedAt` INTEGER NOT NULL DEFAULT 0,
                        `homePhotoDeletedAt` INTEGER,
                        `revision` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    INSERT INTO `couple_spaces_new` (
                        `id`, `ownerUid`, `memberUidsCsv`, `startDateEpochDay`,
                        `startDateUpdatedAt`, `lyovaMood`, `lyovaStatus`,
                        `lyovaMoodUpdatedAt`, `ulyashaMood`, `ulyashaStatus`,
                        `ulyashaMoodUpdatedAt`, `hugCount`, `lastHugBy`, `lastHugAt`,
                        `helpPingAt`, `helpPingMessage`, `helpPingError`, `helpPingSeenAt`,
                        `lyovaAvatarKey`, `lyovaAvatarUpdatedAt`, `ulyashaAvatarKey`,
                        `ulyashaAvatarUpdatedAt`, `homePhotoRemoteName`, `homePhotoLocalPath`,
                        `homePhotoUpdatedAt`, `homePhotoDeletedAt`, `revision`, `createdAt`,
                        `updatedAt`
                    )
                    SELECT
                        `id`, `ownerUid`, `memberUidsCsv`, `startDateEpochDay`,
                        `startDateUpdatedAt`, `lyovaMood`, `lyovaStatus`,
                        `lyovaMoodUpdatedAt`, `ulyashaMood`, `ulyashaStatus`,
                        `ulyashaMoodUpdatedAt`, `hugCount`, `lastHugBy`, `lastHugAt`,
                        `helpPingAt`, `helpPingMessage`, `helpPingError`, `helpPingSeenAt`,
                        `lyovaAvatarKey`, `lyovaAvatarUpdatedAt`, `ulyashaAvatarKey`,
                        `ulyashaAvatarUpdatedAt`, `homePhotoRemoteName`, `homePhotoLocalPath`,
                        `homePhotoUpdatedAt`, `homePhotoDeletedAt`, `revision`, `createdAt`,
                        `updatedAt`
                    FROM `couple_spaces`
                    """.trimIndent(),
                )
                db.execSQL("DROP TABLE `couple_spaces`")
                db.execSQL("ALTER TABLE `couple_spaces_new` RENAME TO `couple_spaces`")
            }
        }

        val MIGRATION_5_6: Migration = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `couple_spaces` ADD COLUMN `homePhotoRevision` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `couple_spaces` ADD COLUMN `homePhotoAuthorUid` TEXT NOT NULL DEFAULT ''")
                db.execSQL(
                    """
                    UPDATE `couple_spaces`
                    SET `homePhotoAuthorUid` = `ownerUid`
                    WHERE `homePhotoAuthorUid` = ''
                    """.trimIndent(),
                )
            }
        }

        val MIGRATION_6_7: Migration = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `couple_spaces` ADD COLUMN `hugCountersJson` TEXT NOT NULL DEFAULT '{}'")
                db.execSQL("ALTER TABLE `couple_spaces` ADD COLUMN `legacyHugCount` INTEGER NOT NULL DEFAULT 0")
                // Existing aggregate counts cannot be reliably attributed to either partner.
                db.execSQL("UPDATE `couple_spaces` SET `legacyHugCount` = `hugCount`")
            }
        }

        fun getInstance(context: Context): OnlyForUsDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    OnlyForUsDatabase::class.java,
                    "onlyforus.db",
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
