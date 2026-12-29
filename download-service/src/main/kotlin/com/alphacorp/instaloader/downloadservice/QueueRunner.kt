package com.alphacorp.instaloader.downloadservice

import com.alphacorp.instaloader.core.common.Clock
import com.alphacorp.instaloader.core.common.NetworkMonitor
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
import com.alphacorp.instaloader.core.model.Session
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Why the queue stands still although jobs are waiting. The next job would hit the same wall. */
data class QueuePause(val reason: ErrorCode, val since: Long)

/** What becomes of the running job when the caller of [QueueRunner.runQueue] is cancelled. */
enum class StopMode {
    /** It is interrupted; only the user resumes it. */
    FINAL,
    /** The system will run the queue again, so the job goes back to its place. */
    REQUEUE,
    /** Same, because the connection went away. */
    REQUEUE_FOR_NETWORK,
}

/**
 * Runs queued jobs one at a time and records what happens to them.
 *
 * Two things can stop a running job early and they must not be confused: the user cancelling it
 * ([cancel], ends as CANCELLED) and the caller of [runQueue] being cancelled because the system
 * stopped the background work (see [StopMode]).
 *
 * A lost connection is not a failure: the job waits in the queue and goes on by itself. Errors
 * that would hit every other job as well fail one job and pause the queue.
 */
