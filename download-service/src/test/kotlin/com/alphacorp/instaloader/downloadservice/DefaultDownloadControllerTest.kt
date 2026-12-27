package com.alphacorp.instaloader.downloadservice

import com.alphacorp.instaloader.core.model.DownloadChoices
import com.alphacorp.instaloader.core.model.DownloadTarget
import com.alphacorp.instaloader.core.model.EngineId
import com.alphacorp.instaloader.core.model.JobStatus
import com.alphacorp.instaloader.engine.api.EngineRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultDownloadControllerTest {
    private val jobs = FakeJobRepository()
    private val settings = FakeSettingsRepository()
    private val listener = RecordingListener()
    private var starts = 0
    private val profile = DownloadTarget.Profile("nasa")

    private fun TestScope.controller(): DefaultDownloadController {
        val runner = QueueRunner(
            jobs, FakeSessionRepository(), settings, FakeStorage(), EngineRegistry(setOf(FakeEngine())),
            { 0L }, listener, SilentLog,
        )
        return DefaultDownloadController(jobs, settings, runner, { starts++ }, listener, this, SilentLog)
    }

    @Test
    fun `enqueue uses the default engine, remembers profile choices and starts the queue`() = runTest {
        settings.update { it.copy(engine = EngineId.GALLERY_DL) }
        val choices = DownloadChoices(limit = 7)

        val result = controller().enqueue(profile, choices)
        runCurrent()

        assertEquals(EnqueueResult.Queued(1), result)
        assertEquals(EngineId.GALLERY_DL, jobs.job(1).engine)
        assertEquals(choices, settings.current().lastChoices)
        assertEquals(1, starts)
    }

    @Test
    fun `the same target is not queued twice`() = runTest {
        val controller = controller()
        controller.enqueue(profile, DownloadChoices())

        assertEquals(EnqueueResult.AlreadyQueued(1), controller.enqueue(profile, DownloadChoices()))
        assertEquals(1, jobs.all.value.size)
    }

    @Test
    fun `resume requeues with the current engine`() = runTest {
        val id = jobs.enqueue(profile, DownloadChoices(), EngineId.INSTALOADER)
        jobs.setStatus(id, JobStatus.INTERRUPTED)
        settings.update { it.copy(engine = EngineId.YT_DLP) }

        controller().resume(id)

        assertEquals(JobStatus.QUEUED, jobs.job(id).status)
        assertEquals(EngineId.YT_DLP, jobs.job(id).engine)
        assertEquals(listOf(id), listener.requeued)
    }

    @Test
    fun `download again forgets saved files and queues a new job`() = runTest {
        val choices = DownloadChoices(limit = 3)
        val id = jobs.enqueue(profile, choices, EngineId.INSTALOADER)
        jobs.setStatus(id, JobStatus.FINISHED)

        controller().downloadAgain(id)

        assertEquals(listOf(profile.key), jobs.forgotten)
        assertEquals(JobStatus.FINISHED, jobs.job(id).status)
        assertEquals(choices, jobs.job(id + 1).choices)
        assertEquals(JobStatus.QUEUED, jobs.job(id + 1).status)
    }

    @Test
    fun `kick does nothing when nothing is queued`() = runTest {
        controller().kick()
        runCurrent()

        assertEquals(0, starts)
    }

    @Test
    fun `gate remembers a kick that arrives while a host is active`() {
        val gate = WorkerGate()
        assertTrue(gate.requestStart())
        assertFalse(gate.requestStart())
        assertTrue(gate.runAgain())
        assertFalse(gate.runAgain())
        assertTrue(gate.requestStart())
        gate.hostStopped()
        assertTrue(gate.requestStart())
    }
}
