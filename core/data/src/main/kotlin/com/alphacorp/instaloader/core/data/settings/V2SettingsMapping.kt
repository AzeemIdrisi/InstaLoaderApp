package com.alphacorp.instaloader.core.data.settings

import com.alphacorp.instaloader.core.model.DownloadOptions
import com.alphacorp.instaloader.core.model.AppSettings
import com.alphacorp.instaloader.core.model.ProfileSection

/** Names used by the version 2 app for its two preference stores. */
internal object V2Stores {
    const val OPTIONS = "download_options"
    const val LOCATION = "download_location"
}

internal const val V2_TIMEOUT_DEFAULT = 300

private val V2_SECTION_KEYS = linkedMapOf(
    "posts" to ProfileSection.POSTS,
    "reels" to ProfileSection.REELS,
    "stories" to ProfileSection.STORIES,
    "highlights" to ProfileSection.HIGHLIGHTS,
    "tagged" to ProfileSection.TAGGED,
)

/**
 * Maps the values of the version 2 preference stores (keyed by preference name, both stores
 * merged into one map) onto [base]. Keys that are missing or hold a value of the wrong type
 * leave the matching field of [base] untouched.
 */
fun mapV2Settings(old: Map<String, Any?>, base: AppSettings = AppSettings()): AppSettings {
    fun bool(key: String, fallback: Boolean): Boolean = old[key] as? Boolean ?: fallback
    fun text(key: String): String? = old[key] as? String
    fun int(key: String): Int? = (old[key] as? Number)?.toInt()

    val options = base.options.copy(
        photos = bool("download_pictures", base.options.photos),
        videos = bool("download_videos", base.options.videos),
        videoThumbnails = bool("download_video_thumbnails", base.options.videoThumbnails),
        profilePicture = bool("profile_pic", base.options.profilePicture),
        captions = bool("save_captions", base.options.captions),
        metadata = bool("save_metadata", base.options.metadata),
        comments = bool("download_comments", base.options.comments),
        geotags = bool("download_geotags", base.options.geotags),
        stopAtSaved = bool("fast_update", base.options.stopAtSaved),
        postFilter = text("post_filter")?.trim() ?: base.options.postFilter,
        storyFilter = text("storyitem_filter")?.trim() ?: base.options.storyFilter,
        fileTemplate = text("filename_pattern")?.trim()?.takeIf { it.isNotEmpty() } ?: base.options.fileTemplate,
        userAgent = text("user_agent")?.trim() ?: base.options.userAgent,
        maxAttempts = int("max_connection_attempts")?.coerceAtLeast(1) ?: base.options.maxAttempts,
        timeoutSeconds = int("request_timeout")?.let(::mapV2Timeout) ?: base.options.timeoutSeconds,
    )

    // Version 2 wrote every section flag together, so a store that has any of them is complete
    // and a missing flag means "off". A selection with nothing in it cannot be downloaded.
    val sections = if (V2_SECTION_KEYS.keys.any { old[it] is Boolean }) {
        V2_SECTION_KEYS.filterKeys { old[it] == true }.values.toSet().ifEmpty { base.lastChoices.sections }
    } else {
        base.lastChoices.sections
    }

    // Version 2 stored -1 when the user had never set a limit. That is not a choice of
    // "everything", so those users get the new default instead of an unlimited download.
    val limit = int("max_count")?.takeIf { it > 0 } ?: base.lastChoices.limit

    return base.copy(
        options = options,
        lastChoices = base.lastChoices.copy(sections = sections, limit = limit),
        customFolder = text("custom_download_path")?.trim()?.takeIf { it.isNotEmpty() } ?: base.customFolder,
    )
}

/** The old default of 300 seconds was far too long; everything else is kept within range. */
internal fun mapV2Timeout(seconds: Int): Int =
    if (seconds == V2_TIMEOUT_DEFAULT) DownloadOptions.DEFAULT_TIMEOUT_SECONDS else allowedTimeout(seconds)

/** Earlier versions allowed several minutes, which is also how long a cancelled request would hang. */
internal fun allowedTimeout(seconds: Int): Int =
    seconds.coerceIn(DownloadOptions.MIN_TIMEOUT_SECONDS, DownloadOptions.MAX_TIMEOUT_SECONDS)
