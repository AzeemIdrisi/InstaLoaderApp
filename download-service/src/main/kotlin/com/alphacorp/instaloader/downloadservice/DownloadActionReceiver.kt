package com.alphacorp.instaloader.downloadservice

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.alphacorp.instaloader.core.common.ApplicationScope
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Receives the Cancel button of the progress notification. */
@AndroidEntryPoint
class DownloadActionReceiver : BroadcastReceiver() {

    @Inject lateinit var controller: DownloadController
    @Inject lateinit var log: DownloadLog

    @Inject
    @ApplicationScope
    lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_CANCEL) return
        val jobId = intent.getLongExtra(DownloadIntents.EXTRA_JOB_ID, NO_JOB)
        if (jobId == NO_JOB) return
        val pending = goAsync()
        scope.launch {
            try {
                controller.cancel(jobId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn("Could not cancel job $jobId", e)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val ACTION_CANCEL = "com.alphacorp.instaloader.downloadservice.action.CANCEL"
        private const val NO_JOB = -1L

        fun cancelIntent(context: Context, jobId: Long): Intent =
            Intent(context, DownloadActionReceiver::class.java)
                .setAction(ACTION_CANCEL)
                .putExtra(DownloadIntents.EXTRA_JOB_ID, jobId)
    }
}
