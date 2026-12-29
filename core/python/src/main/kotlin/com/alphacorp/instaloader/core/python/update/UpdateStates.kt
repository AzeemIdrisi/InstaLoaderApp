package com.alphacorp.instaloader.core.python.update

import com.alphacorp.instaloader.core.model.EngineId
import com.alphacorp.instaloader.core.model.EngineVersion
import com.alphacorp.instaloader.core.python.EngineUpdateState
import java.io.File
import java.io.IOException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What was last learned about one engine, kept so Settings has content before Python starts. */
@Serializable
internal data class CheckRecord(
    /** Newest version this app can run. */
    val best: String? = null,
    /** Newest final version on PyPI. */
    val newest: String? = null,
    val installed: String? = null,
    val installedBuiltIn: Boolean = true,
)

/** Stores [CheckRecord]s by engine wire name in a small JSON file. */
internal class CheckRecordFile(private val file: File) {

    fun read(): Map<String, CheckRecord> = try {
        if (file.isFile) json.decodeFromString(Content.serializer(), file.readText()).engines else emptyMap()
    } catch (_: IOException) {
        emptyMap()
    } catch (_: IllegalArgumentException) {
        emptyMap()
    }

    /** Best effort: losing the file only means the next check starts from nothing. */
    fun write(records: Map<String, CheckRecord>) {
        val pending = File(file.path + ".tmp")
        try {
            pending.writeText(json.encodeToString(Content.serializer(), Content(records)))
            if (!pending.renameTo(file)) pending.delete()
        } catch (_: IOException) {
            pending.delete()
        }
    }

    @Serializable
    private data class Content(val engines: Map<String, CheckRecord> = emptyMap())

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
    }
}

/** Everything known about one engine, from which its [EngineUpdateState] follows. */
internal data class EngineFacts(
    val engine: EngineId,
    val record: CheckRecord,
    /** Version Python reports in this process, or null while unknown. */
    val running: EngineVersion?,
    /** Downloaded version that Python will use at its next start. */
    val active: String?,
    /** Downloaded version that turned out not to work. */
    val bad: String?,
    /** An update was installed since the app started. */
    val updatedInProcess: Boolean,
    val updating: Boolean = false,
) {
    private val installed: EngineVersion? =
        running ?: record.installed?.let { EngineVersion(it, record.installedBuiltIn) }

    /**
     * Version in use after a restart, or null when unknown. After a reset the running version is
     * still the downloaded one, which says nothing about the built-in one that comes next.
     */
    val effective: String? get() = active ?: installed?.takeUnless { running?.builtIn == false }?.version

    fun state(): EngineUpdateState {
        val newestIsUsable = record.best != null &&
            (record.newest == null || !isNewer(record.newest, record.best))
        return EngineUpdateState(
            engine = engine,
            installed = installed,
            // A version that already failed here is not offered again.
            available = record.best?.takeIf { best ->
                isNewer(best, effective) && (bad == null || !Pep440Version.same(best, bad))
            },
            restartPending = restartPending(),
            needsNewerApp = record.newest != null && !newestIsUsable && isNewer(record.newest, effective),
            updating = updating,
        )
    }

    private fun restartPending(): Boolean = when {
        running == null -> updatedInProcess && active != null
        active == null -> !running.builtIn
        else -> running.builtIn || !Pep440Version.same(active, running.version)
    }

    companion object {
        /** True when [version] is newer than [than], or when [than] is unknown. */
        fun isNewer(version: String, than: String?): Boolean {
            val candidate = Pep440Version.parse(version) ?: return false
            val current = than?.let { Pep440Version.parse(it) } ?: return true
            return candidate > current
        }
    }
}
