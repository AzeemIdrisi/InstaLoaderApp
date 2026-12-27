package com.alphacorp.instaloader.downloadservice

import com.alphacorp.instaloader.core.common.Clock
import com.alphacorp.instaloader.core.data.JobRepository
import com.alphacorp.instaloader.core.data.SessionRepository
import com.alphacorp.instaloader.core.data.SettingsRepository
import com.alphacorp.instaloader.core.model.Counts
import com.alphacorp.instaloader.core.model.DownloadJob
import com.alphacorp.instaloader.core.model.DownloadRequest
import com.alphacorp.instaloader.core.model.EngineEvent
import com.alphacorp.instaloader.core.model.ErrorCode
import com.alphacorp.instaloader.core.model.JobProblem
import com.alphacorp.instaloader.core.model.JobStatus
import com.alphacorp.instaloader.core.model.MediaType
import com.alphacorp.instaloader.core.model.SavedItem
import com.alphacorp.instaloader.core.storage.DownloadStorage
import com.alphacorp.instaloader.core.storage.FolderUnavailableException
import com.alphacorp.instaloader.core.storage.OutputLocation
import com.alphacorp.instaloader.core.storage.StorageAccess
import com.alphacorp.instaloader.core.storage.StorageFullException
import com.alphacorp.instaloader.engine.api.EngineRegistry
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Runs queued jobs one at a time and records what happens to them.
 *
 * Two things can stop a running job early and they must not be confused: the user cancelling it
 * ([cancel], ends as CANCELLED) and the caller of [runQueue] being cancelled because the system
 * stopped the background work (ends as INTERRUPTED, resumable).
 */
