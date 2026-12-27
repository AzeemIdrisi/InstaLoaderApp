package com.alphacorp.instaloader.engine.gallerydl

import com.alphacorp.instaloader.core.model.DownloadRequest
import com.alphacorp.instaloader.core.model.DownloadTarget
import com.alphacorp.instaloader.core.model.EngineCapabilities
import com.alphacorp.instaloader.core.model.EngineEvent
import com.alphacorp.instaloader.core.model.EngineId
import com.alphacorp.instaloader.core.model.EngineVersion
import com.alphacorp.instaloader.core.model.ProfileSection
import com.alphacorp.instaloader.core.model.Session
import com.alphacorp.instaloader.core.model.TargetPreview
import com.alphacorp.instaloader.core.model.TargetType
import com.alphacorp.instaloader.core.python.PythonEngineRunner
import com.alphacorp.instaloader.engine.api.DownloadEngine
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow

/** Downloads with gallery-dl. The work happens in `engines/gallerydl_engine.py`. */
class GalleryDlEngine @Inject constructor(
    private val runner: PythonEngineRunner,
) : DownloadEngine {

    override val id: EngineId = EngineId.GALLERY_DL

    override val capabilities: EngineCapabilities = EngineCapabilities(
        targets = TARGETS,
        sections = SECTIONS,
        photos = true,
        videos = true,
        // Instagram answers nearly all of gallery-dl's requests with a login page otherwise.
        loginRequired = TARGETS,
        loginRequiredSections = SECTIONS,
        supportsFilters = false,
        supportsNamingTemplates = true,
    )

    override suspend fun version(): EngineVersion? = runner.version(id)

    override suspend fun resolve(target: DownloadTarget, session: Session?): TargetPreview? =
        runner.resolve(id, target, session)

    override fun download(request: DownloadRequest): Flow<EngineEvent> = runner.run(id, request)

    private companion object {
        val TARGETS: Set<TargetType> = setOf(
            TargetType.PROFILE,
            TargetType.POST,
            TargetType.REEL,
            TargetType.STORY,
            TargetType.HIGHLIGHT,
            TargetType.HASHTAG,
            TargetType.LINK,
        )
        val SECTIONS: Set<ProfileSection> = ProfileSection.entries.toSet()
    }
}
