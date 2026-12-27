package com.alphacorp.instaloader.engine.ytdlp

import com.alphacorp.instaloader.core.model.DownloadRequest
import com.alphacorp.instaloader.core.model.DownloadTarget
import com.alphacorp.instaloader.core.model.EngineCapabilities
import com.alphacorp.instaloader.core.model.EngineEvent
import com.alphacorp.instaloader.core.model.EngineId
import com.alphacorp.instaloader.core.model.EngineVersion
import com.alphacorp.instaloader.core.model.Session
import com.alphacorp.instaloader.core.model.TargetPreview
import com.alphacorp.instaloader.core.model.TargetType
import com.alphacorp.instaloader.core.python.PythonEngineRunner
import com.alphacorp.instaloader.engine.api.DownloadEngine
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow

/** Downloads videos with yt-dlp. The work happens in `engines/ytdlp_engine.py`. */
@Singleton
class YtDlpEngine @Inject constructor(
    private val runner: PythonEngineRunner,
) : DownloadEngine {

    override val id = EngineId.YT_DLP

    override val capabilities = EngineCapabilities(
        targets = setOf(TargetType.POST, TargetType.REEL, TargetType.STORY, TargetType.LINK),
        sections = emptySet(),
        photos = false,
        videos = true,
        // Posts and reels often work without a login, so only stories ask for one up front.
        loginRequired = setOf(TargetType.STORY),
        loginRequiredSections = emptySet(),
        supportsFilters = false,
        supportsNamingTemplates = true,
    )

    override suspend fun version(): EngineVersion? = runner.version(id)

    override suspend fun resolve(target: DownloadTarget, session: Session?): TargetPreview? =
        if (capabilities.supports(target.type)) runner.resolve(id, target, session) else null

    override fun download(request: DownloadRequest): Flow<EngineEvent> = runner.run(id, request)
}
