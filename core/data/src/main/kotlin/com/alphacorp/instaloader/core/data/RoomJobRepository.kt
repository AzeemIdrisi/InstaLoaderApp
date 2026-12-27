package com.alphacorp.instaloader.core.data

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.map
import com.alphacorp.instaloader.core.common.Clock
import com.alphacorp.instaloader.core.common.IoDispatcher
import com.alphacorp.instaloader.core.data.db.JobDao
import com.alphacorp.instaloader.core.data.db.JobEntity
import com.alphacorp.instaloader.core.data.db.SavedItemDao
import com.alphacorp.instaloader.core.data.db.SavedRef
import com.alphacorp.instaloader.core.data.db.toEntity
import com.alphacorp.instaloader.core.data.db.toModel
import com.alphacorp.instaloader.core.model.Counts
import com.alphacorp.instaloader.core.model.DownloadChoices
import com.alphacorp.instaloader.core.model.DownloadJob
import com.alphacorp.instaloader.core.model.DownloadTarget
import com.alphacorp.instaloader.core.model.EngineId
import com.alphacorp.instaloader.core.model.ErrorCode
import com.alphacorp.instaloader.core.model.JobProblem
import com.alphacorp.instaloader.core.model.JobStatus
import com.alphacorp.instaloader.core.model.MediaType
import com.alphacorp.instaloader.core.model.SavedItem
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

