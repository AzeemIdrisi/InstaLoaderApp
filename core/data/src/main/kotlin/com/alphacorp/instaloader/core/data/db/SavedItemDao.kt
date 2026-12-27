package com.alphacorp.instaloader.core.data.db

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction

@Dao
abstract class SavedItemDao {

    // Saving the same file again (same target, media id and location) replaces the older record.
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insert(item: SavedItemEntity)

    @Query("UPDATE jobs SET totalBytes = totalBytes + :bytes WHERE id = :jobId")
    abstract suspend fun addBytes(jobId: Long, bytes: Long)

    /** Records a saved file and adds its size to the job's total. */
    @Transaction
    open suspend fun add(item: SavedItemEntity) {
        insert(item)
        if (item.bytes > 0) addBytes(item.jobId, item.bytes)
    }

    @Query("SELECT * FROM saved_items WHERE jobId = :jobId ORDER BY id")
    abstract fun pagingForJob(jobId: Long): PagingSource<Int, SavedItemEntity>

    @Query("SELECT COUNT(*) FROM saved_items WHERE jobId = :jobId")
    abstract suspend fun countForJob(jobId: Long): Int

    @Query("SELECT mediaId, mediaType, ref FROM saved_items WHERE targetKey = :targetKey")
    abstract suspend fun refsForTarget(targetKey: String): List<SavedRef>

    @Query("DELETE FROM saved_items WHERE targetKey = :targetKey")
    abstract suspend fun deleteForTarget(targetKey: String)
}
