package com.alphacorp.instaloader.engine.api

import com.alphacorp.instaloader.core.model.DownloadRequest
import com.alphacorp.instaloader.core.model.DownloadTarget
import com.alphacorp.instaloader.core.model.EngineCapabilities
import com.alphacorp.instaloader.core.model.EngineEvent
import com.alphacorp.instaloader.core.model.EngineId
import com.alphacorp.instaloader.core.model.EngineVersion
import com.alphacorp.instaloader.core.model.Session
import com.alphacorp.instaloader.core.model.TargetPreview
import kotlinx.coroutines.flow.Flow

/** One way of fetching media from Instagram. Implementations must be safe to call from any thread. */
interface DownloadEngine {
    val id: EngineId
    val capabilities: EngineCapabilities

    /** Version in use, or null if the engine could not be loaded. */
    suspend fun version(): EngineVersion?

    /**
     * Looks up facts about [target] without downloading. Best effort: returns null when the engine
     * cannot tell, is blocked, or is offline. Must not throw.
     */
    suspend fun resolve(target: DownloadTarget, session: Session?): TargetPreview?

    /**
     * Runs the download. The flow is cold; collecting starts the job and cancelling the collector
     * stops it. It ends after exactly one [EngineEvent.Finished] or [EngineEvent.Failed] and never
     * throws for download errors.
     */
    fun download(request: DownloadRequest): Flow<EngineEvent>
}

/** All engines built into the app, keyed by id. */
class EngineRegistry(engines: Set<DownloadEngine>) {
    private val byId = engines.associateBy { it.id }

    val all: List<DownloadEngine> = EngineId.entries.mapNotNull(byId::get)

    operator fun get(id: EngineId): DownloadEngine =
        byId[id] ?: error("Engine $id is not installed")
}
