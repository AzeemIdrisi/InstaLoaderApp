package com.alphacorp.instaloader.downloadservice

import com.alphacorp.instaloader.core.data.JobRepository
import com.alphacorp.instaloader.core.model.DownloadJob
import com.alphacorp.instaloader.core.model.JobStatus
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged

/** Keeps the ongoing notification in step with the running job while a host is alive. */
class ProgressReporter @Inject constructor(
    private val runner: QueueRunner,
    private val jobs: JobRepository,
    private val notifications: DownloadNotifications,
    private val log: DownloadLog,
) {
    /** Suspends until cancelled, posting at most one update per second. */
    suspend fun report() {
        try {
            combine(runner.active, jobs.queue) { activeId, queue ->
                Snapshot(
                    job = queue.firstOrNull { it.id == activeId },
                    waiting = queue.count { it.status == JobStatus.QUEUED },
                )
            }
                .distinctUntilChanged()
                .conflate()
                .collect { snapshot ->
                    notifications.postProgress(snapshot.job, snapshot.waiting)
                    delay(UPDATE_INTERVAL_MS)
                }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn("Progress updates stopped", e)
        }
    }

    private data class Snapshot(val job: DownloadJob?, val waiting: Int)

    private companion object {
        const val UPDATE_INTERVAL_MS = 1_000L
    }
}
