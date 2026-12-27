package com.alphacorp.instaloader.downloadservice

import com.alphacorp.instaloader.core.common.ApplicationScope
import com.alphacorp.instaloader.core.data.JobRepository
import com.alphacorp.instaloader.core.data.SettingsRepository
import com.alphacorp.instaloader.core.model.DownloadChoices
import com.alphacorp.instaloader.core.model.DownloadTarget
import com.alphacorp.instaloader.core.model.JobStatus
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Singleton
class DefaultDownloadController @Inject constructor(
    private val jobs: JobRepository,
    private val settings: SettingsRepository,
    private val runner: QueueRunner,
    private val starter: WorkStarter,
    private val listener: JobListener,
    @param:ApplicationScope private val scope: CoroutineScope,
    private val log: DownloadLog,
) : DownloadController {

    /** Keeps "is this target already queued?" and the insert that follows in one step. */
    private val queueLock = Mutex()

    override suspend fun enqueue(target: DownloadTarget, choices: DownloadChoices): EnqueueResult {
        val result = queueLock.withLock { enqueueLocked(target, choices) }
        kick()
        if (result is EnqueueResult.Queued && target is DownloadTarget.Profile) {
            settings.update { it.copy(lastChoices = choices) }
        }
        return result
    }

    override suspend fun cancel(jobId: Long) {
        runner.cancel(jobId)
    }

    override suspend fun resume(jobId: Long) {
        val requeued = queueLock.withLock {
            val job = jobs.get(jobId) ?: return@withLock false
            val resumable = job.status == JobStatus.INTERRUPTED ||
                job.status == JobStatus.FAILED ||
                job.status == JobStatus.CANCELLED
            if (!resumable || jobs.activeJobFor(job.target.key) != null) return@withLock false
            jobs.requeue(jobId, settings.current().engine)
            true
        }
        if (requeued) listener.onJobRequeued(jobId)
        kick()
    }

    override suspend fun downloadAgain(jobId: Long) {
        queueLock.withLock {
            val job = jobs.get(jobId) ?: return@withLock
            // Forgetting saved items under a download that is still running would make it fetch twice.
            if (jobs.activeJobFor(job.target.key) == null) {
                jobs.forgetSavedItems(job.target.key)
                jobs.enqueue(job.target, job.choices, settings.current().engine)
            }
        }
        kick()
    }

    override fun kick() {
        scope.launch {
            try {
                if (jobs.nextQueued() != null) starter.start()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn("Could not start the queue", e)
            }
        }
    }

    private suspend fun enqueueLocked(target: DownloadTarget, choices: DownloadChoices): EnqueueResult {
        jobs.activeJobFor(target.key)?.let { return EnqueueResult.AlreadyQueued(it.id) }
        return EnqueueResult.Queued(jobs.enqueue(target, choices, settings.current().engine))
    }
}
