package com.alphacorp.instaloader.core.model

/** Where a job is in its life. Only [QUEUED] and [RUNNING] jobs appear in the queue. */
enum class JobStatus {
    /** Waiting for its turn. */
    QUEUED,
    RUNNING,
    /** Engine finished; files are being moved to the save location. */
    SAVING,
    /** The user cancelled it and the engine has not let go yet. */
    STOPPING,
    FINISHED,
    /** Finished, but some items could not be saved. */
    FINISHED_WITH_PROBLEMS,
    /** Stopped by the system for good; can be resumed. */
    INTERRUPTED,
    CANCELLED,
    FAILED;

    val isActive: Boolean get() = this == QUEUED || this == RUNNING || this == SAVING
    val isTerminal: Boolean get() = !isActive && this != INTERRUPTED && this != STOPPING
}

/** One download, from the moment it is queued. Stored in the history database. */
data class DownloadJob(
    val id: Long,
    val target: DownloadTarget,
    val choices: DownloadChoices,
    val engine: EngineId,
    val status: JobStatus,
    val counts: Counts = Counts(),
    /** Owner username once known (from the target or from the engine's Started event). */
    val owner: String? = null,
    val title: String? = null,
    /** Final folder shown to the user, e.g. "Downloads/InstaLoaderApp/natgeo". */
    val displayFolder: String? = null,
    /** Absolute path or content URI string of the final folder. */
    val folderRef: String? = null,
    /** Small JPEG in app storage used as the row thumbnail. */
    val thumbPath: String? = null,
    val totalBytes: Long = 0,
    val errorCode: ErrorCode? = null,
    val errorDetail: String = "",
    val createdAt: Long,
    val startedAt: Long? = null,
    val finishedAt: Long? = null,
    /** Fetch everything again, even what was saved before ("Download again"). */
    val force: Boolean = false,
    /** Look at every item instead of stopping at the first saved one. */
    val thorough: Boolean = false,
    /** Times this job was restarted by the app itself since the user last asked for it. */
    val attempts: Int = 0,
) {
    /** It ran before, so its history entry and files are worth keeping. */
    val hasRun: Boolean get() = startedAt != null
}

/** A file saved by a job. Also the record used to skip items that were already downloaded. */
data class SavedItem(
    val id: Long = 0,
    val jobId: Long,
    val targetKey: String,
    val mediaId: String,
    val mediaType: MediaType,
    /** Absolute path or content URI string. */
    val ref: String,
    val displayName: String,
    val bytes: Long,
    val savedAt: Long,
)

data class JobProblem(
    val jobId: Long,
    val item: String,
    val code: ErrorCode,
    val detail: String,
)