@Singleton
class RoomJobRepository @Inject constructor(
    private val jobs: JobDao,
    private val savedItemDao: SavedItemDao,
    private val files: FileExistenceChecker,
    private val clock: Clock,
    @param:IoDispatcher private val io: CoroutineDispatcher,
) : JobRepository {

    override val queue: Flow<List<DownloadJob>> =
        jobs.observeQueue().map { list -> list.map(JobEntity::toModel) }.distinctUntilChanged()

    override fun recent(limit: Int): Flow<List<DownloadJob>> =
        jobs.observeRecent(limit.coerceAtLeast(0))
            .map { list -> list.map(JobEntity::toModel) }
            .distinctUntilChanged()

    override fun history(): Flow<PagingData<DownloadJob>> =
        Pager(PagingConfig(pageSize = HISTORY_PAGE_SIZE, enablePlaceholders = false)) { jobs.historyPaging() }
            .flow
            .map { page -> page.map(JobEntity::toModel) }

    override fun observe(jobId: Long): Flow<DownloadJob?> =
        jobs.observe(jobId).map { it?.toModel() }.distinctUntilChanged()

    override suspend fun get(jobId: Long): DownloadJob? = jobs.get(jobId)?.toModel()

    override suspend fun activeJobFor(targetKey: String): DownloadJob? = jobs.activeFor(targetKey)?.toModel()

    override suspend fun nextQueued(): DownloadJob? = jobs.nextQueued()?.toModel()

    override suspend fun lastFinishedFor(targetKey: String): DownloadJob? =
        jobs.lastFinishedFor(targetKey)?.toModel()

    override suspend fun enqueue(
        target: DownloadTarget,
        choices: DownloadChoices,
        engine: EngineId,
        force: Boolean,
        thorough: Boolean,
    ): Long =
        jobs.enqueue(
            JobEntity(
                targetKey = target.key,
                target = target,
                choices = choices,
                engine = engine,
                status = JobStatus.QUEUED,
                queueOrder = 0,
                owner = ownerOf(target),
                createdAt = clock.now(),
                force = force,
                thorough = thorough,
            ),
        )

    override suspend fun markRunning(jobId: Long) = jobs.markRunning(jobId, clock.now())

    override suspend fun updateStarted(jobId: Long, owner: String?, title: String?, total: Int?) =
        jobs.updateStarted(jobId, owner?.takeIf { it.isNotBlank() }, title?.takeIf { it.isNotBlank() }, total)

    override suspend fun updateCounts(jobId: Long, counts: Counts) =
        jobs.updateCounts(jobId, counts.saved, counts.skipped, counts.failed, counts.total)

    override suspend fun setStatus(jobId: Long, status: JobStatus) {
        // A job cancelled or failed without going through finish() still needs a time to sort by.
        if (status.isTerminal) jobs.setTerminalStatus(jobId, status, clock.now()) else jobs.setStatus(jobId, status)
    }

    override suspend fun setFolder(jobId: Long, displayFolder: String, folderRef: String) =
        jobs.setFolder(jobId, displayFolder, folderRef)

    override suspend fun setThumb(jobId: Long, thumbPath: String) = jobs.setThumb(jobId, thumbPath)

    override suspend fun finish(jobId: Long, status: JobStatus, counts: Counts, error: ErrorCode?, detail: String) =
        jobs.finish(
            jobId = jobId,
            status = status,
            saved = counts.saved,
            skipped = counts.skipped,
            failed = counts.failed,
            total = counts.total,
            error = error,
            detail = detail,
            now = clock.now(),
        )

    override suspend fun markStopping(jobId: Long) = jobs.markStopping(jobId)

    override suspend fun recoverOrphans(maxAttempts: Int) = jobs.recoverOrphans(maxAttempts, clock.now())

    override suspend fun postpone(jobId: Long, reason: ErrorCode?, countAttempt: Boolean) =
        jobs.postpone(jobId, reason, if (countAttempt) 1 else 0)

    override suspend fun setWaitingForNetwork(waiting: Boolean) =
        jobs.setWaitingReason(if (waiting) ErrorCode.NETWORK else null)

    override suspend fun requeue(jobId: Long, engine: EngineId) = jobs.requeue(jobId, engine)

    override suspend fun remove(jobId: Long) {
        val thumb = jobs.remove(jobId)
        deleteThumbs(listOfNotNull(thumb))
    }

    override suspend fun clearHistory() {
        deleteThumbs(jobs.clearHistory())
    }

    override suspend fun addSavedItem(item: SavedItem) = savedItemDao.add(item.toEntity())

    override suspend fun addProblem(problem: JobProblem) = jobs.insertProblem(problem.toEntity())

    override fun savedItems(jobId: Long): Flow<PagingData<SavedItem>> =
        Pager(PagingConfig(pageSize = SAVED_ITEMS_PAGE_SIZE, enablePlaceholders = false)) {
            savedItemDao.pagingForJob(jobId)
        }.flow.map { page -> page.map { it.toModel() } }

    override suspend fun savedItemCount(jobId: Long): Int = savedItemDao.countForJob(jobId)

    override fun problems(jobId: Long): Flow<List<JobProblem>> =
        jobs.observeProblems(jobId).map { list -> list.map { it.toModel() } }.distinctUntilChanged()

    override suspend fun knownMediaIds(targetKey: String, jobId: Long?): Set<String> {
        val refs = if (jobId == null) {
            savedItemDao.refsForTarget(targetKey)
        } else {
            savedItemDao.refsForJob(targetKey, jobId)
        }
        if (refs.isEmpty()) return emptySet()
        return withContext(io) { stillSavedMediaIds(refs, files) }
    }

    override suspend fun savedRefs(targetKey: String, mediaId: String): Set<String> =
        savedItemDao.refsOf(targetKey, mediaId).toSet()

    override suspend fun forgetRefs(refs: Set<String>) {
        if (refs.isNotEmpty()) savedItemDao.deleteRefs(refs)
    }

    private suspend fun deleteThumbs(paths: List<String>) {
        if (paths.isEmpty()) return
        withContext(io) {
            paths.forEach { path ->
                try {
                    File(path).delete()
                } catch (_: SecurityException) {
                    // The thumbnail is a cache file; leaving one behind is harmless.
                }
            }
        }
    }

    private companion object {
        const val HISTORY_PAGE_SIZE = 40
        const val SAVED_ITEMS_PAGE_SIZE = 60
    }
}

internal fun ownerOf(target: DownloadTarget): String? = when (target) {
    is DownloadTarget.Profile -> target.username
    is DownloadTarget.Post -> target.owner
    is DownloadTarget.Reel -> target.owner
    is DownloadTarget.Story -> target.username
    is DownloadTarget.Highlight, is DownloadTarget.Hashtag, is DownloadTarget.Link -> null
}

/**
 * Media ids that still count as saved: at least one of their photos or videos exists. When a video
 * was saved, its cover alone does not count. Captions and other files never do, including those
 * that older versions recorded under the id of their post.
 */
internal fun stillSavedMediaIds(refs: List<SavedRef>, files: FileExistenceChecker): Set<String> {
    val media = refs.filter { it.mediaType != MediaType.OTHER && SIDE_FILE_MARK !in it.mediaId }
    val present = files.existing(media.map { it.ref })
    return media.groupBy(SavedRef::mediaId)
        .filterValues { group ->
            val videos = group.filter { it.mediaType == MediaType.VIDEO }
            videos.ifEmpty { group }.any { it.ref in present }
        }
        .keys
}

/** Same as SIDE_FILE_MARK in engines/common.py. */
private const val SIDE_FILE_MARK = '#'
