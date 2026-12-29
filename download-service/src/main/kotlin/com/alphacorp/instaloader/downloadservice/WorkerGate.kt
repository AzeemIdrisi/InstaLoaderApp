package com.alphacorp.instaloader.downloadservice

import javax.inject.Inject
import javax.inject.Singleton

/**
 * Decides whether a kick has to start a background host (service or job) or whether one is already
 * on its way. A kick that arrives while a host is active is remembered, so the host runs the queue
 * once more before it stops and a job queued at the last moment is never left behind.
 */
@Singleton
class WorkerGate @Inject constructor() {
    private var active = false
    private var again = false

    /** True when the caller must start a host now. False when an active host will pick the work up. */
    @Synchronized
    fun requestStart(): Boolean {
        if (active) {
            again = true
            return false
        }
        active = true
        return true
    }

    /** A host is running, whoever asked for it (the system can restart one on its own). */
    @Synchronized
    fun hostStarted() {
        active = true
    }

    /** Asked by a host after the queue drained. False means the host may stop. */
    @Synchronized
    fun runAgain(): Boolean {
        if (again) {
            again = false
            return true
        }
        active = false
        return false
    }

    /**
     * The host could not start or was stopped by the system. True when a kick arrived meanwhile and
     * nobody has seen to it, so the caller must start a new host.
     */
    @Synchronized
    fun hostStopped(): Boolean {
        val missed = again
        active = false
        again = false
        return missed
    }
}
