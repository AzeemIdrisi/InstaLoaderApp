package com.alphacorp.instaloader.core.data.settings

import com.alphacorp.instaloader.core.model.AppSettings
import com.alphacorp.instaloader.core.model.DownloadChoices
import com.alphacorp.instaloader.core.model.DownloadOptions
import com.alphacorp.instaloader.core.model.EngineId
import com.alphacorp.instaloader.core.model.ProfileSection
import com.alphacorp.instaloader.core.model.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class V2SettingsMappingTest {

    @Test
    fun emptyStoreKeepsTheBase() {
        val base = AppSettings(engine = EngineId.GALLERY_DL, theme = ThemeMode.DARK, customFolder = "/x")

        assertEquals(base, mapV2Settings(emptyMap(), base))
        assertEquals(AppSettings(), mapV2Settings(emptyMap()))
    }

    @Test
    fun everyOldKeyIsMapped() {
        val old = mapOf<String, Any?>(
            "download_pictures" to false,
            "download_videos" to false,
            "download_video_thumbnails" to true,
            "profile_pic" to false,
            "save_captions" to true,
            "save_metadata" to true,
            "download_comments" to true,
            "download_geotags" to true,
            "fast_update" to true,
            "post_filter" to "likes > 100",
            "storyitem_filter" to "is_video",
            "filename_pattern" to "{shortcode}",
            "user_agent" to "Agent/1.0",
            "max_connection_attempts" to 7,
            "request_timeout" to 45,
            "max_count" to 20,
            "posts" to true,
            "reels" to true,
            "stories" to false,
            "highlights" to true,
            "tagged" to false,
            "igtv" to true,
            "quiet" to true,
            "custom_download_path" to "/storage/emulated/0/Pictures/Insta",
        )

        val mapped = mapV2Settings(old)

        assertEquals(
            DownloadOptions(
                photos = false,
                videos = false,
                videoThumbnails = true,
                profilePicture = false,
                captions = true,
                metadata = true,
                comments = true,
                geotags = true,
                stopAtSaved = true,
                postFilter = "likes > 100",
                storyFilter = "is_video",
                fileTemplate = "{shortcode}",
                userAgent = "Agent/1.0",
                maxAttempts = 7,
                timeoutSeconds = 45,
            ),
            mapped.options,
        )
        assertEquals(
            DownloadChoices(
                sections = setOf(ProfileSection.POSTS, ProfileSection.REELS, ProfileSection.HIGHLIGHTS),
                limit = 20,
            ),
            mapped.lastChoices,
        )
        assertEquals("/storage/emulated/0/Pictures/Insta", mapped.customFolder)
        assertEquals(AppSettings().engine, mapped.engine)
        assertEquals(AppSettings().options.folderTemplate, mapped.options.folderTemplate)
    }

    @Test
    fun blankFilenamePatternKeepsTheDefaultTemplate() {
        assertEquals(DownloadOptions.FILE_DATE_TIME, mapV2Settings(mapOf("filename_pattern" to "")).options.fileTemplate)
        assertEquals(DownloadOptions.FILE_DATE_TIME, mapV2Settings(mapOf("filename_pattern" to "  ")).options.fileTemplate)
    }

    @Test
    fun timeoutIsClampedAndTheOldDefaultBecomesTheNewOne() {
        assertEquals(20, mapV2Timeout(300))
        assertEquals(10, mapV2Timeout(0))
        assertEquals(10, mapV2Timeout(-5))
        assertEquals(10, mapV2Timeout(10))
        assertEquals(45, mapV2Timeout(45))
        assertEquals(60, mapV2Timeout(900))
        assertEquals(20, mapV2Settings(mapOf("request_timeout" to 300)).options.timeoutSeconds)
        assertEquals(60, mapV2Settings(mapOf("request_timeout" to 120)).options.timeoutSeconds)
    }

    @Test
    fun unsetLimitFallsBackToTheDefault() {
        assertEquals(DownloadChoices.DEFAULT_LIMIT, mapV2Settings(mapOf("max_count" to -1)).lastChoices.limit)
        assertEquals(DownloadChoices.DEFAULT_LIMIT, mapV2Settings(mapOf("max_count" to 0)).lastChoices.limit)
        assertEquals(5, mapV2Settings(mapOf("max_count" to 5)).lastChoices.limit)
    }

    @Test
    fun noSectionSelectedKeepsTheBaseSections() {
        val old = mapOf<String, Any?>(
            "posts" to false, "reels" to false, "stories" to false, "highlights" to false, "tagged" to false,
        )

        assertEquals(setOf(ProfileSection.POSTS), mapV2Settings(old).lastChoices.sections)
    }

    @Test
    fun missingSectionFlagsCountAsOffOnceAnyIsPresent() {
        val mapped = mapV2Settings(mapOf("stories" to true))

        assertEquals(setOf(ProfileSection.STORIES), mapped.lastChoices.sections)
    }

    @Test
    fun valuesOfTheWrongTypeAreIgnored() {
        val old = mapOf<String, Any?>(
            "download_pictures" to "no",
            "max_connection_attempts" to "many",
            "post_filter" to 12,
            "request_timeout" to null,
            "custom_download_path" to "   ",
        )

        assertEquals(AppSettings(), mapV2Settings(old))
    }

    @Test
    fun attemptsAreAtLeastOneAndBlankFolderIsDropped() {
        assertEquals(1, mapV2Settings(mapOf("max_connection_attempts" to 0)).options.maxAttempts)
        assertNull(mapV2Settings(mapOf("custom_download_path" to "")).customFolder)
    }
}
