package com.alphacorp.instaloader.core.python

import android.util.Log
import com.alphacorp.instaloader.core.common.ApplicationScope
import com.alphacorp.instaloader.core.common.IoDispatcher
import com.alphacorp.instaloader.core.model.DownloadRequest
import com.alphacorp.instaloader.core.model.DownloadTarget
import com.alphacorp.instaloader.core.model.EngineEvent
import com.alphacorp.instaloader.core.model.EngineId
import com.alphacorp.instaloader.core.model.EngineVersion
import com.alphacorp.instaloader.core.model.ErrorCode
import com.alphacorp.instaloader.core.model.Session
import com.alphacorp.instaloader.core.model.TargetPreview
import com.chaquo.python.PyObject
import java.util.concurrent.Executors
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@Singleton
class ChaquopyEngineRunner @Inject constructor(
    private val runtime: PythonRuntime,
    @IoDispatcher private val io: CoroutineDispatcher,
    @ApplicationScope private val appScope: CoroutineScope,
) : PythonEngineRunner {

    /** One thread, so only one job runs at a time. The engines recurse deeply, hence the stack. */
    private val jobDispatcher = Executors.newSingleThreadExecutor { task ->
        Thread(null, task, "python-job", JOB_STACK_BYTES).apply { isDaemon = true }
    }.asCoroutineDispatcher()

    override fun run(engine: EngineId, request: DownloadRequest): Flow<EngineEvent> = callbackFlow {
        val signal = CancelSignal()
        // A child of this flow: a cancelled collector only resumes once Python has returned.
        launch(jobDispatcher) {
            runJob(engine, request, signal) { trySend(it) }
            close()
        }
        awaitClose {
            // Off this thread, which may be the main one: calling Python waits for its global lock.
            appScope.launch(io) { signal.cancel(runtime) }
        }
    }.buffer(Channel.UNLIMITED)

    /** Blocks until the job is over. Emits exactly one terminal event, as the last one. */
    private fun runJob(
        engine: EngineId,
        request: DownloadRequest,
        signal: CancelSignal,
        emit: (EngineEvent) -> Unit,
    ) {
        val events = TerminalGuard(emit)
        val bridge: PyObject
        val token: PyObject
        val callable: PyObject
        try {
            bridge = runtime.bridgeFor(engine)
            token = bridge.callAttr("new_cancel_token")
            callable = runtime.callable(ForwardingEventSink { json -> decodeEvent(json)?.let(events::send) })
        } catch (error: Throwable) {
            // Includes UnsatisfiedLinkError on a CPU the app has no Python for.
            Log.e(TAG, "Python did not start", error)
            events.send(EngineEvent.Failed(ErrorCode.ENGINE_START_FAILED, describe(error)))
            return
        }
        if (!signal.attach(token)) {
            events.send(EngineEvent.Failed(ErrorCode.CANCELLED))
            return
        }
        var detail = "The engine ended without a result"
        try {
            val json = PythonJson.encodeToString(DownloadRequest.serializer(), request)
            bridge.callAttr("run", engine.wireName, json, callable, token)
        } catch (error: Throwable) {
            Log.e(TAG, "Job ${request.jobId} failed outside the engine", error)
            detail = describe(error)
        }
        // The bridge drops an update that does not fit the app; let Settings show it.
        runtime.syncOverlays()
        events.send(EngineEvent.Failed(ErrorCode.UNKNOWN, detail, events.lastCounts))
    }

    override suspend fun resolve(engine: EngineId, target: DownloadTarget, session: Session?): TargetPreview? =
        call("resolve", RESOLVE_TIMEOUT, { runtime.bridgeFor(engine) }) { bridge ->
            val targetJson = PythonJson.encodeToString(DownloadTarget.serializer(), target)
            val sessionJson = session?.let { PythonJson.encodeToString(Session.serializer(), it) }
            val preview = bridge
                .callAttr("resolve", engine.wireName, targetJson, sessionJson).toString()
            preview.takeIf { it.isNotEmpty() }
                ?.let { PythonJson.decodeFromString(TargetPreview.serializer(), it) }
        }

    override suspend fun version(engine: EngineId): EngineVersion? =
        call("version", IMPORT_TIMEOUT, { runtime.bridgeFor(engine) }) { bridge ->
            val version = bridge.callAttr("version", engine.wireName).toString()
            version.takeIf { it.isNotEmpty() }?.let { EngineVersion(it, builtIn = !runtime.isOverlay(engine)) }
        }

    override suspend fun validateFilter(expression: String, story: Boolean): String? {
        if (expression.isBlank()) return null
        // When Python is unavailable nothing is known against the filter; the job reports it later.
        return call("validate_filter", IMPORT_TIMEOUT, { runtime.bridgeFor(EngineId.INSTALOADER) }) { bridge ->
            bridge.callAttr("validate_filter", expression, story).toString().takeIf { it.isNotEmpty() }
        }
    }

    override suspend fun whoAmI(session: Session): SessionCheck =
        call("who_am_i", WHO_AM_I_TIMEOUT, { runtime.bridge() }) { bridge ->
            val json = PythonJson.encodeToString(Session.serializer(), session)
            parseSessionCheck(bridge.callAttr("who_am_i", json).toString())
        } ?: SessionCheck.Unknown

    /**
     * Runs a blocking Python call; null when it fails or takes longer than [timeout]. Starting
     * Python and importing an engine ([prepare]) can take many seconds on the first call and has
     * its own, longer limit. Python cannot be interrupted, so the work runs in the app's scope and
     * is left to end by itself.
     */
    private suspend fun <T : Any> call(
        name: String,
        timeout: Duration,
        prepare: () -> PyObject,
        block: (PyObject) -> T?,
    ): T? {
        val bridge = withTimeoutOrNull(IMPORT_TIMEOUT) { attempt(name, prepare).await() } ?: return null
        return withTimeoutOrNull(timeout) { attempt(name) { block(bridge) }.await() }
    }

    private fun <T : Any> attempt(name: String, block: () -> T?): Deferred<T?> = appScope.async(io) {
        try {
            block()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            Log.w(TAG, "Python call $name failed", error)
            null
        }
    }

    private fun decodeEvent(json: String): EngineEvent? = try {
        PythonJson.decodeFromString(EngineEvent.serializer(), json)
    } catch (error: IllegalArgumentException) {
        Log.w(TAG, "Ignoring an event that cannot be read: ${json.take(MAX_LOGGED_EVENT)}", error)
        null
    }

    private fun describe(error: Throwable): String =
        "${error.javaClass.simpleName}: ${error.message.orEmpty()}".take(MAX_DETAIL)

    /** Connects a cancelled collector to the Python token, whichever of the two comes first. */
    private class CancelSignal {
        private var token: PyObject? = null
        private var cancelled = false

        /** False when the job was cancelled before it could start. */
        @Synchronized
        fun attach(token: PyObject): Boolean {
            this.token = token
            return !cancelled
        }

        fun cancel(runtime: PythonRuntime) {
            val current = synchronized(this) {
                cancelled = true
                token
            } ?: return
            try {
                runtime.bridge().callAttr("cancel", current)
            } catch (error: RuntimeException) {
                Log.w(TAG, "Could not signal the job to stop", error)
            }
        }
    }

    private companion object {
        const val TAG = "EngineRunner"
        const val JOB_STACK_BYTES = 8L * 1024 * 1024
        const val MAX_DETAIL = 2000
        const val MAX_LOGGED_EVENT = 200
        val RESOLVE_TIMEOUT = 12.seconds
        val WHO_AM_I_TIMEOUT = 15.seconds

        /** Covers starting Python and importing a large engine on a slow phone. */
        val IMPORT_TIMEOUT = 60.seconds
    }
}
