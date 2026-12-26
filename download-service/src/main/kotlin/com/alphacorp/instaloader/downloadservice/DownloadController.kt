package com.alphacorp.instaloader.downloadservice

import com.alphacorp.instaloader.core.model.DownloadChoices
import com.alphacorp.instaloader.core.model.DownloadTarget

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

    /** Puts an interrupted, failed or cancelled job back in the queue, keeping what was saved. */
    suspend fun resume(jobId: Long)

    /** Queues the job again from scratch, ignoring what was saved before. */
    suspend fun downloadAgain(jobId: Long)

    /** Starts the queue if jobs are waiting and nothing is running. Safe to call any time. */
    fun kick()
}
