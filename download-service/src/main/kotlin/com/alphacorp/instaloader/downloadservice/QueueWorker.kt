package com.alphacorp.instaloader.downloadservice

import com.alphacorp.instaloader.core.common.ApplicationScope
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The one coroutine that drains the queue on behalf of a host (the foreground service or the
 * user-initiated job). It lives in the application scope, so a host that is torn down while a job
 * is being recorded as interrupted does not cut that write short.
 */
@Singleton
class QueueWorker @Inject constructor(
    private val runner: QueueRunner,
    private val gate: WorkerGate,
    private val starter: Provider<WorkStarter>,
    @param:ApplicationScope private val scope: CoroutineScope,
    private val log: DownloadLog,
) {
    private val lock = Any()
    private var running = false
    private var owner: Any? = null
    private var work: Job? = null

    val isRunning: Boolean get() = synchronized(lock) { running }

    /**
     * Starts draining the queue for [owner]. Returns false when a worker is already draining it.
     * [onDone] is called on the main thread exactly once per successful start, after the last job
     * has been recorded, whether the worker finished or was stopped.
     */
    @OptIn(DelicateCoroutinesApi::class, ExperimentalCoroutinesApi::class)
    fun start(owner: Any, onDone: () -> Unit): Boolean = synchronized(lock) {
        if (running) {
            // Possibly one that is just being stopped; it starts a new host when it is done.
            gate.requestStart()
            return false
        }
        running = true
        this.owner = owner
        gate.hostStarted()
        // Atomic: a stop that arrives before the first dispatch must still release the claim.
        work = scope.launch(start = CoroutineStart.ATOMIC) {
            try {
                drain()
            } finally {
                withContext(NonCancellable + Dispatchers.Main) { onDone() }
            }
        }
        true
    }

    /** Stops the worker started by [owner]; [mode] says what becomes of the running job. */
    fun stop(owner: Any, mode: StopMode) {
        synchronized(lock) {
            if (running && this.owner === owner) {
                runner.announceStop(mode)
                work?.cancel()
            }
        }
    }

    private suspend fun drain() {
        try {
            while (true) {
                runner.runQueue()
                // Deciding to stop and giving up the "running" claim must be one step, or a kick
                // arriving in between would be told a worker is still on it.
                val more = synchronized(lock) {
                    if (gate.runAgain()) {
                        true
                    } else {
                        running = false
                        owner = null
                        false
                    }
                }
                if (!more) return
            }
        } catch (e: CancellationException) {
            release()
            throw e
        } catch (e: Exception) {
            log.warn("The download queue stopped unexpectedly", e)
            release()
        }
    }

    private fun release() {
        val missedKick = synchronized(lock) {
            running = false
            owner = null
            gate.hostStopped()
        }
        if (missedKick) starter.get().start()
    }
}
