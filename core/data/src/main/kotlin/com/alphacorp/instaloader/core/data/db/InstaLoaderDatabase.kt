package com.alphacorp.instaloader.core.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** Every version needs a migration: saved_items is what keeps files from being downloaded twice. */
@Database(
    entities = [JobEntity::class, SavedItemEntity::class, JobProblemEntity::class],
    version = 2,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class InstaLoaderDatabase : RoomDatabase() {
    abstract fun jobDao(): JobDao
    abstract fun savedItemDao(): SavedItemDao

    companion object {
        const val NAME = "instaloader.db"
        val MIGRATIONS: Array<Migration> = arrayOf(migration(1, 2, MIGRATION_1_2))

        private fun migration(from: Int, to: Int, statements: List<String>) = object : Migration(from, to) {
            override fun migrate(db: SupportSQLiteDatabase) = statements.forEach(db::execSQL)
        }
    }
}

/** Resuming, forced downloads and automatic restarts. */
internal val MIGRATION_1_2 = listOf("force", "thorough", "attempts", "savedBefore").map { column ->
    "ALTER TABLE `jobs` ADD COLUMN `$column` INTEGER NOT NULL DEFAULT 0"
}
