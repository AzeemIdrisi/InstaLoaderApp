package com.alphacorp.instaloader.engine.instaloader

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

/** Downloads with the Instaloader Python package; see `engines/instaloader_engine.py`. */
class InstaloaderEngine @Inject constructor(
    private val runner: PythonEngineRunner,
) : DownloadEngine {

    override val id: EngineId = EngineId.INSTALOADER

    override val capabilities = EngineCapabilities(
        targets = TargetType.entries.toSet(),
        sections = ProfileSection.entries.toSet(),
        photos = true,
        videos = true,
        loginRequired = setOf(TargetType.STORY, TargetType.HIGHLIGHT, TargetType.HASHTAG),
        loginRequiredSections = setOf(ProfileSection.STORIES, ProfileSection.HIGHLIGHTS, ProfileSection.TAGGED),
        supportsFilters = true,
        supportsNamingTemplates = true,
    )

    override suspend fun version(): EngineVersion? = runner.version(id)

    override suspend fun resolve(target: DownloadTarget, session: Session?): TargetPreview? =
        runner.resolve(id, target, session)

    override fun download(request: DownloadRequest): Flow<EngineEvent> = runner.run(id, request)
}
