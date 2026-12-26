package com.alphacorp.instaloader.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Why a download stopped. Produced as codes by the engines, never parsed from message text. */
@Serializable
enum class ErrorCode {
    @SerialName("login_required") LOGIN_REQUIRED,
    @SerialName("login_expired") LOGIN_EXPIRED,
    @SerialName("checkpoint") CHECKPOINT,
    @SerialName("private") PRIVATE,
    @SerialName("rate_limited") RATE_LIMITED,
    @SerialName("network") NETWORK,
    @SerialName("not_found") NOT_FOUND,
    @SerialName("unsupported") UNSUPPORTED,
    @SerialName("invalid_filter") INVALID_FILTER,
    @SerialName("cancelled") CANCELLED,
    @SerialName("engine_start_failed") ENGINE_START_FAILED,
    @SerialName("storage_full") STORAGE_FULL,
    @SerialName("folder_unavailable") FOLDER_UNAVAILABLE,
    @SerialName("interrupted") INTERRUPTED,
    @SerialName("unknown") UNKNOWN,
}

@Serializable
enum class MediaType {
    @SerialName("photo") PHOTO,
    @SerialName("video") VIDEO,
    @SerialName("other") OTHER,
}

@Serializable
data class Counts(
    val saved: Int = 0,
    val skipped: Int = 0,
    val failed: Int = 0,
    /** Expected number of items when the engine knows it. */
    val total: Int? = null,
) {
    val done: Int get() = saved + skipped + failed
    val fraction: Float? get() = total?.takeIf { it > 0 }?.let { (done.toFloat() / it).coerceIn(0f, 1f) }
}

/** One problem with one item; the job carries on. */
@Serializable
data class ItemProblem(
    val item: String,
    val code: ErrorCode,
    val detail: String = "",
)

/** Progress of one job, emitted by an engine in order. Exactly one terminal event ends the stream. */
@Serializable
sealed interface EngineEvent {

    /** The engine reached Instagram and knows what it is downloading. */
    @Serializable
    @SerialName("started")
    data class Started(
        @SerialName("target_type") val targetType: TargetType,
        val owner: String? = null,
        val title: String? = null,
        val total: Int? = null,
    ) : EngineEvent

    @Serializable
    @SerialName("progress")
    data class Progress(
        val counts: Counts,
        /** Machine name of what is being fetched now: a [ProfileSection] wire name or empty. */
        val section: String = "",
    ) : EngineEvent

    /** A file was written to disk. */
    @Serializable
    @SerialName("file")
    data class FileSaved(
        val path: String,
        @SerialName("media_id") val mediaId: String,
        @SerialName("media_type") val mediaType: MediaType = MediaType.OTHER,
        val bytes: Long = 0,
    ) : EngineEvent

    @Serializable
    @SerialName("problem")
    data class Problem(val problem: ItemProblem) : EngineEvent

    @Serializable
    @SerialName("finished")
    data class Finished(val counts: Counts) : EngineEvent

    @Serializable
    @SerialName("failed")
    data class Failed(
        val code: ErrorCode,
        /** Technical text for the details screen; never shown as the headline. */
        val detail: String = "",
        val counts: Counts = Counts(),
    ) : EngineEvent

    val isTerminal: Boolean get() = this is Finished || this is Failed
}
