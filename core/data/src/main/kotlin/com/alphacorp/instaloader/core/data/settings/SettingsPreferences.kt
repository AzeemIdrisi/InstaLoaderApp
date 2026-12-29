package com.alphacorp.instaloader.core.data.settings

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.alphacorp.instaloader.core.model.AppSettings
import com.alphacorp.instaloader.core.model.DownloadChoices
import com.alphacorp.instaloader.core.model.DownloadOptions
import com.alphacorp.instaloader.core.model.EngineId
import com.alphacorp.instaloader.core.model.ProfileSection
import com.alphacorp.instaloader.core.model.ThemeMode

internal object SettingsKeys {
    val ENGINE = stringPreferencesKey("engine")
    val THEME = stringPreferencesKey("theme")
    // Not "dynamic_color": test builds stored that as on without anybody choosing it.
    val DYNAMIC_COLOR = booleanPreferencesKey("wallpaper_colors")
    val CUSTOM_FOLDER = stringPreferencesKey("custom_folder")

    val PHOTOS = booleanPreferencesKey("photos")
    val VIDEOS = booleanPreferencesKey("videos")
    val VIDEO_THUMBNAILS = booleanPreferencesKey("video_thumbnails")
    val PROFILE_PICTURE = booleanPreferencesKey("profile_picture")
    val CAPTIONS = booleanPreferencesKey("captions")
    val METADATA = booleanPreferencesKey("metadata")
    val COMMENTS = booleanPreferencesKey("comments")
    val GEOTAGS = booleanPreferencesKey("geotags")
    val STOP_AT_SAVED = booleanPreferencesKey("stop_at_saved")
    val FOLDER_TEMPLATE = stringPreferencesKey("folder_template")
    val FILE_TEMPLATE = stringPreferencesKey("file_template")
    val POST_FILTER = stringPreferencesKey("post_filter")
    val STORY_FILTER = stringPreferencesKey("story_filter")
    val MAX_ATTEMPTS = intPreferencesKey("max_attempts")
    val TIMEOUT_SECONDS = intPreferencesKey("timeout_seconds")
    val USER_AGENT = stringPreferencesKey("user_agent")

    val SECTIONS = stringSetPreferencesKey("last_sections")
    /** [NO_LIMIT] stands for "everything"; a missing key means the default limit. */
    val LIMIT = intPreferencesKey("last_limit")
    val SINCE_EPOCH_DAY = longPreferencesKey("last_since_epoch_day")

    /** Set once the version 2 stores have been looked at, whether or not they held anything. */
    val V2_MIGRATED = booleanPreferencesKey("v2_migrated")

    const val NO_LIMIT = 0
}

private fun ProfileSection.storedName(): String = name.lowercase()

private fun sectionFromStoredName(name: String): ProfileSection? =
    ProfileSection.entries.firstOrNull { it.storedName() == name }

