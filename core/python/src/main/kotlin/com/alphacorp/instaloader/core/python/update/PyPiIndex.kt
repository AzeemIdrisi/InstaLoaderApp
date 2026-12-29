package com.alphacorp.instaloader.core.python.update

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull

internal data class ReleaseFile(
    val filename: String,
    val url: String,
    val sha256: String?,
    val requiresPython: String?,
    val yanked: Boolean,
    val size: Long,
)

internal data class WheelFile(
    val filename: String,
    val url: String,
    val sha256: String,
    val size: Long,
)

/** A release that can be unpacked on top of the bundled Python, before its dependencies are checked. */
internal data class ReleaseCandidate(
    /** Version exactly as PyPI spells it; used in URLs and as the folder name. */
    val versionText: String,
    val version: Pep440Version,
    val wheel: WheelFile,
)

internal data class ProjectIndex(
    /** Version described by [latestRequiresDist]. */
    val latestVersion: String?,
    val latestRequiresDist: List<String>,
    val releases: Map<String, List<ReleaseFile>>,
)

internal data class ReleaseSelection(
    /** Newest release the app can run, or null. */
    val best: ReleaseCandidate?,
    /** Newest final release on PyPI, whether or not the app can run it. */
    val newestStable: String?,
)

/** Reads the JSON served at `https://pypi.org/pypi/<project>/json`. */
internal object PyPiIndex {

    /** How many releases to look at, newest first, before giving up on finding a usable one. */
    const val MAX_DEPENDENCY_LOOKUPS = 6

    private val json = Json { ignoreUnknownKeys = true }
    private val PURE_WHEEL_SUFFIXES = listOf("-py3-none-any.whl", "-py2.py3-none-any.whl")
    private val SHA256 = Regex("[0-9a-fA-F]{64}")

    /** @throws SerializationException when [text] is not a PyPI project document. */
    fun parse(text: String): ProjectIndex {
        val root = json.parseToJsonElement(text) as? JsonObject
            ?: throw SerializationException("PyPI response is not a JSON object")
        val info = root["info"] as? JsonObject
        val releases = (root["releases"] as? JsonObject).orEmpty().mapValues { (_, files) ->
            (files as? JsonArray).orEmpty().mapNotNull { releaseFile(it) }
        }
        return ProjectIndex(
            latestVersion = info?.string("version"),
            latestRequiresDist = requiresDist(info),
            releases = releases,
        )
    }

    /** `requires_dist` from the JSON served at `https://pypi.org/pypi/<project>/<version>/json`. */
    fun parseRequiresDist(text: String): List<String> {
        val root = json.parseToJsonElement(text) as? JsonObject
            ?: throw SerializationException("PyPI response is not a JSON object")
        return requiresDist(root["info"] as? JsonObject)
    }

    /**
     * Final, non-yanked releases that ship a pure-Python wheel accepted by [python], newest
     * first.
     */
    fun candidates(index: ProjectIndex, python: Pep440Version): List<ReleaseCandidate> =
        index.releases.mapNotNull { (versionText, files) ->
            val version = Pep440Version.parse(versionText)?.takeUnless { it.isPrerelease }
                ?: return@mapNotNull null
            val wheel = pureWheel(files, python) ?: return@mapNotNull null
            ReleaseCandidate(versionText, version, wheel)
        }.sortedByDescending { it.version }

    /** The pure-Python wheel among [files] that is not yanked and allows [python], if any. */
    fun pureWheel(files: List<ReleaseFile>, python: Pep440Version): WheelFile? =
        files.firstNotNullOfOrNull { file ->
            val usable = !file.yanked &&
                PURE_WHEEL_SUFFIXES.any { file.filename.endsWith(it) } &&
                file.url.startsWith("https://") &&
                file.sha256 != null &&
                // No requires_python means any version; an unreadable one is treated as a "no".
                (file.requiresPython.isNullOrBlank() || SpecifierSet.allows(file.requiresPython, python))
            if (usable) WheelFile(file.filename, file.url, file.sha256.lowercase(), file.size) else null
        }

    /** Newest final release that still has a file which is not yanked. */
    fun newestStable(index: ProjectIndex): String? =
        index.releases
            .filterValues { files -> files.any { !it.yanked } }
            .keys
            .mapNotNull { text -> Pep440Version.parse(text)?.takeUnless { it.isPrerelease }?.let { text to it } }
            .maxByOrNull { it.second }
            ?.first

    /**
     * Picks the newest candidate whose hard dependencies are all in [bundled].
     *
     * [requiresDistOf] returns the `requires_dist` of one version; it is only called for versions
     * other than the one the index already describes.
     */
    suspend fun select(
        index: ProjectIndex,
        bundled: Map<String, String> = Requirements.BUNDLED,
        environment: MarkerEnvironment = MarkerEnvironment.Bundled,
        requiresDistOf: suspend (versionText: String) -> List<String>,
    ): ReleaseSelection {
        val best = candidates(index, environment.pythonVersion)
            .take(MAX_DEPENDENCY_LOOKUPS)
            .firstOrNull { candidate ->
                val requiresDist =
                    if (candidate.versionText == index.latestVersion) index.latestRequiresDist
                    else requiresDistOf(candidate.versionText)
                Requirements.missing(requiresDist, bundled, environment).isEmpty()
            }
        return ReleaseSelection(best, newestStable(index))
    }

    private fun releaseFile(element: JsonElement): ReleaseFile? {
        val file = element as? JsonObject ?: return null
        return ReleaseFile(
            filename = file.string("filename") ?: return null,
            url = file.string("url") ?: return null,
            sha256 = (file["digests"] as? JsonObject)?.string("sha256")?.takeIf { SHA256.matches(it) },
            requiresPython = file.string("requires_python"),
            yanked = (file["yanked"] as? JsonPrimitive)?.booleanOrNull ?: false,
            size = (file["size"] as? JsonPrimitive)?.longOrNull ?: 0L,
        )
    }

    private fun requiresDist(info: JsonObject?): List<String> =
        (info?.get("requires_dist") as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNullIfString() }

    private fun JsonPrimitive.contentOrNullIfString(): String? = if (this is JsonNull || !isString) null else content

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNullIfString()

    private fun JsonObject?.orEmpty(): Map<String, JsonElement> = this ?: emptyMap()

    private fun JsonArray?.orEmpty(): List<JsonElement> = this ?: emptyList()
}