@Singleton
class QueueRunner @Inject constructor(
    private val jobs: JobRepository,
    private val sessions: SessionRepository,
    private val settings: SettingsRepository,
    private val storage: DownloadStorage,
    private val engines: EngineRegistry,
    private val clock: Clock,
    private val listener: JobListener,
    private val log: DownloadLog,
) {
    /** Held for the whole of [runQueue], so two jobs can never run at once. */
    private val runLock = Mutex()

    /** Makes "the runner takes a queued job" and "the user removes a queued job" exclusive. */
    private val claimLock = Mutex()

    @Volatile private var claimedId: Long? = null
    @Volatile private var claimedWork: Job? = null
    @Volatile private var cancelRequested = false

    private var orphansRecovered = false

    private val _active = MutableStateFlow<Long?>(null)

    /** Id of the job that is downloading or saving now. */
    val active: StateFlow<Long?> = _active.asStateFlow()

    /**
     * Marks jobs left running by a dead process as interrupted, once per process. Runs under the
     * same lock as the queue so it can never hit a job this process has just started.
     */
    suspend fun recoverOrphans() {
        runLock.withLock { recoverOrphansLocked() }
    }

    /** Runs queued jobs until none are left. A second caller waits, then finds the queue empty. */
    suspend fun runQueue() {
        runLock.withLock {
            recoverOrphansLocked()
            var previousId: Long? = null
            while (true) {
                currentCoroutineContext().ensureActive()
                val next = jobs.nextQueued() ?: break
                // A job that is still queued after its run could not be recorded; stop rather than spin.
                if (next.id == previousId) {
                    log.warn("Job ${next.id} is still queued after running; leaving the queue")
                    break
                }
                previousId = next.id
                runOne(next)
            }
        }
    }

    /**
     * Stops [jobId] on the user's behalf: a running job is cancelled, a waiting one is deleted so
     * it leaves no history entry.
     */
    suspend fun cancel(jobId: Long) {
        claimLock.withLock {
            if (claimedId == jobId) {
                cancelRequested = true
                claimedWork?.cancel()
            } else if (jobs.get(jobId)?.status == JobStatus.QUEUED) {
                jobs.remove(jobId)
            }
        }
    }

    private suspend fun recoverOrphansLocked() {
        if (orphansRecovered) return
        jobs.markOrphansInterrupted()
        quietly("remove old work folders") { storage.sweepStale() }
        orphansRecovered = true
    }

    private suspend fun runOne(queued: DownloadJob) {
        val job = claimLock.withLock {
            val fresh = jobs.get(queued.id)?.takeIf { it.status == JobStatus.QUEUED }
            if (fresh != null) {
                claimedId = fresh.id
                cancelRequested = false
            }
            fresh
        } ?: return
        try {
            coroutineScope {
                // Undispatched so the body always begins, even if a cancel lands right now.
                val work = launch(start = CoroutineStart.UNDISPATCHED) { execute(job) }
                claimedWork = work
                if (cancelRequested) work.cancel()
                work.join()
            }
        } finally {
            claimedWork = null
            claimedId = null
            _active.value = null
        }
    }

    private suspend fun execute(job: DownloadJob) {
        val run = Run(job)
        var cancellation: CancellationException? = null
        val outcome = try {
            if (cancelRequested) Outcome(JobStatus.CANCELLED) else download(run)
        } catch (e: CancellationException) {
            cancellation = e
            if (cancelRequested) {
                Outcome(JobStatus.CANCELLED)
            } else {
                Outcome(JobStatus.INTERRUPTED, ErrorCode.INTERRUPTED)
            }
        } catch (e: Exception) {
            log.warn("Job ${job.id} failed unexpectedly", e)
            Outcome(JobStatus.FAILED, ErrorCode.UNKNOWN, e.describe())
        }
        withContext(NonCancellable) { conclude(run, outcome) }
        cancellation?.let { throw it }
    }

    private suspend fun download(run: Run): Outcome {
        val job = run.job
        if (storage.access() != StorageAccess.READY) return failed(ErrorCode.FOLDER_UNAVAILABLE)
        val location = try {
            storage.prepare(job)
        } catch (e: FolderUnavailableException) {
            return failed(ErrorCode.FOLDER_UNAVAILABLE, e.describe())
        }
        run.location = location

        val engine = try {
            engines[job.engine]
        } catch (e: IllegalStateException) {
            return failed(ErrorCode.ENGINE_START_FAILED, e.describe())
        }
        val request = DownloadRequest(
            jobId = job.id,
            target = job.target,
            choices = job.choices,
            options = settings.current().options,
            outputDir = location.workDir.absolutePath,
            tempDir = location.privateDir.absolutePath,
            knownIds = jobs.knownMediaIds(job.target.key),
            session = sessions.usableSession(),
        )

        jobs.markRunning(job.id)
        run.started = true
        _active.value = job.id

        engine.download(request).takeWhile { event -> handle(run, location, event) }.collect()

        run.abort?.let { return it }
        return when (val end = run.terminal) {
            is EngineEvent.Finished -> {
                jobs.setStatus(job.id, JobStatus.SAVING)
                val problems = run.counts.failed > 0 || run.publishProblems > 0
                Outcome(if (problems) JobStatus.FINISHED_WITH_PROBLEMS else JobStatus.FINISHED)
            }
            is EngineEvent.Failed -> when (end.code) {
                ErrorCode.CANCELLED -> Outcome(JobStatus.CANCELLED)
                ErrorCode.INTERRUPTED -> Outcome(JobStatus.INTERRUPTED, ErrorCode.INTERRUPTED, end.detail)
                else -> failed(end.code, end.detail)
            }
            else -> failed(ErrorCode.UNKNOWN, NO_RESULT_DETAIL)
        }
    }

    /** Records one engine event. Returns false to stop collecting, which also stops the engine. */
    private suspend fun handle(run: Run, location: OutputLocation, event: EngineEvent): Boolean {
        val jobId = run.job.id
        when (event) {
            is EngineEvent.Started -> jobs.updateStarted(jobId, event.owner, event.title, event.total)

            is EngineEvent.Progress -> {
                run.counts = event.counts
                val now = clock.now()
                // A clock that jumps backwards must not silence progress.
                if (now - run.countsWrittenAt >= COUNTS_WRITE_INTERVAL_MS || now < run.countsWrittenAt) {
                    run.countsWrittenAt = now
                    jobs.updateCounts(jobId, event.counts)
                }
            }

            is EngineEvent.FileSaved -> return saveFile(run, location, event)

            is EngineEvent.Problem -> jobs.addProblem(
                JobProblem(jobId, event.problem.item, event.problem.code, event.problem.detail),
            )

            is EngineEvent.Finished -> {
                run.counts = event.counts
                run.terminal = event
                return false
            }

            is EngineEvent.Failed -> {
                // Engines that fail early send empty counts; keep what was seen so far.
                if (event.counts != Counts()) run.counts = event.counts
                run.terminal = event
                return false
            }
        }
        return true
    }

    private suspend fun saveFile(run: Run, location: OutputLocation, event: EngineEvent.FileSaved): Boolean {
        val job = run.job
        val file = File(event.path)
        val published = try {
            storage.publish(location, file, event.mediaType)
        } catch (e: StorageFullException) {
            run.abort = failed(ErrorCode.STORAGE_FULL, e.describe())
            return false
        } catch (e: FolderUnavailableException) {
            run.abort = failed(ErrorCode.FOLDER_UNAVAILABLE, e.describe())
            return false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn("Could not move ${file.name} for job ${job.id}", e)
            run.publishProblems++
            jobs.addProblem(JobProblem(job.id, file.name, ErrorCode.UNKNOWN, e.describe()))
            return true
        }

        jobs.addSavedItem(
            SavedItem(
                jobId = job.id,
                targetKey = job.target.key,
                mediaId = event.mediaId,
                mediaType = event.mediaType,
                ref = published.ref,
                displayName = published.displayName,
                bytes = if (published.bytes > 0) published.bytes else event.bytes,
                savedAt = clock.now(),
            ),
        )
        if (!run.folderSet) {
            jobs.setFolder(job.id, published.displayFolder, published.folderRef)
            run.folderSet = true
        }
        val canBeThumb = event.mediaType == MediaType.PHOTO || event.mediaType == MediaType.VIDEO
        if (!run.thumbSet && canBeThumb && run.thumbAttempts < MAX_THUMB_ATTEMPTS) {
            run.thumbAttempts++
            val thumb = try {
                storage.createThumbnail(published.ref, event.mediaType, job.id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn("Could not make a thumbnail for job ${job.id}", e)
                null
            }
            if (thumb != null) {
                jobs.setThumb(job.id, thumb)
                run.thumbSet = true
            }
        }
        return true
    }

    /** Always runs, even when the job was cancelled, so no job is left looking as if it still runs. */
    private suspend fun conclude(run: Run, outcome: Outcome) {
        val jobId = run.job.id
        run.location?.let { location ->
            quietly("clean up the work folder of job $jobId") { storage.cleanUp(location) }
        }
        if (!run.started) {
            // Nothing was downloaded yet. A cancelled job is simply dropped; one stopped by the
            // system stays queued for the next run.
            when (outcome.status) {
                JobStatus.CANCELLED -> {
                    quietly("remove job $jobId") { jobs.remove(jobId) }
                    return
                }
                JobStatus.INTERRUPTED -> return
                else -> Unit
            }
        }
        if (outcome.error == ErrorCode.LOGIN_EXPIRED) {
            quietly("mark the login as expired") { sessions.markExpired() }
        }
        quietly("record the end of job $jobId") {
            jobs.finish(jobId, outcome.status, run.counts, outcome.error, outcome.detail)
        }
        _active.value = null
        quietly("announce the end of job $jobId") {
            jobs.get(jobId)?.let { listener.onJobEnded(it) }
        }
    }

    private suspend fun quietly(what: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            log.warn("Could not $what", e)
        }
    }

    private fun failed(code: ErrorCode, detail: String = "") = Outcome(JobStatus.FAILED, code, detail)

    private fun Throwable.describe(): String = message ?: javaClass.simpleName

    private class Outcome(val status: JobStatus, val error: ErrorCode? = null, val detail: String = "")

    /** Mutable state of the job being run. Touched only by the coroutine running it. */
    private class Run(val job: DownloadJob) {
        var location: OutputLocation? = null
        var started = false
        // A resumed job that stops before the engine reports anything keeps its earlier numbers.
        var counts = job.counts
        var countsWrittenAt = Long.MIN_VALUE / 2
        var terminal: EngineEvent? = null
        var abort: Outcome? = null
        var publishProblems = 0
        // A resumed job keeps the folder and thumbnail from its first run.
        var folderSet = job.folderRef != null
        var thumbSet = job.thumbPath != null
        var thumbAttempts = 0
    }

    private companion object {
        const val COUNTS_WRITE_INTERVAL_MS = 250L
        const val MAX_THUMB_ATTEMPTS = 3
        // Technical text for the details screen, like an exception message.
        const val NO_RESULT_DETAIL = "The engine stopped without reporting a result."
    }
}
