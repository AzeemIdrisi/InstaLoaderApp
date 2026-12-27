package com.alphacorp.instaloader.core.python

import android.content.Context
import android.util.Log
import com.alphacorp.instaloader.core.model.EngineId
import com.alphacorp.instaloader.core.python.update.EngineOverlayStore
import com.chaquo.python.PyObject
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The app's single Python interpreter. Starting it and importing engines takes seconds, so every
 * function here blocks and must be called off the main thread.
 */
@Singleton
class PythonRuntime @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: EngineOverlayStore,
) {
    private class Modules(val bridge: PyObject, val overlayLoader: PyObject)

    private val startLock = Any()
    private val verifyLock = Any()

    @Volatile
    private var modules: Modules? = null
    private val verified = mutableSetOf<EngineId>()

    /** Wire names of the engines whose downloaded version this process put on Python's path. */
    @Volatile
    var overlaysInUse: Set<String> = emptySet()
        private set

    /** The `engine_bridge` module, starting Python first when needed. Throws when it cannot start. */
    fun bridge(): PyObject = modules().bridge

    /**
     * The `engine_bridge` module, after checking that the downloaded version of [engine] can be
     * imported. When it cannot, it is marked bad and the built-in version takes its place.
     */
    fun bridgeFor(engine: EngineId): PyObject {
        val modules = modules()
        synchronized(verifyLock) {
            if (engine !in verified) {
                if (engine.wireName in overlaysInUse) {
                    val works = modules.overlayLoader
                        .callAttr("verify", store.enginesDir.path, engine.wireName).toBoolean()
                    if (!works) {
                        Log.w(TAG, "Downloaded ${engine.wireName} could not be imported; using the built-in version")
                        overlaysInUse = overlaysInUse - engine.wireName
                        store.changed()
                    }
                }
                verified += engine
            }
        }
        return modules.bridge
    }

    /** Whether [engine] runs from a downloaded version. Call after [bridgeFor]. */
    fun isOverlay(engine: EngineId): Boolean =
        modules().overlayLoader.callAttr("is_overlay", engine.wireName).toBoolean()

    /** Notices when Python itself stopped using a downloaded engine because it did not work. */
    fun syncOverlays() {
        val dropped = overlaysInUse.filter { store.badVersion(it) != null && store.activeVersion(it) == null }
        if (dropped.isEmpty()) return
        overlaysInUse = overlaysInUse - dropped.toSet()
        store.changed()
    }

    /** Wraps [sink] in a Python function taking one string. */
    fun callable(sink: EventSink): PyObject = modules().overlayLoader.callAttr("callable_sink", sink)

    private fun modules(): Modules = modules ?: synchronized(startLock) {
        modules ?: start().also { modules = it }
    }

    private fun start(): Modules {
        store.prune()
        if (!Python.isStarted()) Python.start(AndroidPlatform(context))
        val python = Python.getInstance()
        val overlayLoader = python.getModule("overlay_loader")
        // Must happen before engine_bridge or any engine is imported.
        overlaysInUse = overlayLoader.callAttr("install", store.enginesDir.path)
            .asList().map { it.toString() }.toSet()
        store.changed()
        return Modules(python.getModule("engine_bridge"), overlayLoader)
    }

    private companion object {
        const val TAG = "PythonRuntime"
    }
}