internal fun Preferences.toAppSettings(): AppSettings {
    val defaults = AppSettings()
    val o = defaults.options
    val c = defaults.lastChoices
    return AppSettings(
        engine = this[SettingsKeys.ENGINE]?.let(EngineId::fromWireName) ?: defaults.engine,
        options = DownloadOptions(
            photos = this[SettingsKeys.PHOTOS] ?: o.photos,
            videos = this[SettingsKeys.VIDEOS] ?: o.videos,
            videoThumbnails = this[SettingsKeys.VIDEO_THUMBNAILS] ?: o.videoThumbnails,
            profilePicture = this[SettingsKeys.PROFILE_PICTURE] ?: o.profilePicture,
            captions = this[SettingsKeys.CAPTIONS] ?: o.captions,
            metadata = this[SettingsKeys.METADATA] ?: o.metadata,
            comments = this[SettingsKeys.COMMENTS] ?: o.comments,
            geotags = this[SettingsKeys.GEOTAGS] ?: o.geotags,
            stopAtSaved = this[SettingsKeys.STOP_AT_SAVED] ?: o.stopAtSaved,
            folderTemplate = this[SettingsKeys.FOLDER_TEMPLATE] ?: o.folderTemplate,
            fileTemplate = this[SettingsKeys.FILE_TEMPLATE] ?: o.fileTemplate,
            postFilter = this[SettingsKeys.POST_FILTER] ?: o.postFilter,
            storyFilter = this[SettingsKeys.STORY_FILTER] ?: o.storyFilter,
            maxAttempts = this[SettingsKeys.MAX_ATTEMPTS] ?: o.maxAttempts,
            timeoutSeconds = this[SettingsKeys.TIMEOUT_SECONDS]?.let(::allowedTimeout) ?: o.timeoutSeconds,
            userAgent = this[SettingsKeys.USER_AGENT] ?: o.userAgent,
        ),
        lastChoices = DownloadChoices(
            sections = this[SettingsKeys.SECTIONS]?.mapNotNull(::sectionFromStoredName)?.toSet() ?: c.sections,
            limit = when (val stored = this[SettingsKeys.LIMIT]) {
                null -> c.limit
                else -> stored.takeIf { it > SettingsKeys.NO_LIMIT }
            },
            sinceEpochDay = this[SettingsKeys.SINCE_EPOCH_DAY],
        ),
        customFolder = this[SettingsKeys.CUSTOM_FOLDER]?.takeIf { it.isNotBlank() },
        theme = this[SettingsKeys.THEME]?.let { stored -> ThemeMode.entries.firstOrNull { it.name == stored } }
            ?: defaults.theme,
        dynamicColor = this[SettingsKeys.DYNAMIC_COLOR] ?: defaults.dynamicColor,
    )
}

internal fun MutablePreferences.writeAppSettings(settings: AppSettings) {
    this[SettingsKeys.ENGINE] = settings.engine.wireName
    this[SettingsKeys.THEME] = settings.theme.name
    this[SettingsKeys.DYNAMIC_COLOR] = settings.dynamicColor
    val folder = settings.customFolder?.takeIf { it.isNotBlank() }
    if (folder == null) remove(SettingsKeys.CUSTOM_FOLDER) else this[SettingsKeys.CUSTOM_FOLDER] = folder

    val o = settings.options
    this[SettingsKeys.PHOTOS] = o.photos
    this[SettingsKeys.VIDEOS] = o.videos
    this[SettingsKeys.VIDEO_THUMBNAILS] = o.videoThumbnails
    this[SettingsKeys.PROFILE_PICTURE] = o.profilePicture
    this[SettingsKeys.CAPTIONS] = o.captions
    this[SettingsKeys.METADATA] = o.metadata
    this[SettingsKeys.COMMENTS] = o.comments
    this[SettingsKeys.GEOTAGS] = o.geotags
    this[SettingsKeys.STOP_AT_SAVED] = o.stopAtSaved
    this[SettingsKeys.FOLDER_TEMPLATE] = o.folderTemplate
    this[SettingsKeys.FILE_TEMPLATE] = o.fileTemplate
    this[SettingsKeys.POST_FILTER] = o.postFilter
    this[SettingsKeys.STORY_FILTER] = o.storyFilter
    this[SettingsKeys.MAX_ATTEMPTS] = o.maxAttempts
    this[SettingsKeys.TIMEOUT_SECONDS] = o.timeoutSeconds
    this[SettingsKeys.USER_AGENT] = o.userAgent

    val c = settings.lastChoices
    this[SettingsKeys.SECTIONS] = c.sections.mapTo(mutableSetOf()) { it.storedName() }
    this[SettingsKeys.LIMIT] = c.limit?.takeIf { it > SettingsKeys.NO_LIMIT } ?: SettingsKeys.NO_LIMIT
    val since = c.sinceEpochDay
    if (since == null) remove(SettingsKeys.SINCE_EPOCH_DAY) else this[SettingsKeys.SINCE_EPOCH_DAY] = since
}
