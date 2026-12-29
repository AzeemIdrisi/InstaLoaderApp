package com.alphacorp.instaloader.downloadservice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import com.alphacorp.instaloader.core.common.IoDispatcher
import com.alphacorp.instaloader.core.designsystem.text.JobStatusText
import com.alphacorp.instaloader.core.model.DownloadJob
import com.alphacorp.instaloader.core.model.JobStatus
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Builds and posts every notification of the download queue. */
@Singleton
class DownloadNotifications @Inject constructor(
    @param:ApplicationContext private val context: Context,
    @param:IoDispatcher private val io: CoroutineDispatcher,
    private val log: DownloadLog,
) : JobListener {

    private val manager: NotificationManager? = context.getSystemService(NotificationManager::class.java)

    @Volatile private var channelsReady = false

    /** Creates the channels and removes the one used by version 2. Safe to call repeatedly. */
    fun ensureChannels() {
        if (channelsReady || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = manager ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_PROGRESS,
                context.getString(R.string.dl_channel_progress),
                NotificationManager.IMPORTANCE_LOW,
            ).apply { setShowBadge(false) },
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_RESULTS,
                context.getString(R.string.dl_channel_results),
                NotificationManager.IMPORTANCE_DEFAULT,
            ),
        )
        manager.deleteNotificationChannel(LEGACY_CHANNEL)
        channelsReady = true
    }

    /** The ongoing notification: [job] is the one running now, or null while the queue starts up. */
    fun progress(job: DownloadJob?, waiting: Int): Notification {
        ensureChannels()
        val builder = NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.dl_ic_download)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion(CHANNEL_PROGRESS, R.string.dl_public_in_progress))
            .setContentIntent(openApp(DownloadIntents.ACTION_OPEN_QUEUE, job?.id))

        if (job == null) {
            builder.setContentTitle(context.getString(R.string.dl_starting))
                .setProgress(0, 0, true)
        } else {
            val fraction = job.counts.fraction
            builder.setContentTitle(JobStatusText.name(context, job))
                .setContentText(JobStatusText.line(context, job))
                .setProgress(
                    PROGRESS_MAX,
                    fraction?.let { (it * PROGRESS_MAX).toInt() } ?: 0,
                    fraction == null || job.status == JobStatus.SAVING,
                )
                .addAction(0, context.getString(R.string.dl_action_cancel), cancelIntent(job.id))
        }
        if (waiting > 0) {
            builder.setSubText(context.resources.getQuantityString(R.plurals.dl_more_waiting, waiting, waiting))
        }
        return builder.build()
    }

    /** Replaces the ongoing notification. Does nothing when the user has turned notifications off. */
    fun postProgress(job: DownloadJob?, waiting: Int) {
        post(null, PROGRESS_ID, progress(job, waiting))
    }

    override suspend fun onJobEnded(job: DownloadJob) {
        val announce = when (job.status) {
            JobStatus.FINISHED,
            JobStatus.FINISHED_WITH_PROBLEMS,
            JobStatus.FAILED,
            JobStatus.INTERRUPTED -> true
            // The user cancelled it; telling them so is noise.
            else -> false
        }
        if (!announce || appInForeground()) return
        val thumbnail = job.thumbPath?.let { path ->
            withContext(io) { runCatching { BitmapFactory.decodeFile(path) }.getOrNull() }
        }
        post(resultTag(job.id), RESULT_ID, result(job, thumbnail))
    }

    override fun onJobRequeued(jobId: Long) {
        try {
            manager?.cancel(resultTag(jobId), RESULT_ID)
        } catch (e: RuntimeException) {
            log.warn("Could not remove the notification of job $jobId", e)
        }
    }

    private fun result(job: DownloadJob, thumbnail: Bitmap?): Notification {
        ensureChannels()
        val failed = job.status == JobStatus.FAILED
        return NotificationCompat.Builder(context, CHANNEL_RESULTS)
            .setSmallIcon(R.drawable.dl_ic_download)
            .setContentTitle(JobStatusText.name(context, job))
            .setContentText(JobStatusText.line(context, job))
            .setStyle(NotificationCompat.BigTextStyle().bigText(JobStatusText.line(context, job)))
            .setLargeIcon(thumbnail)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(if (failed) NotificationCompat.CATEGORY_ERROR else NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion(CHANNEL_RESULTS, R.string.dl_public_finished))
            .setContentIntent(openApp(DownloadIntents.ACTION_OPEN_JOB, job.id))
            .build()
    }

    /** What the lock screen shows when the user hides sensitive content: no account names. */
    private fun publicVersion(channel: String, titleRes: Int): Notification =
        NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.dl_ic_download)
            .setContentTitle(context.getString(titleRes))
            .build()

    private fun openApp(action: String, jobId: Long?): PendingIntent? {
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return null
        intent.setAction(action)
            .setPackage(context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (jobId != null) intent.putExtra(DownloadIntents.EXTRA_JOB_ID, jobId)
        // Extras do not make pending intents distinct, so the request code has to.
        val requestCode = if (action == DownloadIntents.ACTION_OPEN_JOB && jobId != null) jobId.hashCode() else 0
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun cancelIntent(jobId: Long): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            // One per job, so a stale Cancel button can never stop the job that came after it.
            jobId.hashCode(),
            DownloadActionReceiver.cancelIntent(context, jobId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun post(tag: String?, id: Int, notification: Notification) {
        try {
            manager?.notify(tag, id, notification)
        } catch (e: RuntimeException) {
            log.warn("Could not post a notification", e)
        }
    }

    private suspend fun appInForeground(): Boolean = withContext(Dispatchers.Main.immediate) {
        ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
    }

    private fun resultTag(jobId: Long) = "job:$jobId"

    companion object {
        const val CHANNEL_PROGRESS = "progress"
        const val CHANNEL_RESULTS = "results"

        /** Id of the ongoing notification, shared by the service and the job. */
        const val PROGRESS_ID = 2001

        private const val RESULT_ID = 2002
        private const val LEGACY_CHANNEL = "download_progress"
        private const val PROGRESS_MAX = 1000
    }
}
