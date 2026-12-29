package com.alphacorp.instaloader.core.python.update

import android.content.Context
import android.util.Log
import com.alphacorp.instaloader.core.common.ApplicationScope
import com.alphacorp.instaloader.core.common.Clock
import com.alphacorp.instaloader.core.common.IoDispatcher
import com.alphacorp.instaloader.core.model.EngineId
import com.alphacorp.instaloader.core.model.EngineVersion
import com.alphacorp.instaloader.core.python.EngineUpdateState
import com.alphacorp.instaloader.core.python.CheckResult
import com.alphacorp.instaloader.core.python.EngineUpdater
import com.alphacorp.instaloader.core.python.PythonEngineRunner
import com.alphacorp.instaloader.core.python.PythonRuntime
import com.alphacorp.instaloader.core.python.UpdateResult
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Updates engines from PyPI. A new version is unpacked next to the running one and is picked up
 * when Python starts next time, because a loaded package cannot be swapped.
 */
@Singleton
internal class PyPiEngineUpdater @Inject constructor(
    @ApplicationContext private val context: Context,
    private val runner: PythonEngineRunner,
    private val runtime: PythonRuntime,
    private val store: EngineOverlayStore,
    private val pypi: PyPiClient,
    private val network: NetworkStatus,
    private val clock: Clock,
    @IoDispatcher private val io: CoroutineDispatcher,
    @ApplicationScope private val appScope: CoroutineScope,
) : EngineUpdater {

    private val recordFile by lazy { CheckRecordFile(File(context.filesDir, RECORD_FILE)) }

    /** Null until read from disk. */
    private val records = MutableStateFlow<Map<String, CheckRecord>?>(null)
    private val running = MutableStateFlow<Map<EngineId, EngineVersion>>(emptyMap())
    private val updatedInProcess = MutableStateFlow<Set<EngineId>>(emptySet())
    private val updating = MutableStateFlow<EngineId?>(null)

    /** One check, update or reset at a time. */
    private val operation = Mutex()
    private val recordLock = Mutex()
    private val versionLock = Mutex()

    override val states: Flow<List<EngineUpdateState>> =
        combine(records, running, updatedInProcess, store.revision, updating) { _, _, _, _, _ ->
            EngineId.entries.map { facts(it).state() }
        }
            .onStart {
                loadRecords()
                // Starting Python takes seconds; the stored values are shown meanwhile.
                appScope.launch(io) { refreshVersions() }
            }
            .distinctUntilChanged()
            .flowOn(io)

    override suspend fun check(): CheckResult = withContext(io) {
        operation.withLock {
            if (!network.isOnline()) return@withLock CheckResult.Offline
            loadRecords()
            refreshVersions()
            var unanswered = false
            for (engine in EngineId.entries) {
                try {
                    lookUp(engine)
                } catch (error: PyPiException) {
                    Log.w(TAG, "Could not check ${engine.pypiName}", error)
                    unanswered = true
                }
            }
            when {
                !unanswered -> CheckResult.Checked(EngineId.entries.count { facts(it).state().available != null })
                network.isOnline() -> CheckResult.PyPiUnreachable
                else -> CheckResult.Offline
            }
        }
    }

    // In the app's scope: half an update is of no use to anyone.
    override suspend fun update(engine: EngineId): UpdateResult = appScope.async(io) { installUpdate(engine) }.await()

    private suspend fun installUpdate(engine: EngineId): UpdateResult =
        operation.withLock {
            if (!network.isOnline()) return@withLock UpdateResult.Offline
            updating.value = engine
            try {
                loadRecords()
                refreshVersions()
                install(engine)
            } catch (error: HashMismatchException) {
                Log.w(TAG, "Rejected a download of ${engine.pypiName}", error)
                UpdateResult.HashMismatch
            } catch (error: PyPiException) {
                Log.w(TAG, "Could not download ${engine.pypiName}", error)
                unreachable()
            } catch (error: IOException) {
                Log.w(TAG, "Could not install ${engine.pypiName}", error)
                UpdateResult.Failed(error.message ?: error.javaClass.simpleName)
            } finally {
                updating.value = null
            }
        }

    override suspend fun resetToBuiltIn(): Unit = withContext(io) {
        operation.withLock {
            if (!store.reset(inUse = runtime.overlaysInUse)) Log.w(TAG, "Some engine files could not be deleted")
            updatedInProcess.value = emptySet()
        }
    }

    private suspend fun install(engine: EngineId): UpdateResult {
        val selection = lookUp(engine)
        val best = selection.best
        val effective = facts(engine).effective
        if (best == null || !EngineFacts.isNewer(best.versionText, effective)) {
            val newest = selection.newestStable
            val newerExists = newest != null && EngineFacts.isNewer(newest, effective)
            return when {
                newerExists || effective == null -> UpdateResult.NeedsNewerApp
                else -> UpdateResult.Installed(effective)
            }
        }
        val directory = File(context.cacheDir, DOWNLOAD_DIR)
        directory.deleteRecursively()
        if (!directory.mkdirs()) throw IOException("Cannot create ${directory.path}")
        try {
            val file = File(directory, "${engine.wireName}.whl")
            pypi.download(best.wheel, file)
            store.install(engine.wireName, best.versionText, file, best.wheel.sha256, clock.now())
        } finally {
            directory.deleteRecursively()
        }
        updatedInProcess.update { it + engine }
        return UpdateResult.Installed(best.versionText)
    }

    /** Asks PyPI about [engine] and remembers the answer. */
    private suspend fun lookUp(engine: EngineId): ReleaseSelection {
        val index = pypi.project(engine.pypiName)
        val selection = PyPiIndex.select(index) { version -> pypi.requiresDist(engine.pypiName, version) }
        saveRecords { records ->
            val old = records[engine.wireName] ?: CheckRecord()
            val new = old.copy(best = selection.best?.versionText, newest = selection.newestStable)
            records + (engine.wireName to new)
        }
        return selection
    }

    /** Asks Python for the versions it runs. They cannot change while the process lives. */
    private suspend fun refreshVersions() = versionLock.withLock {
        val missing = EngineId.entries.filter { it !in running.value }
        if (missing.isEmpty()) return@withLock
        for (engine in missing) {
            val version = runner.version(engine) ?: continue
            running.update { it + (engine to version) }
        }
        saveRecords { records ->
            records + running.value.map { (engine, version) ->
                val old = records[engine.wireName] ?: CheckRecord()
                engine.wireName to old.copy(installed = version.version, installedBuiltIn = version.builtIn)
            }
        }
    }

    private suspend fun loadRecords() = recordLock.withLock {
        if (records.value == null) records.value = recordFile.read()
    }

    private suspend fun saveRecords(change: (Map<String, CheckRecord>) -> Map<String, CheckRecord>) =
        recordLock.withLock {
            val current = records.value ?: recordFile.read()
            val changed = change(current)
            if (changed != current) recordFile.write(changed)
            records.value = changed
        }

    private fun facts(engine: EngineId) = EngineFacts(
        engine = engine,
        record = records.value?.get(engine.wireName) ?: CheckRecord(),
        running = running.value[engine],
        active = store.activeVersion(engine.wireName),
        bad = store.badVersion(engine.wireName),
        updatedInProcess = engine in updatedInProcess.value,
        updating = updating.value == engine,
    )

    /** The network may have gone away while waiting for the answer. */
    private fun unreachable(): UpdateResult =
        if (network.isOnline()) UpdateResult.PyPiUnreachable else UpdateResult.Offline

    private companion object {
        const val TAG = "EngineUpdater"
        const val RECORD_FILE = "engine_updates.json"
        const val DOWNLOAD_DIR = "engine-updates"
    }
}
