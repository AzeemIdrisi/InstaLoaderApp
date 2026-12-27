package com.alphacorp.instaloader.core.python.update

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Engine packages downloaded from PyPI, on disk. The layout is shared with `overlay_loader.py`:
 *
 * ```
 * <enginesDir>/<wireName>/current             active version (text)
 * <enginesDir>/<wireName>/BAD                 the active version failed to import
 * <enginesDir>/<wireName>/<version>/          unpacked wheel
 * <enginesDir>/<wireName>/<version>/overlay.json
 * ```
 */
class EngineOverlayStore(val enginesDir: File) {

    private val lock = Any()
    private val _revision = MutableStateFlow(0)

    /** Changes whenever the files on disk change. */
    val revision: StateFlow<Int> = _revision

    /** Runs [block] while no other thread changes the store. */
    fun <T> exclusive(block: () -> T): T = synchronized(lock, block)

    /** Version that Python will load at its next start, or null for the built-in one. */
    fun activeVersion(wireName: String): String? = exclusive {
        val engineDir = engineDir(wireName)
        if (File(engineDir, BAD_MARKER).exists()) return@exclusive null
        val version = readPointer(engineDir) ?: return@exclusive null
        version.takeIf { isUsable(File(engineDir, it), wireName) }
    }

    /** Version that was installed but did not work, if that is why the built-in one is used. */
    fun badVersion(wireName: String): String? = exclusive {
        val engineDir = engineDir(wireName)
        val marker = File(engineDir, BAD_MARKER)
        if (!marker.exists()) return@exclusive null
        val recorded = try {
            marker.readText().trim()
        } catch (_: IOException) {
            ""
        }
        recorded.ifEmpty { readPointer(engineDir) }
    }

    /**
     * Unpacks [wheel] as [version] of an engine and makes it the active one.
     *
     * @throws UnsafeArchiveException when the wheel is not safe to unpack
     * @throws IOException when it is not a wheel of this engine or the disk cannot be written
     */
    fun install(wireName: String, version: String, wheel: File, sha256: String, now: Long) {
        if (!isSafeVersionName(version)) throw IOException("Unusable version name: $version")
        exclusive {
            val engineDir = engineDir(wireName)
            if (!engineDir.isDirectory && !engineDir.mkdirs()) throw IOException("Cannot create ${engineDir.path}")
            val staging = File(engineDir, TEMP_PREFIX + version)
            val target = File(engineDir, version)
            // A version unpacked before may be in use by the running Python: only switch to it.
            if (!isUsable(target, wireName)) unpack(wheel, staging, target, OverlayManifest(wireName, version, wheel.name, sha256, now))
            // The pointer is switched last and in one step, so a crash leaves the old version active.
            val pending = File(engineDir, "$POINTER_FILE$TEMP_SUFFIX")
            writeSynced(pending, version)
            if (!pending.renameTo(File(engineDir, POINTER_FILE))) {
                pending.delete()
                throw IOException("Cannot switch to the new engine version")
            }
            File(engineDir, BAD_MARKER).delete()
        }
        changed()
    }

    private fun unpack(wheel: File, staging: File, target: File, manifest: OverlayManifest) {
        try {
            staging.deleteRecursively()
            WheelExtractor.extract(wheel, staging)
            if (!File(staging, "${manifest.engine}/__init__.py").isFile) {
                throw IOException("The wheel does not contain the ${manifest.engine} package")
            }
            writeSynced(File(staging, MANIFEST_FILE), json.encodeToString(manifest))
            if (target.exists() && !target.deleteRecursively()) throw IOException("Cannot replace ${target.path}")
            if (!staging.renameTo(target)) throw IOException("Cannot move the unpacked engine into place")
        } catch (error: Throwable) {
            staging.deleteRecursively()
            throw error
        }
    }

    /** Tells observers that the files changed; called directly when `overlay_loader.py` changed them. */
    fun changed() {
        _revision.update { it + 1 }
    }

    /**
     * Removes downloaded engines. Versions of the engines in [inUse] are loaded by the running
     * Python and may still import modules lazily, so only their pointers are removed; [prune]
     * deletes the files at the next start.
     *
     * @return false when something could not be deleted
     */
    fun reset(inUse: Set<String> = emptySet()): Boolean {
        val complete = exclusive {
            if (inUse.isEmpty()) return@exclusive enginesDir.deleteRecursively()
            var ok = true
            enginesDir.listFiles()?.forEach { entry ->
                if (entry.name in inUse) {
                    for (name in listOf(POINTER_FILE, BAD_MARKER, "$POINTER_FILE$TEMP_SUFFIX")) {
                        val file = File(entry, name)
                        if (file.exists() && !file.delete()) ok = false
                    }
                } else if (!entry.deleteRecursively()) {
                    ok = false
                }
            }
            ok
        }
        changed()
        return complete
    }

    /**
     * Deletes everything that is not the active version of an engine. Only safe before Python has
     * put the overlays on its path.
     */
    fun prune() = exclusive<Unit> {
        val engineDirs = enginesDir.listFiles() ?: return@exclusive
        for (engineDir in engineDirs) {
            if (!engineDir.isDirectory) {
                engineDir.delete()
                continue
            }
            val bad = File(engineDir, BAD_MARKER).exists()
            val keep = if (bad) null else readPointer(engineDir)
            engineDir.listFiles()?.forEach { entry ->
                when {
                    entry.isDirectory && entry.name != keep -> entry.deleteRecursively()
                    entry.name.endsWith(TEMP_SUFFIX) -> entry.delete()
                }
            }
            if (engineDir.list().isNullOrEmpty()) engineDir.delete()
        }
        if (enginesDir.list().isNullOrEmpty()) enginesDir.delete()
    }

    private fun engineDir(wireName: String) = File(enginesDir, wireName)

    private fun isUsable(versionDir: File, wireName: String): Boolean =
        File(versionDir, MANIFEST_FILE).isFile && File(versionDir, "$wireName/__init__.py").isFile

    private fun readPointer(engineDir: File): String? {
        val pointer = File(engineDir, POINTER_FILE)
        if (!pointer.isFile || pointer.length() > MAX_POINTER_BYTES) return null
        return try {
            pointer.readText().trim().takeIf { isSafeVersionName(it) }
        } catch (_: IOException) {
            null
        }
    }

    private fun writeSynced(file: File, text: String) {
        FileOutputStream(file).use { output ->
            output.write(text.toByteArray(Charsets.UTF_8))
            output.flush()
            output.fd.sync()
        }
    }

    @Serializable
    private data class OverlayManifest(
        val engine: String,
        val version: String,
        val wheel: String,
        val sha256: String,
        val installedAt: Long,
    )

    companion object {
        const val POINTER_FILE = "current"
        const val BAD_MARKER = "BAD"
        const val MANIFEST_FILE = "overlay.json"
        private const val TEMP_PREFIX = ".tmp-"
        private const val TEMP_SUFFIX = ".tmp"
        private const val MAX_POINTER_BYTES = 200L
        private val VERSION_NAME = Regex("""[A-Za-z0-9][A-Za-z0-9._+!-]{0,99}""")
        private val json = Json { encodeDefaults = true }

        /** True when [version] can be used as a folder name without leaving the engine's folder. */
        fun isSafeVersionName(version: String): Boolean =
            VERSION_NAME.matches(version) && version != POINTER_FILE && version != BAD_MARKER
    }
}
