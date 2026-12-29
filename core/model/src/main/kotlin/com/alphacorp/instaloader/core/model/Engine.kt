package com.alphacorp.instaloader.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class EngineId(val wireName: String, val pypiName: String, val displayName: String) {
    @SerialName("instaloader") INSTALOADER("instaloader", "instaloader", "Instaloader"),
    @SerialName("gallery_dl") GALLERY_DL("gallery_dl", "gallery-dl", "gallery-dl"),
    @SerialName("yt_dlp") YT_DLP("yt_dlp", "yt-dlp", "yt-dlp");

    companion object {
        val Default = INSTALOADER
        fun fromWireName(name: String?): EngineId = entries.firstOrNull { it.wireName == name } ?: Default
    }
}

/** The parts of a profile a user can pick for one download. */
@Serializable
enum class ProfileSection {
    @SerialName("posts") POSTS,
    @SerialName("reels") REELS,
    @SerialName("stories") STORIES,
    @SerialName("highlights") HIGHLIGHTS,
    @SerialName("tagged") TAGGED,
}

/**
 * What one engine can do. [loginRequired] lists target types (and [loginRequiredSections] profile
 * sections) that fail without a login, so the UI can ask for one before starting.
 */
data class EngineCapabilities(
    val targets: Set<TargetType>,
    val sections: Set<ProfileSection>,
    val photos: Boolean,
    val videos: Boolean,
    val loginRequired: Set<TargetType>,
    val loginRequiredSections: Set<ProfileSection>,
    val supportsFilters: Boolean,
    val supportsNamingTemplates: Boolean,
) {
    fun supports(type: TargetType): Boolean = type in targets
    fun needsLogin(type: TargetType, sections: Set<ProfileSection> = emptySet()): Boolean =
        type in loginRequired || sections.any { it in loginRequiredSections }
}

data class EngineVersion(
    val version: String,
    /** True when running the copy shipped in the APK, false for a copy updated from PyPI. */
    val builtIn: Boolean,
)

/** Best-effort facts about a target, shown before the download starts. Every field may be missing. */
@Serializable
data class TargetPreview(
    val type: TargetType,
    val owner: String? = null,
    val title: String? = null,
    @SerialName("avatar_url") val avatarUrl: String? = null,
    @SerialName("item_count") val itemCount: Int? = null,
    @SerialName("is_private") val isPrivate: Boolean = false,
    @SerialName("followed_by_viewer") val followedByViewer: Boolean = false,
    /** Canonical URL when the input was a share or short link. */
    @SerialName("resolved_url") val resolvedUrl: String? = null,
)
