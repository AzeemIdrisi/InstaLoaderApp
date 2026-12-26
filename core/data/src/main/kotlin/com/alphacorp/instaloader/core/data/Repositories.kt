package com.alphacorp.instaloader.core.data

import androidx.paging.PagingData
import com.alphacorp.instaloader.core.model.AppSettings
import com.alphacorp.instaloader.core.model.Counts
import com.alphacorp.instaloader.core.model.DownloadChoices
import com.alphacorp.instaloader.core.model.DownloadJob
import com.alphacorp.instaloader.core.model.DownloadTarget
import com.alphacorp.instaloader.core.model.EngineId
import com.alphacorp.instaloader.core.model.ErrorCode
import com.alphacorp.instaloader.core.model.JobProblem
import com.alphacorp.instaloader.core.model.JobStatus
import com.alphacorp.instaloader.core.model.LoginState
import com.alphacorp.instaloader.core.model.SavedItem
import com.alphacorp.instaloader.core.model.Session
import kotlinx.coroutines.flow.Flow

interface SettingsRepository {
    val settings: Flow<AppSettings>
    suspend fun current(): AppSettings
    suspend fun update(transform: (AppSettings) -> AppSettings)
}

/** Outcome of reading a cookies.txt file. */
sealed interface CookieImportResult {
    data class Imported(val username: String?) : CookieImportResult
    /** The file has no Instagram `sessionid` cookie. */
    data object NoInstagramLogin : CookieImportResult
    data object NotACookieFile : CookieImportResult
}

interface SessionRepository {
    val loginState: Flow<LoginState>

    /** The stored login, or null when logged out. Expired logins are still returned. */
    suspend fun session(): Session?

    /** The login to hand to an engine: null when logged out or expired. */
    suspend fun usableSession(): Session?

    suspend fun save(session: Session, avatarUrl: String? = null)
    suspend fun importCookiesTxt(text: String): CookieImportResult
    suspend fun markExpired()
    suspend fun logOut()
}

interface JobRepository {
    /** Queued, running and saving jobs plus interrupted ones, in run order. */
    val queue: Flow<List<DownloadJob>>

    /** The most recent finished, cancelled or failed jobs. */
    fun recent(limit: Int): Flow<List<DownloadJob>>

    /** Finished, cancelled and failed jobs, newest first. */
    fun history(): Flow<PagingData<DownloadJob>>

    fun observe(jobId: Long): Flow<DownloadJob?>
    suspend fun get(jobId: Long): DownloadJob?

    /** The queued or running job for the same target, if any. */
    suspend fun activeJobFor(targetKey: String): DownloadJob?

    /** Next job to run: the oldest queued one. */
    suspend fun nextQueued(): DownloadJob?

    /** The last finished job for this target, used for "Downloaded 12 Dec". */
    suspend fun lastFinishedFor(targetKey: String): DownloadJob?

    suspend fun enqueue(target: DownloadTarget, choices: DownloadChoices, engine: EngineId): Long

    suspend fun markRunning(jobId: Long)
    suspend fun updateStarted(jobId: Long, owner: String?, title: String?, total: Int?)
    suspend fun updateCounts(jobId: Long, counts: Counts)
    suspend fun setStatus(jobId: Long, status: JobStatus)
    suspend fun setFolder(jobId: Long, displayFolder: String, folderRef: String)
    suspend fun setThumb(jobId: Long, thumbPath: String)
    suspend fun finish(jobId: Long, status: JobStatus, counts: Counts, error: ErrorCode? = null, detail: String = "")

    /** Marks jobs left running by a dead process as interrupted. Call once at startup. */
    suspend fun markOrphansInterrupted()

    /** Puts a failed, cancelled or interrupted job back in the queue. */
    suspend fun requeue(jobId: Long, engine: EngineId)

    suspend fun remove(jobId: Long)
    suspend fun clearHistory()

    suspend fun addSavedItem(item: SavedItem)
    suspend fun addProblem(problem: JobProblem)
    fun savedItems(jobId: Long): Flow<PagingData<SavedItem>>
    suspend fun savedItemCount(jobId: Long): Int
    fun problems(jobId: Long): Flow<List<JobProblem>>

    /** Media ids already saved for a target whose files still exist, for skipping. */
    suspend fun knownMediaIds(targetKey: String): Set<String>

    /** Forgets what was saved for a target so "Download again" fetches everything. */
    suspend fun forgetSavedItems(targetKey: String)
}
