package com.alphacorp.instaloader.downloadservice

import com.alphacorp.instaloader.core.model.DownloadChoices
import com.alphacorp.instaloader.core.model.DownloadTarget
import com.alphacorp.instaloader.core.model.ErrorCode
import kotlinx.coroutines.flow.Flow

/** Result of asking for a download. */
sealed interface EnqueueResult {
    data class Queued(val jobId: Long) : EnqueueResult
    /** The same target is already queued or running. */
    data class AlreadyQueued(val jobId: Long) : EnqueueResult
}

/** The single entry point screens use to start and stop downloads. */
interface DownloadController {
    /** Adds a job using the default engine and starts the queue. */
    suspend fun enqueue(target: DownloadTarget, choices: DownloadChoices): EnqueueResult

    /** Stops a running job or removes a queued one. */
    suspend fun cancel(jobId: Long)

    /** Puts an interrupted, failed or cancelled job back in the queue. Null when it no longer exists. */
    suspend fun resume(jobId: Long): EnqueueResult?

    /** Queues the same request again for what is still missing. Null when the job no longer exists. */
    suspend fun retryMissing(jobId: Long): EnqueueResult?

    /** Queues the job again from scratch, replacing what was saved before. */
    suspend fun downloadAgain(jobId: Long): EnqueueResult?

    /** Why waiting jobs are held back, or null when they are not. */
    val pausedBy: Flow<ErrorCode?>

    /** Lets a paused queue go on. */
    fun continueQueue()

    /** Starts the queue if jobs are waiting and nothing is running. Safe to call any time. */
    fun kick()
}
