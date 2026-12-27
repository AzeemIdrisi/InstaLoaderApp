package com.alphacorp.instaloader.downloadservice

import com.alphacorp.instaloader.core.model.Counts
import com.alphacorp.instaloader.core.model.DownloadChoices
import com.alphacorp.instaloader.core.model.DownloadTarget
import com.alphacorp.instaloader.core.model.EngineEvent
import com.alphacorp.instaloader.core.model.EngineId
import com.alphacorp.instaloader.core.model.ErrorCode
import com.alphacorp.instaloader.core.model.ItemProblem
import com.alphacorp.instaloader.core.model.JobStatus
import com.alphacorp.instaloader.core.model.MediaType
import com.alphacorp.instaloader.core.model.TargetType
import com.alphacorp.instaloader.core.storage.FolderUnavailableException
import com.alphacorp.instaloader.core.storage.StorageAccess
import com.alphacorp.instaloader.core.storage.StorageFullException
import com.alphacorp.instaloader.engine.api.EngineRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import com.alphacorp.instaloader.core.model.Session
import com.alphacorp.instaloader.core.model.SessionCookie
import com.alphacorp.instaloader.core.storage.FileNotSavedException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.advanceUntilIdle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class QueueRunnerTest {
    private val jobs = FakeJobRepository()
    private val sessions = FakeSessionRepository()
    private val storage = FakeStorage()
    private val settings = FakeSettingsRepository()
    private val network = FakeNetwork()
    private val engine = FakeEngine()
    private val listener = RecordingListener()
    private var now = 1_000L
    private val runner = QueueRunner(
        jobs, sessions, settings, storage, EngineRegistry(setOf(engine)), { now }, network, listener, SilentLog,
    )

    private suspend fun queue(username: String = "nasa"): Long =
        jobs.enqueue(DownloadTarget.Profile(username), DownloadChoices(), EngineId.Default)

    private fun file(id: String, type: MediaType = MediaType.PHOTO) = EngineEvent.FileSaved("work/$id", id, type, 5)

    @Test
    fun `finished job records files, folder and thumbnail`() = runTest {
        val id = queue()
        engine.script = {
            emit(EngineEvent.Started(TargetType.PROFILE, owner = "nasa", total = 2))
            emit(file("a.txt", MediaType.OTHER))
            emit(file("b.jpg"))
            emit(EngineEvent.Finished(Counts(saved = 2, total = 2)))
        }

        runner.runQueue()

        val job = jobs.job(id)
        assertEquals(JobStatus.FINISHED, job.status)
        assertEquals(Counts(saved = 2, total = 2), job.counts)
        assertEquals("Downloads/nasa", job.displayFolder)
        assertEquals("thumb/ref/b.jpg", job.thumbPath)
        assertEquals(listOf("a.txt", "b.jpg"), jobs.items.map { it.mediaId })
        assertEquals(
            listOf(JobStatus.RUNNING, JobStatus.SAVING, JobStatus.FINISHED),
            jobs.statuses.map { it.second },
        )
        assertEquals(1, storage.cleaned)
        assertEquals(listOf(id), listener.ended.map { it.id })
        assertNull(runner.active.value)
    }

    @Test
    fun `failed items end as finished with problems`() = runTest {
        val id = queue()
        engine.script = {
            emit(EngineEvent.Problem(ItemProblem("x", ErrorCode.NOT_FOUND)))
            emit(EngineEvent.Finished(Counts(saved = 1, failed = 1)))
        }

        runner.runQueue()

        assertEquals(JobStatus.FINISHED_WITH_PROBLEMS, jobs.job(id).status)
        assertEquals(ErrorCode.NOT_FOUND, jobs.problemList.single().code)
    }

    @Test
    fun `a file that cannot be moved is a problem, not the end of the job`() = runTest {
        val id = queue()
        storage.publishError = IllegalStateException("broken")
        engine.script = {
            emit(file("a.jpg"))
            emit(EngineEvent.Finished(Counts(saved = 1)))
        }

        runner.runQueue()

        assertEquals(JobStatus.FINISHED_WITH_PROBLEMS, jobs.job(id).status)
        assertEquals(1, jobs.problemList.size)
        assertTrue(jobs.items.isEmpty())
    }

    @Test
    fun `storage full stops the engine and fails the job`() = runTest {
        val id = queue()
        storage.publishError = StorageFullException()
        var wentOn = false
        engine.script = {
            emit(file("a.jpg"))
            wentOn = true
            emit(EngineEvent.Finished(Counts(saved = 1)))
        }

        runner.runQueue()

        assertEquals(JobStatus.FAILED, jobs.job(id).status)
        assertEquals(ErrorCode.STORAGE_FULL, jobs.job(id).errorCode)
        assertFalse(wentOn)
        assertEquals(1, storage.cleaned)
    }

    @Test
    fun `folder lost during the download fails the job`() = runTest {
        val id = queue()
        storage.publishError = FolderUnavailableException("gone")
        engine.script = { emit(file("a.jpg")) }

        runner.runQueue()

        assertEquals(ErrorCode.FOLDER_UNAVAILABLE, jobs.job(id).errorCode)
    }

    @Test
    fun `missing storage access fails without starting the engine`() = runTest {
        val id = queue()
        storage.accessState = StorageAccess.NEEDS_ALL_FILES_ACCESS

        runner.runQueue()

        assertEquals(JobStatus.FAILED, jobs.job(id).status)
        assertEquals(ErrorCode.FOLDER_UNAVAILABLE, jobs.job(id).errorCode)
        assertTrue(engine.requests.isEmpty())
        assertEquals(0, storage.prepared)
    }

    @Test
    fun `expired login fails the job and marks the session`() = runTest {
        val id = queue()
        val session = Session("me", "1", listOf(SessionCookie("sessionid", "x")))
        sessions.current = session
        engine.script = { emit(EngineEvent.Failed(ErrorCode.LOGIN_EXPIRED, "401")) }

        runner.runQueue()

        assertEquals(JobStatus.FAILED, jobs.job(id).status)
        assertEquals("401", jobs.job(id).errorDetail)
        assertEquals(session, sessions.expired)
    }

    @Test
    fun `other failures keep the counts seen so far and leave the session alone`() = runTest {
        val id = queue()
        engine.script = {
            emit(EngineEvent.Progress(Counts(saved = 3)))
            emit(EngineEvent.Failed(ErrorCode.NOT_FOUND))
        }

        runner.runQueue()

        assertEquals(ErrorCode.NOT_FOUND, jobs.job(id).errorCode)
        assertEquals(3, jobs.job(id).counts.saved)
        assertNull(sessions.expired)
    }

    @Test
    fun `engine that throws or ends silently fails the job and the queue goes on`() = runTest {
        val throws = queue("a")
        val silent = queue("b")
        val fine = queue("c")
        engine.script = { request ->
            when (request.jobId) {
                throws -> error("boom")
                silent -> Unit
                else -> emit(EngineEvent.Finished(Counts(saved = 1)))
            }
        }

        runner.runQueue()

        assertEquals(JobStatus.FAILED, jobs.job(throws).status)
        assertEquals(ErrorCode.UNKNOWN, jobs.job(silent).errorCode)
        assertEquals(JobStatus.FINISHED, jobs.job(fine).status)
    }

    @Test
    fun `user cancel ends as cancelled and the next job runs`() = runTest {
        val first = queue("a")
        val second = queue("b")
        engine.script = { request ->
            if (request.jobId == first) awaitCancellation()
            emit(EngineEvent.Finished(Counts(saved = 1)))
        }
        val worker = launch { runner.runQueue() }
        runCurrent()
        assertEquals(first, runner.active.value)

        runner.cancel(first)
        worker.join()

        assertEquals(JobStatus.CANCELLED, jobs.job(first).status)
        assertNull(jobs.job(first).errorCode)
        assertEquals(JobStatus.FINISHED, jobs.job(second).status)
        assertEquals(2, storage.cleaned)
    }

    @Test
    fun `system stop ends as interrupted and leaves the rest queued`() = runTest {
        val first = queue("a")
        val second = queue("b")
        engine.script = {
            emit(EngineEvent.Progress(Counts(saved = 7)))
            awaitCancellation()
        }
        val worker = launch { runner.runQueue() }
        runCurrent()

        worker.cancelAndJoin()

        assertEquals(JobStatus.INTERRUPTED, jobs.job(first).status)
        assertEquals(7, jobs.job(first).counts.saved)
        assertEquals(JobStatus.QUEUED, jobs.job(second).status)
        assertEquals(1, storage.cleaned)
        assertNull(runner.active.value)
    }

    @Test
    fun `cancelling a waiting job deletes it`() = runTest {
        val id = queue()

        runner.cancel(id)

        assertTrue(jobs.all.value.isEmpty())
        assertTrue(listener.ended.isEmpty())
    }

    @Test
    fun `cancel reported by the engine is not a failure`() = runTest {
        val id = queue()
        engine.script = { emit(EngineEvent.Failed(ErrorCode.CANCELLED)) }

        runner.runQueue()

        assertEquals(JobStatus.CANCELLED, jobs.job(id).status)
    }

    @Test
    fun `progress writes are throttled and the last counts are kept`() = runTest {
        val id = queue()
        engine.script = {
            for (n in 1..10) {
                now += 100
                emit(EngineEvent.Progress(Counts(saved = n)))
            }
            emit(EngineEvent.Finished(Counts(saved = 10)))
        }

        runner.runQueue()

        assertEquals(listOf(1, 4, 7, 10), jobs.countWrites.map { it.saved })
        assertEquals(10, jobs.job(id).counts.saved)
    }

    @Test
    fun `two callers never run two jobs at once`() = runTest {
        queue("a")
        queue("b")
        var running = 0
        var most = 0
        engine.script = {
            running++
            most = maxOf(most, running)
            kotlinx.coroutines.delay(100)
            running--
            emit(EngineEvent.Finished(Counts(saved = 1)))
        }

        val one = launch { runner.runQueue() }
        val two = launch { runner.runQueue() }
        one.join()
        two.join()

        assertEquals(1, most)
        assertEquals(2, engine.requests.size)
        assertEquals(1, jobs.orphanCalls)
    }

    @Test
    fun `offline the queue waits and then runs by itself`() = runTest {
        val id = queue()
        network.isOnline.value = false
        val worker = launch { runner.runQueue() }
        runCurrent()

        assertTrue(engine.requests.isEmpty())
        assertEquals(ErrorCode.NETWORK, jobs.job(id).errorCode)
        assertTrue(runner.waitingForNetwork.value)

        network.isOnline.value = true
        worker.join()

        assertEquals(JobStatus.FINISHED, jobs.job(id).status)
        assertNull(jobs.job(id).errorCode)
        assertFalse(runner.waitingForNetwork.value)
    }

    @Test
    fun `a connection lost for hours uses up no attempts and keeps the counts`() = runTest {
        val id = queue()
        var runs = 0
        engine.script = {
            if (++runs <= 5) {
                emit(EngineEvent.Progress(Counts(saved = 1, skipped = runs - 1)))
                network.isOnline.value = false
                emit(EngineEvent.Failed(ErrorCode.NETWORK))
            } else {
                emit(EngineEvent.Finished(Counts(saved = 1, skipped = 5)))
            }
        }
        val worker = launch { runner.runQueue() }
        repeat(5) {
            advanceUntilIdle()
            network.isOnline.value = true
        }
        worker.join()

        assertEquals(JobStatus.FINISHED, jobs.job(id).status)
        assertEquals(Counts(saved = 6, skipped = 0), jobs.job(id).counts)
        assertTrue(listener.ended.size == 1)
    }

    @Test
    fun `network errors while online give up after three runs and pause the queue`() = runTest {
        val first = queue("a")
        val second = queue("b")
        engine.script = { emit(EngineEvent.Failed(ErrorCode.NETWORK)) }

        runner.runQueue()

        assertEquals(3, engine.requests.size)
        assertEquals(JobStatus.FAILED, jobs.job(first).status)
        assertEquals(JobStatus.QUEUED, jobs.job(second).status)
        assertEquals(ErrorCode.NETWORK, runner.pause.value?.reason)
    }

    @Test
    fun `a rate limit fails one job and holds back the others`() = runTest {
        val first = queue("a")
        val second = queue("b")
        engine.script = { request ->
            if (request.jobId == first) emit(EngineEvent.Failed(ErrorCode.RATE_LIMITED))
            else emit(EngineEvent.Finished(Counts(saved = 1)))
        }

        runner.runQueue()
        runner.runQueue()

        assertEquals(JobStatus.FAILED, jobs.job(first).status)
        assertEquals(JobStatus.QUEUED, jobs.job(second).status)
        assertEquals(1, engine.requests.size)

        now += 29 * 60_000
        runner.refreshPause()
        assertEquals(ErrorCode.RATE_LIMITED, runner.pause.value?.reason)
        now += 2 * 60_000
        runner.refreshPause()
        runner.runQueue()
        assertEquals(JobStatus.FINISHED, jobs.job(second).status)
    }

    @Test
    fun `an error with nothing waiting does not hold back later downloads`() = runTest {
        queue()
        engine.script = { emit(EngineEvent.Failed(ErrorCode.RATE_LIMITED)) }

        runner.runQueue()

        assertNull(runner.pause.value)
    }

    @Test
    fun `a system stop that will be repeated puts the job back in its place`() = runTest {
        val first = queue("a")
        queue("b")
        engine.script = {
            emit(EngineEvent.Progress(Counts(saved = 7)))
            awaitCancellation()
        }
        val worker = launch { runner.runQueue() }
        runCurrent()

        runner.announceStop(StopMode.REQUEUE_FOR_NETWORK)
        worker.cancelAndJoin()

        val job = jobs.job(first)
        assertEquals(JobStatus.QUEUED, job.status)
        assertEquals(ErrorCode.NETWORK, job.errorCode)
        assertEquals(7, job.counts.saved)
        assertEquals(first, jobs.nextQueued()?.id)
        assertTrue(listener.ended.isEmpty())
    }

    @Test
    fun `cancel shows as stopping and frees the target at once`() = runTest {
        val id = queue()
        val release = CompletableDeferred<Unit>()
        engine.script = {
            try {
                awaitCancellation()
            } finally {
                withContext(NonCancellable) { release.await() }
            }
        }
        val worker = launch { runner.runQueue() }
        runCurrent()

        runner.cancel(id)
        runCurrent()
        assertEquals(JobStatus.STOPPING, jobs.job(id).status)
        assertNull(jobs.activeJobFor("profile:nasa"))

        release.complete(Unit)
        worker.join()
        assertEquals(JobStatus.CANCELLED, jobs.job(id).status)
    }

    @Test
    fun `cancelling a resumed job that is waiting keeps its entry and counts`() = runTest {
        val id = queue()
        engine.script = {
            emit(EngineEvent.Progress(Counts(saved = 30)))
            emit(EngineEvent.Failed(ErrorCode.NOT_FOUND))
        }
        runner.runQueue()
        jobs.requeue(id, EngineId.Default)

        runner.cancel(id)

        assertEquals(JobStatus.CANCELLED, jobs.job(id).status)
        assertEquals(30, jobs.job(id).counts.saved)
    }

    @Test
    fun `stop at saved applies to repeated downloads only`() = runTest {
        settings.update { it.copy(options = it.options.copy(stopAtSaved = true)) }
        queue("plain")
        jobs.enqueue(DownloadTarget.Profile("thorough"), DownloadChoices(), EngineId.Default, thorough = true)
        val forced = jobs.enqueue(DownloadTarget.Profile("forced"), DownloadChoices(), EngineId.Default, force = true)

        runner.runQueue()
        jobs.requeue(1, EngineId.Default)
        runner.runQueue()

        assertEquals(listOf(true, false, false, false), engine.requests.map { it.options.stopAtSaved })
        assertEquals(listOf(null, null, forced, null), jobs.knownFor)
    }

    @Test
    fun `a newer copy takes the place of the older one`() = runTest {
        engine.script = {
            emit(file("a.jpg"))
            emit(EngineEvent.Finished(Counts(saved = 1)))
        }
        queue()
        runner.runQueue()
        storage.copy = "-2"
        queue()
        runner.runQueue()

        assertEquals(listOf("ref/a.jpg-2"), jobs.items.map { it.ref })
        assertEquals(listOf("ref/a.jpg"), jobs.forgotten)
    }

    @Test
    fun `many unsaved files in a row end the job`() = runTest {
        val id = queue()
        storage.publishError = FileNotSavedException("broken")
        engine.script = {
            repeat(20) { emit(file("$it.jpg")) }
            emit(EngineEvent.Finished(Counts(saved = 20)))
        }

        runner.runQueue()

        assertEquals(ErrorCode.FOLDER_UNAVAILABLE, jobs.job(id).errorCode)
        assertEquals(5, jobs.problemList.size)
    }
}
