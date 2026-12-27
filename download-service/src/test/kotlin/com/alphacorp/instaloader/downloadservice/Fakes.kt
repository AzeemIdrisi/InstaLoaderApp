package com.alphacorp.instaloader.downloadservice

import android.content.Intent
import android.net.Uri
import androidx.paging.PagingData
import com.alphacorp.instaloader.core.data.CookieImportResult
import com.alphacorp.instaloader.core.data.JobRepository
import com.alphacorp.instaloader.core.data.SessionRepository
import com.alphacorp.instaloader.core.data.SettingsRepository
import com.alphacorp.instaloader.core.model.AppSettings
import com.alphacorp.instaloader.core.model.Counts
import com.alphacorp.instaloader.core.model.DownloadChoices
import com.alphacorp.instaloader.core.model.DownloadJob
import com.alphacorp.instaloader.core.model.DownloadRequest
import com.alphacorp.instaloader.core.model.DownloadTarget
import com.alphacorp.instaloader.core.model.EngineCapabilities
import com.alphacorp.instaloader.core.model.EngineEvent
import com.alphacorp.instaloader.core.model.EngineId
import com.alphacorp.instaloader.core.model.EngineVersion
import com.alphacorp.instaloader.core.model.ErrorCode
import com.alphacorp.instaloader.core.model.JobProblem
import com.alphacorp.instaloader.core.model.JobStatus
import com.alphacorp.instaloader.core.model.LoginState
import com.alphacorp.instaloader.core.model.MediaType
import com.alphacorp.instaloader.core.model.SavedItem
import com.alphacorp.instaloader.core.model.Session
import com.alphacorp.instaloader.core.model.TargetPreview
import com.alphacorp.instaloader.core.storage.DownloadStorage
import com.alphacorp.instaloader.core.storage.FolderChoice
import com.alphacorp.instaloader.core.storage.OutputLocation
import com.alphacorp.instaloader.core.storage.PublishedFile
import com.alphacorp.instaloader.core.storage.StorageAccess
import com.alphacorp.instaloader.engine.api.DownloadEngine
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

class FakeJobRepository : JobRepository {
    val all = MutableStateFlow<List<DownloadJob>>(emptyList())
    val items = mutableListOf<SavedItem>()
    val problemList = mutableListOf<JobProblem>()
    val statuses = mutableListOf<Pair<Long, JobStatus>>()
    val countWrites = mutableListOf<Counts>()
    val forgotten = mutableListOf<String>()
    var orphanCalls = 0
    private var lastId = 0L

    fun job(id: Long): DownloadJob = all.value.first { it.id == id }

    private fun edit(id: Long, change: (DownloadJob) -> DownloadJob) {
        all.value = all.value.map { if (it.id == id) change(it) else it }
    }

    override val queue: Flow<List<DownloadJob>> =
        all.map { list -> list.filter { !it.status.isTerminal } }

    override fun recent(limit: Int): Flow<List<DownloadJob>> = all.map { it.take(limit) }
    override fun history(): Flow<PagingData<DownloadJob>> = flowOf(PagingData.empty())
    override fun observe(jobId: Long): Flow<DownloadJob?> = all.map { list -> list.find { it.id == jobId } }
    override suspend fun get(jobId: Long): DownloadJob? = all.value.find { it.id == jobId }
    override suspend fun activeJobFor(targetKey: String): DownloadJob? =
        all.value.find { it.target.key == targetKey && it.status.isActive }
    override suspend fun nextQueued(): DownloadJob? = all.value.find { it.status == JobStatus.QUEUED }
    override suspend fun lastFinishedFor(targetKey: String): DownloadJob? = null

    override suspend fun enqueue(target: DownloadTarget, choices: DownloadChoices, engine: EngineId): Long {
        val id = ++lastId
        all.value += DownloadJob(id, target, choices, engine, JobStatus.QUEUED, createdAt = id)
        return id
    }

    override suspend fun markRunning(jobId: Long) = setStatus(jobId, JobStatus.RUNNING)
    override suspend fun updateStarted(jobId: Long, owner: String?, title: String?, total: Int?) =
        edit(jobId) { it.copy(owner = owner, title = title) }

    override suspend fun updateCounts(jobId: Long, counts: Counts) {
        countWrites += counts
        edit(jobId) { it.copy(counts = counts) }
    }

    override suspend fun setStatus(jobId: Long, status: JobStatus) {
        statuses += jobId to status
        edit(jobId) { it.copy(status = status) }
    }

    override suspend fun setFolder(jobId: Long, displayFolder: String, folderRef: String) =
        edit(jobId) { it.copy(displayFolder = displayFolder, folderRef = folderRef) }

    override suspend fun setThumb(jobId: Long, thumbPath: String) = edit(jobId) { it.copy(thumbPath = thumbPath) }

    override suspend fun finish(
        jobId: Long,
        status: JobStatus,
        counts: Counts,
        error: ErrorCode?,
        detail: String,
    ) {
        statuses += jobId to status
        edit(jobId) { it.copy(status = status, counts = counts, errorCode = error, errorDetail = detail) }
    }

