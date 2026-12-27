package com.alphacorp.instaloader.downloadservice

import com.alphacorp.instaloader.core.model.DownloadChoices
import com.alphacorp.instaloader.core.model.DownloadTarget
import com.alphacorp.instaloader.core.model.EngineId
import com.alphacorp.instaloader.core.model.ErrorCode
import com.alphacorp.instaloader.core.model.JobStatus
import com.alphacorp.instaloader.engine.api.EngineRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultDownloadControllerTest {
    private val jobs = FakeJobRepository()
    private val settings = FakeSettingsRepository()
    private val listener = RecordingListener()
    private val network = FakeNetwork()
    private var starts = 0
    private val profile = DownloadTarget.Profile("nasa")

    private fun TestScope.controller(): DefaultDownloadController {
        val runner = QueueRunner(
            jobs, FakeSessionRepository(), settings, FakeStorage(), EngineRegistry(setOf(FakeEngine())),
            { 0L }, network, listener, SilentLog,
        )
        return DefaultDownloadController(jobs, settings, runner, { starts++ }, listener, network, this, SilentLog)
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
    fun `download again queues a forced job and keeps what is known`() = runTest {
        val choices = DownloadChoices(limit = 3)
        val id = jobs.enqueue(profile, choices, EngineId.INSTALOADER)
        jobs.setStatus(id, JobStatus.FINISHED)

        assertEquals(EnqueueResult.Queued(id + 1), controller().downloadAgain(id))

        assertTrue(jobs.forgotten.isEmpty())
        assertEquals(JobStatus.FINISHED, jobs.job(id).status)
        assertEquals(choices, jobs.job(id + 1).choices)
        assertTrue(jobs.job(id + 1).force)
        assertEquals(EnqueueResult.AlreadyQueued(id + 1), controller().downloadAgain(id))
        assertNull(controller().downloadAgain(99))
    }

    @Test
    fun `only a repeat of a complete download may stop early`() = runTest {
        val controller = controller()
        controller.enqueue(profile, DownloadChoices(limit = 50))
        assertTrue(jobs.job(1).thorough)
        jobs.setStatus(1, JobStatus.FINISHED)

        controller.enqueue(profile, DownloadChoices(limit = 50))
        assertFalse(jobs.job(2).thorough)
        jobs.setStatus(2, JobStatus.FINISHED)

        controller.enqueue(profile, DownloadChoices(limit = null))
        assertTrue(jobs.job(3).thorough)
        jobs.setStatus(3, JobStatus.FINISHED)

        controller.retryMissing(3)
        assertTrue(jobs.job(4).thorough)
    }

    @Test
    fun `waiting jobs say so while offline`() = runTest {
        network.isOnline.value = false

        controller().enqueue(profile, DownloadChoices())
        runCurrent()

        assertEquals(ErrorCode.NETWORK, jobs.job(1).errorCode)
        assertEquals(1, starts)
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
        assertFalse(gate.hostStopped())
        assertTrue(gate.requestStart())
    }

    @Test
    fun `a kick that arrives while the host is being stopped is not lost`() {
        val gate = WorkerGate()
        gate.requestStart()
        gate.requestStart()
        assertTrue(gate.hostStopped())
        assertFalse(gate.hostStopped())
    }
}
