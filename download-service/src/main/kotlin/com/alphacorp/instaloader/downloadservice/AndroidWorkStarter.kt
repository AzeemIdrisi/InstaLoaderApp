package com.alphacorp.instaloader.downloadservice

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Starts the background host for the queue: a user-initiated data transfer job from Android 14,
 * a foreground service before that. When Android refuses, jobs simply stay queued.
 */
@Singleton
class AndroidWorkStarter @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val gate: WorkerGate,
    private val worker: QueueWorker,
    private val log: DownloadLog,
) : WorkStarter {

    override fun start() {
        val useJob = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
        if (!gate.requestStart()) {
            // A host is believed to be on its way. A scheduled job can vanish without telling us
            // (the user stops it before it starts), so check that one really exists.
            if (!useJob || worker.isRunning || jobPending()) return
        }
        val started = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) scheduleJob() else startService()
        } catch (e: RuntimeException) {
            // ForegroundServiceStartNotAllowedException, SecurityException and scheduler errors.
            log.warn("Android refused to start the download queue", e)
            false
        }
        if (!started) gate.hostStopped()
    }

    private fun startService(): Boolean {
        ContextCompat.startForegroundService(context, Intent(context, QueueForegroundService::class.java))
        return true
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun scheduleJob(): Boolean {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return false
        val job = JobInfo.Builder(JOB_ID, ComponentName(context, QueueJobService::class.java))
            .setUserInitiated(true)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setEstimatedNetworkBytes(JobInfo.NETWORK_BYTES_UNKNOWN.toLong(), JobInfo.NETWORK_BYTES_UNKNOWN.toLong())
            .build()
        val result = scheduler.schedule(job)
        if (result != JobScheduler.RESULT_SUCCESS) log.warn("The download job could not be scheduled")
        return result == JobScheduler.RESULT_SUCCESS
    }

    private fun jobPending(): Boolean = try {
        context.getSystemService(JobScheduler::class.java)?.getPendingJob(JOB_ID) != null
    } catch (e: RuntimeException) {
        log.warn("Could not look up the download job", e)
        true
    }

    private companion object {
        const val JOB_ID = 3001
    }
}
