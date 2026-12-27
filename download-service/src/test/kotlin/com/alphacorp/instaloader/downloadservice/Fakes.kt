package com.alphacorp.instaloader.downloadservice

import android.content.Intent
import android.net.Uri
import androidx.paging.PagingData
import com.alphacorp.instaloader.core.common.NetworkMonitor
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
    val knownFor = mutableListOf<Long?>()
    private val savedBefore = mutableMapOf<Long, Int>()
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
    override suspend fun lastFinishedFor(targetKey: String): DownloadJob? =
        all.value.lastOrNull { it.target.key == targetKey && it.status == JobStatus.FINISHED }

    override suspend fun enqueue(
        target: DownloadTarget,
        choices: DownloadChoices,
        engine: EngineId,
        force: Boolean,
        thorough: Boolean,
    ): Long {
        val id = ++lastId
        all.value += DownloadJob(
            id, target, choices, engine, JobStatus.QUEUED, createdAt = id, force = force, thorough = thorough,
        )
        return id
    }

    override suspend fun markRunning(jobId: Long) {
        setStatus(jobId, JobStatus.RUNNING)
        edit(jobId) { it.copy(startedAt = 1, errorCode = null) }
    }

    private fun total(id: Long, counts: Counts) = savedBefore.getOrDefault(id, 0).let {
        counts.copy(saved = counts.saved + it, skipped = (counts.skipped - it).coerceAtLeast(0))
    }
    override suspend fun updateStarted(jobId: Long, owner: String?, title: String?, total: Int?) =
        edit(jobId) { it.copy(owner = owner, title = title) }

    override suspend fun updateCounts(jobId: Long, counts: Counts) {
        countWrites += counts
        edit(jobId) { it.copy(counts = total(jobId, counts)) }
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
        edit(jobId) { it.copy(status = status, counts = total(jobId, counts), errorCode = error, errorDetail = detail) }
    }

    override suspend fun markStopping(jobId: Long) {
        if (get(jobId)?.status == JobStatus.RUNNING) setStatus(jobId, JobStatus.STOPPING)
    }

    override suspend fun recoverOrphans(maxAttempts: Int) {
        orphanCalls++
        all.value.filter { it.status == JobStatus.RUNNING }.forEach { postpone(it.id, null, countAttempt = true) }
    }

    private fun carryOver(id: Long) {
        savedBefore[id] = job(id).counts.saved
        problemList.removeAll { it.jobId == id }
    }

    override suspend fun requeue(jobId: Long, engine: EngineId) {
        carryOver(jobId)
        edit(jobId) { it.copy(status = JobStatus.QUEUED, engine = engine, errorCode = null, attempts = 0) }
    }

    override suspend fun postpone(jobId: Long, reason: ErrorCode?, countAttempt: Boolean) {
        carryOver(jobId)
        statuses += jobId to JobStatus.QUEUED
        edit(jobId) {
            it.copy(status = JobStatus.QUEUED, errorCode = reason, attempts = it.attempts + if (countAttempt) 1 else 0)
        }
    }

    override suspend fun setWaitingForNetwork(waiting: Boolean) {
        all.value = all.value.map {
            if (it.status == JobStatus.QUEUED) it.copy(errorCode = if (waiting) ErrorCode.NETWORK else null) else it
        }
    }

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
    override suspend fun knownMediaIds(targetKey: String, jobId: Long?): Set<String> {
        knownFor += jobId
        return items.filter { it.targetKey == targetKey && (jobId == null || it.jobId == jobId) }.map { it.mediaId }.toSet()
    }

    override suspend fun savedRefs(targetKey: String, mediaId: String): Set<String> =
        items.filter { it.targetKey == targetKey && it.mediaId == mediaId }.map { it.ref }.toSet()

    override suspend fun forgetRefs(refs: Set<String>) {
        forgotten += refs
        items.removeAll { it.ref in refs }
    }
}

class FakeSessionRepository : SessionRepository {
    var current: Session? = null
    var expired: Session? = null
    override val loginState: Flow<LoginState> = flowOf(LoginState.LoggedOut)
    override suspend fun session(): Session? = current
    override suspend fun usableSession(): Session? = current.takeIf { expired != it }
    override suspend fun save(session: Session, avatarUrl: String?) = Unit
    override suspend fun importCookiesTxt(text: String): CookieImportResult = CookieImportResult.NotACookieFile
    override suspend fun markExpired(session: Session) {
        expired = session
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
        return OutputLocation(File("work"), destination = null, displayRoot = "Downloads", privateDir = File("private"))
    }

    /** Refs change with every copy, as they do in the media store. */
    var copy = ""

    override suspend fun publish(
        location: OutputLocation,
        file: File,
        mediaType: MediaType,
        olderCopies: Set<String>,
    ): PublishedFile {
        publishError?.let { throw it }
        return PublishedFile("ref/${file.name}$copy", file.name, 10, "Downloads/nasa", "ref", replaced = olderCopies)
    }

    override suspend fun cleanUp(location: OutputLocation) {
        cleaned++
    }

    override suspend fun exists(ref: String): Boolean = true
    override suspend fun createThumbnail(ref: String, mediaType: MediaType, jobId: Long): String? = "thumb/$ref"
    override val supportsCustomFolder = true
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

class FakeNetwork(online: Boolean = true) : NetworkMonitor {
    override val isOnline = MutableStateFlow(online)
}

object SilentLog : DownloadLog {
    override fun warn(message: String, error: Throwable?) = Unit
}
