package com.alphacorp.instaloader.downloadservice

/** Intents this module sends to the app's launcher activity when a notification is tapped. */
object DownloadIntents {
    /** Open the details of the job in [EXTRA_JOB_ID]. */
    const val ACTION_OPEN_JOB = "com.alphacorp.instaloader.action.OPEN_JOB"

    /** Open Downloads > Queue. [EXTRA_JOB_ID] is set when one job is the reason. */
    const val ACTION_OPEN_QUEUE = "com.alphacorp.instaloader.action.OPEN_QUEUE"

    /** Long extra. */
    const val EXTRA_JOB_ID = "job_id"
}
