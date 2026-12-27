package com.alphacorp.instaloader.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Choices made for one download on the Home screen. */
@Serializable
data class DownloadChoices(
    val sections: Set<ProfileSection> = setOf(ProfileSection.POSTS),
    /** Newest N of each countable section; null means everything. */
    val limit: Int? = DEFAULT_LIMIT,
    /** Only items posted on or after this day (epoch day, UTC); null means any date. */
    @SerialName("since_epoch_day") val sinceEpochDay: Long? = null,
) {
    companion object {
        const val DEFAULT_LIMIT = 50
    }
}

/** Settings that apply to every download. Engines ignore the ones they do not support. */
@Serializable
data class DownloadOptions(
    val photos: Boolean = true,
    val videos: Boolean = true,
    @SerialName("video_thumbnails") val videoThumbnails: Boolean = false,
    @SerialName("profile_picture") val profilePicture: Boolean = true,
    val captions: Boolean = false,
    val metadata: Boolean = false,
    val comments: Boolean = false,
    val geotags: Boolean = false,
    /** Stop a profile download at the first item that was already saved. */
    @SerialName("stop_at_saved") val stopAtSaved: Boolean = false,
    @SerialName("folder_template") val folderTemplate: String = FOLDER_PER_ACCOUNT,
    @SerialName("file_template") val fileTemplate: String = FILE_DATE_TIME,
    @SerialName("post_filter") val postFilter: String = "",
    @SerialName("story_filter") val storyFilter: String = "",
    @SerialName("max_attempts") val maxAttempts: Int = 3,
    @SerialName("timeout_seconds") val timeoutSeconds: Int = DEFAULT_TIMEOUT_SECONDS,
    @SerialName("user_agent") val userAgent: String = "",
) {
    companion object {
        /** Short, because a request that hangs also delays Cancel by this long. */
        const val DEFAULT_TIMEOUT_SECONDS = 20
        const val MIN_TIMEOUT_SECONDS = 10
        const val MAX_TIMEOUT_SECONDS = 60
        const val FOLDER_PER_ACCOUNT = "{target}"
        const val FOLDER_SINGLE = ""
        const val FILE_DATE_TIME = "{date_utc}_UTC"
        const val FILE_ACCOUNT_DATE = "{owner_username}_{date_utc}_UTC"
    }
}

/** A cookie from the user's Instagram login, shared with whichever engine runs. */
@Serializable
data class SessionCookie(
    val name: String,
    val value: String,
    val domain: String = ".instagram.com",
    val path: String = "/",
    /** Epoch seconds; 0 for a session cookie. */
    val expires: Long = 0,
    val secure: Boolean = true,
)

@Serializable
data class Session(
    val username: String?,
    @SerialName("user_id") val userId: String?,
    val cookies: List<SessionCookie>,
) {
    val isUsable: Boolean get() = cookies.any { it.name == "sessionid" && it.value.isNotBlank() }
}

/** Everything an engine needs for one job. Serialised to JSON for the Python side. */
@Serializable
data class DownloadRequest(
    @SerialName("job_id") val jobId: Long,
    val target: DownloadTarget,
    val choices: DownloadChoices,
    val options: DownloadOptions,
    /** Directory the engine writes into. */
    @SerialName("output_dir") val outputDir: String,
    /** App-private directory for anything secret, such as a cookie file. */
    @SerialName("temp_dir") val tempDir: String,
    /** Media ids already saved for this target, so engines can skip them. */
    @SerialName("known_ids") val knownIds: Set<String> = emptySet(),
    val session: Session? = null,
)
