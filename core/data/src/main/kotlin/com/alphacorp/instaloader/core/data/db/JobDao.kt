package com.alphacorp.instaloader.core.data.db

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import com.alphacorp.instaloader.core.model.EngineId
import com.alphacorp.instaloader.core.model.ErrorCode
import com.alphacorp.instaloader.core.model.JobStatus
import kotlinx.coroutines.flow.Flow

private const val TERMINAL = "'FINISHED', 'FINISHED_WITH_PROBLEMS', 'CANCELLED', 'FAILED'"

/**
 * Status names are written as literals in the SQL below; they must match [JobStatus] constant
 * names, which is how Room stores the enum.
 */
@Dao
abstract class JobDao {

    @Query(
        """
        SELECT * FROM jobs
        WHERE status IN ('QUEUED', 'RUNNING', 'SAVING', 'STOPPING', 'INTERRUPTED')
        ORDER BY CASE status
            WHEN 'RUNNING' THEN 0
            WHEN 'SAVING' THEN 0
            WHEN 'STOPPING' THEN 0
            WHEN 'QUEUED' THEN 1
            ELSE 2
        END, queueOrder, id
        """,
    )
    abstract fun observeQueue(): Flow<List<JobEntity>>

    @Query(
        """
        SELECT * FROM jobs
        WHERE status IN ($TERMINAL)
        ORDER BY COALESCE(finishedAt, createdAt) DESC, id DESC
        LIMIT :limit
        """,
    )
    abstract fun observeRecent(limit: Int): Flow<List<JobEntity>>

    @Query(
        """
        SELECT * FROM jobs
        WHERE status IN ($TERMINAL)
        ORDER BY COALESCE(finishedAt, createdAt) DESC, id DESC
        """,
    )
    abstract fun historyPaging(): PagingSource<Int, JobEntity>

    @Query("SELECT * FROM jobs WHERE id = :jobId")
    abstract fun observe(jobId: Long): Flow<JobEntity?>

    @Query("SELECT * FROM jobs WHERE id = :jobId")
    abstract suspend fun get(jobId: Long): JobEntity?

    @Query(
        """
        SELECT * FROM jobs
        WHERE targetKey = :targetKey AND status IN ('QUEUED', 'RUNNING', 'SAVING')
        ORDER BY queueOrder, id
        LIMIT 1
        """,
    )
    abstract suspend fun activeFor(targetKey: String): JobEntity?

    @Query("SELECT * FROM jobs WHERE status = 'QUEUED' ORDER BY queueOrder, id LIMIT 1")
    abstract suspend fun nextQueued(): JobEntity?

    @Query(
        """
        SELECT * FROM jobs
        WHERE targetKey = :targetKey AND status IN ('FINISHED', 'FINISHED_WITH_PROBLEMS')
        ORDER BY COALESCE(finishedAt, createdAt) DESC, id DESC
        LIMIT 1
        """,
    )
    abstract suspend fun lastFinishedFor(targetKey: String): JobEntity?

    @Insert
    abstract suspend fun insert(job: JobEntity): Long

    @Query("SELECT COALESCE(MAX(queueOrder), 0) + 1 FROM jobs")
    abstract suspend fun nextQueueOrder(): Long

    /** Adds a job at the end of the queue. [job]'s own queue order is ignored. */
    @Transaction
    open suspend fun enqueue(job: JobEntity): Long = insert(job.copy(queueOrder = nextQueueOrder()))

    @Query("UPDATE jobs SET status = 'RUNNING', startedAt = :now, errorCode = NULL WHERE id = :jobId")
    abstract suspend fun markRunning(jobId: Long, now: Long)

    @Query(
        """
        UPDATE jobs SET
            owner = COALESCE(:owner, owner),
            title = COALESCE(:title, title),
            totalCount = COALESCE(:total, totalCount)
        WHERE id = :jobId
        """,
    )
    abstract suspend fun updateStarted(jobId: Long, owner: String?, title: String?, total: Int?)

    // The engine meets what earlier runs of this job saved as "skipped"; to the user those are saved.
    @Query(
        """
        UPDATE jobs SET
            savedCount = savedBefore + :saved,
            skippedCount = MAX(:skipped - savedBefore, 0),
            failedCount = :failed,
            totalCount = COALESCE(:total, totalCount)
        WHERE id = :jobId
        """,
    )
    abstract suspend fun updateCounts(jobId: Long, saved: Int, skipped: Int, failed: Int, total: Int?)

    @Query("UPDATE jobs SET status = :status WHERE id = :jobId")
    abstract suspend fun setStatus(jobId: Long, status: JobStatus)

    @Query("UPDATE jobs SET status = :status, finishedAt = COALESCE(finishedAt, :now) WHERE id = :jobId")
    abstract suspend fun setTerminalStatus(jobId: Long, status: JobStatus, now: Long)

    @Query("UPDATE jobs SET displayFolder = :displayFolder, folderRef = :folderRef WHERE id = :jobId")
    abstract suspend fun setFolder(jobId: Long, displayFolder: String, folderRef: String)

