package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        UserProfileEntity::class,
        CoupleSpaceEntity::class,
        LoveNoteEntity::class,
        DateIdeaEntity::class,
        SpecialDateEntity::class,
        MemoryEntity::class,
        PendingSyncOpEntity::class,
        ProcessedEventEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class OnlyForUsDatabase : RoomDatabase() {
    abstract fun dao(): OnlyForUsDao

    companion object {
        @Volatile
        private var instance: OnlyForUsDatabase? = null

        fun getInstance(context: Context): OnlyForUsDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    OnlyForUsDatabase::class.java,
                    "onlyforus.db",
                ).build().also { instance = it }
            }
        }
    }
}
