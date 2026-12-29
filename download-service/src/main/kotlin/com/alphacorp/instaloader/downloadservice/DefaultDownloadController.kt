package com.alphacorp.instaloader.downloadservice

import com.alphacorp.instaloader.core.common.ApplicationScope
import com.alphacorp.instaloader.core.common.NetworkMonitor
import com.alphacorp.instaloader.core.data.JobRepository
import com.alphacorp.instaloader.core.data.SettingsRepository
import com.alphacorp.instaloader.core.model.DownloadChoices
import com.alphacorp.instaloader.core.model.DownloadTarget
import com.alphacorp.instaloader.core.model.ErrorCode
import com.alphacorp.instaloader.core.model.JobStatus
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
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
    private val network: NetworkMonitor,
    @param:ApplicationScope private val scope: CoroutineScope,
    private val log: DownloadLog,
) : DownloadController {

    /** Keeps "is this target already queued?" and the insert that follows in one step. */
    private val queueLock = Mutex()

    override val pausedBy: Flow<ErrorCode?> = runner.pause.map { it?.reason }.distinctUntilChanged()

    override suspend fun enqueue(target: DownloadTarget, choices: DownloadChoices): EnqueueResult {
        val result = add(target, choices)
        if (result is EnqueueResult.Queued && target is DownloadTarget.Profile) {
            settings.update { it.copy(lastChoices = choices) }
        }
        return result
    }

    override suspend fun cancel(jobId: Long) {
        runner.cancel(jobId)
    }

    override suspend fun resume(jobId: Long): EnqueueResult? {
        val result = queueLock.withLock {
            val job = jobs.get(jobId) ?: return null
            jobs.activeJobFor(job.target.key)?.let { return@withLock EnqueueResult.AlreadyQueued(it.id) }
            jobs.requeue(jobId, settings.current().engine)
            EnqueueResult.Queued(jobId)
        }
        if (result is EnqueueResult.Queued) listener.onJobRequeued(jobId)
        continueQueue()
        return result
    }

    override suspend fun retryMissing(jobId: Long): EnqueueResult? {
        val job = jobs.get(jobId) ?: return null
        return add(job.target, job.choices, thorough = true)
    }

    override suspend fun downloadAgain(jobId: Long): EnqueueResult? {
        val job = jobs.get(jobId) ?: return null
        return add(job.target, job.choices, force = true)
    }

    override fun continueQueue() {
        // Whoever asks for a download now wants it now, whatever held the queue back before.
        runner.clearPause()
        kick()
    }

    override fun kick() {
        scope.launch {
            try {
                runner.refreshPause()
                if (runner.pause.value != null || jobs.nextQueued() == null) return@launch
                // The system starts the queue once there is a network; say so until then.
                if (!network.isOnline.first()) jobs.setWaitingForNetwork(true)
                starter.start()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn("Could not start the queue", e)
            }
        }
    }

    private suspend fun add(
        target: DownloadTarget,
        choices: DownloadChoices,
        force: Boolean = false,
        thorough: Boolean = false,
    ): EnqueueResult {
        val result = queueLock.withLock {
            jobs.activeJobFor(target.key)?.let { return@withLock EnqueueResult.AlreadyQueued(it.id) }
            val last = jobs.lastFinishedFor(target.key)
            // "Stop at the first saved post" only makes sense when everything older was fetched.
            val complete = last != null && last.status == JobStatus.FINISHED && last.choices == choices
            val id = jobs.enqueue(target, choices, settings.current().engine, force, thorough || !complete)
            EnqueueResult.Queued(id)
        }
        continueQueue()
        return result
    }
}
