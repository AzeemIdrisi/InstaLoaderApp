package com.alphacorp.instaloader.downloadservice

import android.app.job.JobParameters
import android.app.job.JobService
import android.os.Build
import androidx.annotation.RequiresApi
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Runs the queue as a user-initiated data transfer on Android 14 and above, which has no six-hour
 * limit and waits for a network by itself.
 */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
@AndroidEntryPoint
class QueueJobService : JobService() {

    @Inject lateinit var worker: QueueWorker
    @Inject lateinit var reporter: ProgressReporter
    @Inject lateinit var notifications: DownloadNotifications
    @Inject lateinit var log: DownloadLog

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var reporting: Job? = null
    private var current: JobParameters? = null

    override fun onStartJob(params: JobParameters): Boolean {
        try {
            setNotification(
                params,
                DownloadNotifications.PROGRESS_ID,
                notifications.progress(null, 0),
                JOB_END_NOTIFICATION_POLICY_REMOVE,
            )
        } catch (e: RuntimeException) {
            log.warn("Could not attach the progress notification to the download job", e)
        }
        val started = worker.start(params) {
            if (current === params) {
                current = null
                stopReporting()
                jobFinished(params, false)
            }
        }
        // False only while a worker stopped a moment ago is still recording its job. It schedules a
        // new job as soon as it is done.
        if (!started) return false
        current = params
        reporting = scope.launch { reporter.report() }
        return true
    }

    /** Returns true to have the system start the transfer again when it can. */
    override fun onStopJob(params: JobParameters): Boolean {
        val mode = when (params.stopReason) {
            JobParameters.STOP_REASON_USER, JobParameters.STOP_REASON_CANCELLED_BY_APP -> StopMode.FINAL
            JobParameters.STOP_REASON_CONSTRAINT_CONNECTIVITY -> StopMode.REQUEUE_FOR_NETWORK
            else -> StopMode.REQUEUE
        }
        if (current === params) current = null
        stopReporting()
        worker.stop(params, mode)
        return mode != StopMode.FINAL
    }

    override fun onDestroy() {
        current?.let { worker.stop(it, StopMode.REQUEUE) }
        current = null
        scope.cancel()
        super.onDestroy()
    }

    private fun stopReporting() {
        reporting?.cancel()
        reporting = null
    }
}