    @Query("UPDATE jobs SET thumbPath = :thumbPath WHERE id = :jobId")
    abstract suspend fun setThumb(jobId: Long, thumbPath: String)

    @Query(
        """
        UPDATE jobs SET
            status = :status,
            savedCount = savedBefore + :saved,
            skippedCount = MAX(:skipped - savedBefore, 0),
            failedCount = :failed,
            totalCount = COALESCE(:total, totalCount),
            errorCode = :error,
            errorDetail = :detail,
            finishedAt = :now
        WHERE id = :jobId
        """,
    )
    abstract suspend fun finish(
        jobId: Long,
        status: JobStatus,
        saved: Int,
        skipped: Int,
        failed: Int,
        total: Int?,
        error: ErrorCode?,
        detail: String,
        now: Long,
    )

    @Query("UPDATE jobs SET status = 'STOPPING' WHERE id = :jobId AND status IN ('RUNNING', 'SAVING')")
    abstract suspend fun markStopping(jobId: Long)

    @Query("UPDATE jobs SET status = 'CANCELLED', finishedAt = :now WHERE status = 'STOPPING'")
    abstract suspend fun cancelStopping(now: Long)

    @Query(
        """
        UPDATE jobs SET status = 'INTERRUPTED', errorCode = 'INTERRUPTED'
        WHERE status IN ('RUNNING', 'SAVING') AND attempts >= :maxAttempts
        """,
    )
    abstract suspend fun interruptWornOut(maxAttempts: Int)

    @Query("SELECT id FROM jobs WHERE status IN ('RUNNING', 'SAVING')")
    abstract suspend fun runningIds(): List<Long>

    @Transaction
    open suspend fun recoverOrphans(maxAttempts: Int, now: Long) {
        cancelStopping(now)
        interruptWornOut(maxAttempts)
        runningIds().forEach { postpone(it, reason = null, attempt = 1) }
    }

    @Query(
        """
        UPDATE jobs SET
            status = 'QUEUED',
            engine = :engine,
            errorCode = NULL,
            errorDetail = '',
            finishedAt = NULL,
            queueOrder = :queueOrder,
            attempts = 0,
            savedBefore = savedCount
        WHERE id = :jobId AND status NOT IN ('QUEUED', 'RUNNING', 'SAVING', 'STOPPING')
        """,
    )
    abstract suspend fun requeueAt(jobId: Long, engine: EngineId, queueOrder: Long): Int

    /** Puts a stopped job at the end of the queue. Jobs that are already active are left alone. */
    @Transaction
    open suspend fun requeue(jobId: Long, engine: EngineId) {
        // The new run reports its own problems; old ones may be solved.
        if (requeueAt(jobId, engine, nextQueueOrder()) > 0) deleteProblems(jobId)
    }

    @Query(
        """
        UPDATE jobs SET
            status = 'QUEUED',
            errorCode = :reason,
            errorDetail = '',
            attempts = attempts + :attempt,
            savedBefore = savedCount
        WHERE id = :jobId AND status IN ('RUNNING', 'SAVING')
        """,
    )
    abstract suspend fun postponeAt(jobId: Long, reason: ErrorCode?, attempt: Int): Int

    @Transaction
    open suspend fun postpone(jobId: Long, reason: ErrorCode?, attempt: Int) {
        if (postponeAt(jobId, reason, attempt) > 0) deleteProblems(jobId)
    }

    @Query("UPDATE jobs SET errorCode = :code WHERE status = 'QUEUED'")
    abstract suspend fun setWaitingReason(code: ErrorCode?)

    @Query("DELETE FROM jobs WHERE id = :jobId")
    abstract suspend fun deleteJob(jobId: Long)

    @Query("DELETE FROM job_problems WHERE jobId = :jobId")
    abstract suspend fun deleteProblems(jobId: Long)

    @Query("DELETE FROM jobs WHERE status IN ($TERMINAL)")
    abstract suspend fun deleteTerminalJobs()

    @Query("DELETE FROM job_problems WHERE jobId NOT IN (SELECT id FROM jobs)")
    abstract suspend fun deleteOrphanProblems()

    @Query("SELECT thumbPath FROM jobs WHERE status IN ($TERMINAL) AND thumbPath IS NOT NULL")
    abstract suspend fun terminalThumbPaths(): List<String>

    /** Deletes a job and its problems, keeping its saved items. Returns its thumbnail path. */
    @Transaction
    open suspend fun remove(jobId: Long): String? {
        val thumb = get(jobId)?.thumbPath
        deleteProblems(jobId)
        deleteJob(jobId)
        return thumb
    }

    /** Deletes every terminal job and its problems, keeping saved items. Returns thumbnail paths. */
    @Transaction
    open suspend fun clearHistory(): List<String> {
        val thumbs = terminalThumbPaths()
        deleteTerminalJobs()
        deleteOrphanProblems()
        return thumbs
    }

    @Insert
    abstract suspend fun insertProblem(problem: JobProblemEntity)

    @Query("SELECT * FROM job_problems WHERE jobId = :jobId ORDER BY id")
    abstract fun observeProblems(jobId: Long): Flow<List<JobProblemEntity>>
}