    override suspend fun markOrphansInterrupted() {
        orphanCalls++
        all.value = all.value.map {
            if (it.status == JobStatus.RUNNING || it.status == JobStatus.SAVING) {
                it.copy(status = JobStatus.INTERRUPTED)
            } else {
                it
            }
        }
    }

    override suspend fun requeue(jobId: Long, engine: EngineId) =
        edit(jobId) { it.copy(status = JobStatus.QUEUED, engine = engine, errorCode = null) }

    override suspend fun remove(jobId: Long) {
        all.value = all.value.filter { it.id != jobId }
    }

    override suspend fun clearHistory() {
        all.value = all.value.filter { !it.status.isTerminal }
    }

    override suspend fun addSavedItem(item: SavedItem) {
        items += item
    }

    override suspend fun addProblem(problem: JobProblem) {
        problemList += problem
    }

    override fun savedItems(jobId: Long): Flow<PagingData<SavedItem>> = flowOf(PagingData.empty())
    override suspend fun savedItemCount(jobId: Long): Int = items.count { it.jobId == jobId }
    override fun problems(jobId: Long): Flow<List<JobProblem>> = flowOf(problemList.filter { it.jobId == jobId })
    override suspend fun knownMediaIds(targetKey: String): Set<String> =
        items.filter { it.targetKey == targetKey }.map { it.mediaId }.toSet()

    override suspend fun forgetSavedItems(targetKey: String) {
        forgotten += targetKey
        items.removeAll { it.targetKey == targetKey }
    }
}

class FakeSessionRepository : SessionRepository {
    var expired = false
    override val loginState: Flow<LoginState> = flowOf(LoginState.LoggedOut)
    override suspend fun session(): Session? = null
    override suspend fun usableSession(): Session? = null
    override suspend fun save(session: Session, avatarUrl: String?) = Unit
    override suspend fun importCookiesTxt(text: String): CookieImportResult = CookieImportResult.NotACookieFile
    override suspend fun markExpired() {
        expired = true
    }
    override suspend fun logOut() = Unit
}

class FakeSettingsRepository : SettingsRepository {
    override val settings = MutableStateFlow(AppSettings())
    override suspend fun current(): AppSettings = settings.value
    override suspend fun update(transform: (AppSettings) -> AppSettings) {
        settings.value = transform(settings.value)
    }
}

class FakeStorage : DownloadStorage {
    var accessState = StorageAccess.READY
    var publishError: Exception? = null
    var prepared = 0
    var cleaned = 0

    override suspend fun access(): StorageAccess = accessState
    override suspend fun displayRoot(): String = "Downloads"
    override suspend fun freeBytes(): Long = Long.MAX_VALUE
    override suspend fun prepare(job: DownloadJob): OutputLocation {
        prepared++
        return OutputLocation(File("work"), staged = true, displayRoot = "Downloads", privateDir = File("private"))
    }

    override suspend fun publish(location: OutputLocation, file: File, mediaType: MediaType): PublishedFile {
        publishError?.let { throw it }
        return PublishedFile("ref/${file.name}", file.name, 10, "Downloads/nasa", "ref")
    }

    override suspend fun cleanUp(location: OutputLocation) {
        cleaned++
    }

    override suspend fun exists(ref: String): Boolean = true
    override suspend fun createThumbnail(ref: String, mediaType: MediaType, jobId: Long): String? = "thumb/$ref"
    override fun openFolderIntents(folderRef: String): List<Intent> = emptyList()
    override fun openFileIntent(ref: String, mediaType: MediaType): Intent = throw UnsupportedOperationException()
    override fun resolvePickedFolder(treeUri: Uri): FolderChoice = throw UnsupportedOperationException()
    override fun allFilesAccessIntent(): Intent? = null
}

class FakeEngine(override val id: EngineId = EngineId.Default) : DownloadEngine {
    val requests = mutableListOf<DownloadRequest>()
    var script: suspend FlowCollector<EngineEvent>.(DownloadRequest) -> Unit = {
        emit(EngineEvent.Finished(Counts()))
    }

    override val capabilities = EngineCapabilities(
        targets = emptySet(),
        sections = emptySet(),
        photos = true,
        videos = true,
        loginRequired = emptySet(),
        loginRequiredSections = emptySet(),
        supportsFilters = false,
        supportsNamingTemplates = false,
    )

    override suspend fun version(): EngineVersion? = null
    override suspend fun resolve(target: DownloadTarget, session: Session?): TargetPreview? = null
    override fun download(request: DownloadRequest): Flow<EngineEvent> = flow {
        requests += request
        script(request)
    }
}

class RecordingListener : JobListener {
    val ended = mutableListOf<DownloadJob>()
    val requeued = mutableListOf<Long>()
    override suspend fun onJobEnded(job: DownloadJob) {
        ended += job
    }
    override fun onJobRequeued(jobId: Long) {
        requeued += jobId
    }
}

object SilentLog : DownloadLog {
    override fun warn(message: String, error: Throwable?) = Unit
}
