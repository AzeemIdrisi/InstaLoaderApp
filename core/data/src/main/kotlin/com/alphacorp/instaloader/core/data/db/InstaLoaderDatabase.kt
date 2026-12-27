package com.alphacorp.instaloader.core.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

@Database(
    entities = [JobEntity::class, SavedItemEntity::class, JobProblemEntity::class],
    version = 1,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class InstaLoaderDatabase : RoomDatabase() {
    abstract fun jobDao(): JobDao
    abstract fun savedItemDao(): SavedItemDao

    companion object {
        const val NAME = "instaloader.db"
    }
}
