package com.alphacorp.instaloader.core.python

import com.alphacorp.instaloader.core.model.DownloadRequest
import com.alphacorp.instaloader.core.model.DownloadTarget
import com.alphacorp.instaloader.core.model.EngineEvent
import com.alphacorp.instaloader.core.model.EngineId
import com.alphacorp.instaloader.core.model.EngineVersion
import com.alphacorp.instaloader.core.model.Session
import com.alphacorp.instaloader.core.model.TargetPreview
import kotlinx.coroutines.flow.Flow

/** Runs the Python side of an engine. One implementation serves all three engines. */
interface PythonEngineRunner {
    /**
     * Cold flow of the job's events. Ends after one terminal event. Cancelling the collector
     * signals the Python job to stop and returns once it has.
     */
    fun run(engine: EngineId, request: DownloadRequest): Flow<EngineEvent>

    /** Best-effort lookup; null on any failure. */
    suspend fun resolve(engine: EngineId, target: DownloadTarget, session: Session?): TargetPreview?

    /** Version of the engine package in use; null when it cannot be imported. */
    suspend fun version(engine: EngineId): EngineVersion?

    /** Checks a post or story filter expression; returns an error message or null when valid. */
    suspend fun validateFilter(expression: String, story: Boolean): String?

    /** Asks Instagram who the session belongs to; null when it is not accepted. */
    suspend fun whoAmI(session: Session): SessionCheck
}

sealed interface SessionCheck {
    data class Valid(val username: String, val avatarUrl: String?) : SessionCheck
    data object Invalid : SessionCheck
    /** Could not reach Instagram, so nothing is known. */
    data object Unknown : SessionCheck
}

/** State of an engine package that can be updated from PyPI. */
data class EngineUpdateState(
    val engine: EngineId,
    val installed: EngineVersion?,
    /** Newer version on PyPI that fits the bundled Python, or null. */
    val available: String? = null,
    /** An update was installed and takes effect after the app restarts. */
    val restartPending: Boolean = false,
    /** The newest release needs a newer app (Python version or dependencies). */
    val needsNewerApp: Boolean = false,
)

sealed interface UpdateResult {
    data class Installed(val version: String) : UpdateResult
    data object Offline : UpdateResult
    data object PyPiUnreachable : UpdateResult
    data object HashMismatch : UpdateResult
    data object NeedsNewerApp : UpdateResult
    data class Failed(val detail: String) : UpdateResult
}

interface EngineUpdater {
    val states: Flow<List<EngineUpdateState>>

    /** Queries PyPI for all engines and refreshes [states]. */
    suspend fun check(): UpdateResult?

    suspend fun update(engine: EngineId): UpdateResult

    /** Deletes every downloaded engine so the built-in versions are used after a restart. */
    suspend fun resetToBuiltIn()
}