@Singleton
class QueueRunner @Inject constructor(
    private val jobs: JobRepository,
    private val sessions: SessionRepository,
    private val settings: SettingsRepository,
    private val storage: DownloadStorage,
    private val engines: EngineRegistry,
    private val clock: Clock,
    private val network: NetworkMonitor,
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

    @Volatile private var stopMode = StopMode.FINAL

    private var orphansRecovered = false

    private val _pause = MutableStateFlow<QueuePause?>(null)

    /** Set while the queue is held back; cleared by [clearPause] or, for some reasons, by itself. */
    val pause: StateFlow<QueuePause?> = _pause.asStateFlow()

    private val _waitingForNetwork = MutableStateFlow(false)
    val waitingForNetwork: StateFlow<Boolean> = _waitingForNetwork.asStateFlow()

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

    /** Runs queued jobs until none are left or the queue is paused. A second caller waits its turn. */
    suspend fun runQueue() {
        runLock.withLock {
            stopMode = StopMode.FINAL
            recoverOrphansLocked()
            while (_pause.value == null && jobs.nextQueued() != null) {
                currentCoroutineContext().ensureActive()
                awaitNetwork()
                val next = jobs.nextQueued() ?: break
                val outcome = runOne(next) ?: continue
                when {
                    outcome.postponed -> delay(RETRY_DELAYS_MS[next.attempts.coerceAtMost(RETRY_DELAYS_MS.lastIndex)])
                    outcome.error in PAUSING_ERRORS -> pauseFor(outcome.error!!)
                    // A job that is still queued could not be recorded; stop rather than spin.
                    jobs.get(next.id)?.status == JobStatus.QUEUED -> {
                        log.warn("Job ${next.id} is still queued after running; leaving the queue")
                        break
                    }
                }
            }
        }
    }

    /** Call right before cancelling the caller of [runQueue]. */
    fun announceStop(mode: StopMode) {
        stopMode = mode
    }

    /** The user wants the queue to go on. */
    fun clearPause() {
        _pause.value = null
    }

    /** Lifts a pause whose reason has gone away. */
    suspend fun refreshPause() {
        val current = _pause.value ?: return
        val over = when (current.reason) {
            ErrorCode.RATE_LIMITED -> clock.now() - current.since >= RATE_LIMIT_PAUSE_MS
            ErrorCode.LOGIN_EXPIRED -> sessions.usableSession() != null
            else -> false
        }
        if (over) _pause.compareAndSet(current, null)
    }

    /**
     * Stops [jobId] on the user's behalf. A job that never ran is deleted so it leaves no history
     * entry; one that did keeps its entry and files.
     */
    suspend fun cancel(jobId: Long) {
        claimLock.withLock {
            if (claimedId == jobId) {
                cancelRequested = true
                jobs.markStopping(jobId)
                claimedWork?.cancel()
            } else {
                jobs.get(jobId)?.takeIf { it.status == JobStatus.QUEUED }?.let { discard(it) }
            }
        }
    }

    private suspend fun discard(job: DownloadJob) {
        if (job.hasRun) jobs.finish(job.id, JobStatus.CANCELLED, Counts()) else jobs.remove(job.id)
    }

    private suspend fun pauseFor(reason: ErrorCode) {
        // Without anything waiting there is nothing to hold back, and a later request must just run.
        if (jobs.nextQueued() != null) _pause.value = QueuePause(reason, clock.now())
    }

    private suspend fun awaitNetwork() {
        if (network.isOnline.first()) return
        jobs.setWaitingForNetwork(true)
        _waitingForNetwork.value = true
        try {
            network.isOnline.first { it }
        } finally {
            _waitingForNetwork.value = false
        }
        jobs.setWaitingForNetwork(false)
    }

    private suspend fun recoverOrphansLocked() {
        if (orphansRecovered) return
        jobs.recoverOrphans(MAX_ATTEMPTS)
        quietly("remove old work folders") { storage.sweepStale() }
        orphansRecovered = true
    }

    /** Null when the job was gone by the time its turn came. */
    private suspend fun runOne(queued: DownloadJob): Outcome? {
        val job = claimLock.withLock {
            val fresh = jobs.get(queued.id)?.takeIf { it.status == JobStatus.QUEUED }
            if (fresh != null) {
                claimedId = fresh.id
                cancelRequested = false
            }
            fresh
        } ?: return null
        var outcome: Outcome? = null
        try {
            coroutineScope {
                // Undispatched so the body always begins, even if a cancel lands right now.
                val work = launch(start = CoroutineStart.UNDISPATCHED) { outcome = execute(job) }
                claimedWork = work
                if (cancelRequested) work.cancel()
                work.join()
            }
        } finally {
            claimedWork = null
            claimedId = null
            _active.value = null
        }
        return outcome
    }

    private suspend fun execute(job: DownloadJob): Outcome {
        val run = Run(job)
        var cancellation: CancellationException? = null
        val outcome = try {
            if (cancelRequested) Outcome(JobStatus.CANCELLED) else retryLater(job, download(run))
        } catch (e: CancellationException) {
            cancellation = e
            when {
                cancelRequested -> Outcome(JobStatus.CANCELLED)
                stopMode == StopMode.REQUEUE -> postponed(null)
                stopMode == StopMode.REQUEUE_FOR_NETWORK -> postponed(ErrorCode.NETWORK)
                else -> Outcome(JobStatus.INTERRUPTED, ErrorCode.INTERRUPTED)
            }
        } catch (e: Exception) {
            log.warn("Job ${job.id} failed unexpectedly", e)
            Outcome(JobStatus.FAILED, ErrorCode.UNKNOWN, e.describe())
        }
        withContext(NonCancellable) { conclude(run, outcome) }
        cancellation?.let { throw it }
        return outcome
    }

    /** A lost connection puts the job back in the queue, unless that has not helped several times. */
    private suspend fun retryLater(job: DownloadJob, outcome: Outcome): Outcome = when {
        outcome.error != ErrorCode.NETWORK -> outcome
        !network.isOnline.first() -> postponed(ErrorCode.NETWORK)
        job.attempts + 1 < MAX_ATTEMPTS -> postponed(ErrorCode.NETWORK, countAttempt = true)
        else -> outcome
    }

    private suspend fun download(run: Run): Outcome {
        val job = run.job
        if (storage.access() != StorageAccess.READY) return failed(ErrorCode.FOLDER_UNAVAILABLE)
        jobs.markRunning(job.id)
        run.started = true
        _active.value = job.id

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
        val options = settings.current().options
        run.session = sessions.usableSession()
        val request = DownloadRequest(
            jobId = job.id,
            target = job.target,
            choices = job.choices,
            // Stopping at the first saved item would end a resumed download right where it began.
            options = options.copy(stopAtSaved = options.stopAtSaved && !job.thorough && !job.force && !job.hasRun),
            outputDir = location.workDir.absolutePath,
            tempDir = location.privateDir.absolutePath,
            // A forced download skips only what it has saved itself before it was interrupted.
            knownIds = jobs.knownMediaIds(job.target.key, job.id.takeIf { job.force }),
            session = run.session,
        )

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
            val olderCopies = jobs.savedRefs(job.target.key, event.mediaId)
            storage.publish(location, file, event.mediaType, olderCopies)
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
            // One odd file is a problem of that file; many in a row are not.
            if (++run.unsavedInARow < MAX_UNSAVED_IN_A_ROW) return true
            run.abort = failed(ErrorCode.FOLDER_UNAVAILABLE, e.describe())
            return false
        }
        run.unsavedInARow = 0
        jobs.forgetRefs(published.replaced - published.ref)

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
        // Also when resuming: the save location may have been changed since.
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
                    quietly("remove job $jobId") { discard(run.job) }
                    return
                }
                JobStatus.INTERRUPTED, JobStatus.QUEUED -> return
                else -> Unit
            }
        }
        if (outcome.postponed) {
            quietly("put job $jobId back in the queue") {
                jobs.updateCounts(jobId, run.counts)
                jobs.postpone(jobId, outcome.error, outcome.countAttempt)
            }
            _active.value = null
            return
        }
        val session = run.session
        if (outcome.error == ErrorCode.LOGIN_EXPIRED && session != null) {
            quietly("mark the login as expired") { sessions.markExpired(session) }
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

    private fun postponed(reason: ErrorCode?, countAttempt: Boolean = false) =
        Outcome(JobStatus.QUEUED, reason, countAttempt = countAttempt)

    private class Outcome(
        val status: JobStatus,
        val error: ErrorCode? = null,
        val detail: String = "",
        val countAttempt: Boolean = false,
    ) {
        /** Not over: the job goes on by itself later. */
        val postponed: Boolean get() = status == JobStatus.QUEUED
    }

    /** Mutable state of the job being run. Touched only by the coroutine running it. */
    private class Run(val job: DownloadJob) {
        var location: OutputLocation? = null
        var session: Session? = null
        var started = false
        // Of this run only; the repository adds what earlier runs saved.
        var counts = Counts(total = job.counts.total)
        var countsWrittenAt = Long.MIN_VALUE / 2
        var terminal: EngineEvent? = null
        var abort: Outcome? = null
        var publishProblems = 0
        var unsavedInARow = 0
        var folderSet = false
        // A resumed job keeps the thumbnail from its first run.
        var thumbSet = job.thumbPath != null
        var thumbAttempts = 0
    }

    private companion object {
        const val COUNTS_WRITE_INTERVAL_MS = 250L
        const val MAX_THUMB_ATTEMPTS = 3
        const val MAX_UNSAVED_IN_A_ROW = 5

        /** Runs of one job without the user asking again. */
        const val MAX_ATTEMPTS = 3
        val RETRY_DELAYS_MS = longArrayOf(5_000, 20_000, 60_000)
        const val RATE_LIMIT_PAUSE_MS = 30 * 60 * 1000L

        /** Errors about the phone, the login or Instagram as a whole rather than one target. */
        val PAUSING_ERRORS = setOf(
            ErrorCode.RATE_LIMITED,
            ErrorCode.LOGIN_EXPIRED,
            ErrorCode.CHECKPOINT,
            ErrorCode.STORAGE_FULL,
            ErrorCode.FOLDER_UNAVAILABLE,
            ErrorCode.NETWORK,
        )

        // Technical text for the details screen, like an exception message.
        const val NO_RESULT_DETAIL = "The engine stopped without reporting a result."
    }
}
