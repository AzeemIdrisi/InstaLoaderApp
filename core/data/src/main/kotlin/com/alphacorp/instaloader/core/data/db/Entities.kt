package com.alphacorp.instaloader.core.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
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

@Entity(
    tableName = "jobs",
    indices = [Index("status"), Index("targetKey")],
)
data class JobEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val targetKey: String,
    val target: DownloadTarget,
    val choices: DownloadChoices,
    val engine: EngineId,
    val status: JobStatus,
    /** Position in the queue; lower runs first. Reassigned when a job is put back in the queue. */
    val queueOrder: Long,
    val savedCount: Int = 0,
    val skippedCount: Int = 0,
    val failedCount: Int = 0,
    val totalCount: Int? = null,
    val owner: String? = null,
    val title: String? = null,
    val displayFolder: String? = null,
    val folderRef: String? = null,
    val thumbPath: String? = null,
    val totalBytes: Long = 0,
    val errorCode: ErrorCode? = null,
    val errorDetail: String = "",
    val createdAt: Long,
    val startedAt: Long? = null,
    val finishedAt: Long? = null,
    @ColumnInfo(defaultValue = "0") val force: Boolean = false,
    @ColumnInfo(defaultValue = "0") val thorough: Boolean = false,
    @ColumnInfo(defaultValue = "0") val attempts: Int = 0,
    /** Items saved by earlier runs of this job; the engine counts from zero each time. */
    @ColumnInfo(defaultValue = "0") val savedBefore: Int = 0,
)

/**
 * A saved file. Rows outlive their job so that files saved earlier are still skipped after the
 * job is removed from history, which is why there is no foreign key to [JobEntity].
 *
 * One media id can have several files (a carousel, a caption file), so the file reference is
 * part of the unique index.
 */
@Entity(
    tableName = "saved_items",
    indices = [
        Index("jobId"),
        Index(value = ["targetKey", "mediaId", "ref"], unique = true),
    ],
)
data class SavedItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val jobId: Long,
    val targetKey: String,
    val mediaId: String,
    val mediaType: MediaType,
    val ref: String,
    val displayName: String,
    val bytes: Long,
    val savedAt: Long,
)

@Entity(
    tableName = "job_problems",
    indices = [Index("jobId")],
)
data class JobProblemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val jobId: Long,
    val item: String,
    val code: ErrorCode,
    val detail: String,
)

/** Columns needed to decide whether a media id still counts as saved. */
data class SavedRef(
    val mediaId: String,
    val mediaType: MediaType,
    val ref: String,
)

fun JobEntity.toModel(): DownloadJob = DownloadJob(
    id = id,
    target = target,
    choices = choices,
    engine = engine,
    status = status,
    counts = Counts(saved = savedCount, skipped = skippedCount, failed = failedCount, total = totalCount),
    owner = owner,
    title = title,
    displayFolder = displayFolder,
    folderRef = folderRef,
    thumbPath = thumbPath,
    totalBytes = totalBytes,
    errorCode = errorCode,
    errorDetail = errorDetail,
    createdAt = createdAt,
    startedAt = startedAt,
    finishedAt = finishedAt,
    force = force,
    thorough = thorough,
    attempts = attempts,
)

fun SavedItemEntity.toModel(): SavedItem = SavedItem(
    id = id,
    jobId = jobId,
    targetKey = targetKey,
    mediaId = mediaId,
    mediaType = mediaType,
    ref = ref,
    displayName = displayName,
    bytes = bytes,
    savedAt = savedAt,
)

fun SavedItem.toEntity(): SavedItemEntity = SavedItemEntity(
    id = id,
    jobId = jobId,
    targetKey = targetKey,
    mediaId = mediaId,
    mediaType = mediaType,
    ref = ref,
    displayName = displayName,
    bytes = bytes,
    savedAt = savedAt,
)

fun JobProblemEntity.toModel(): JobProblem = JobProblem(jobId = jobId, item = item, code = code, detail = detail)

fun JobProblem.toEntity(): JobProblemEntity = JobProblemEntity(jobId = jobId, item = item, code = code, detail = detail)
