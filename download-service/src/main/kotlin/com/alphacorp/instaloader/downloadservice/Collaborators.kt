package com.alphacorp.instaloader.downloadservice

import android.util.Log
import com.alphacorp.instaloader.core.model.DownloadJob
import javax.inject.Inject

/** Told about job endings so results can be announced outside the app. */
interface JobListener {
    /** [job] reached FINISHED, FINISHED_WITH_PROBLEMS, FAILED, CANCELLED or INTERRUPTED. */
    suspend fun onJobEnded(job: DownloadJob)

    /** The job was put back in the queue; anything announced about its last ending is stale. */
    fun onJobRequeued(jobId: Long)
}

/** Starts whatever keeps the process alive while the queue runs. Must not throw. */
fun interface WorkStarter {
    fun start()
}

/** Logging that does not tie the queue logic to Android. */
interface DownloadLog {
    fun warn(message: String, error: Throwable? = null)
}

class LogcatDownloadLog @Inject constructor() : DownloadLog {
    override fun warn(message: String, error: Throwable?) {
        Log.w(TAG, message, error)
    }

    private companion object {
        const val TAG = "DownloadService"
    }
}
