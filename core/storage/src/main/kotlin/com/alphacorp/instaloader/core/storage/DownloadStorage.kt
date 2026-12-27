package com.alphacorp.instaloader.core.storage

import android.content.Intent
import com.alphacorp.instaloader.core.model.DownloadJob
import com.alphacorp.instaloader.core.model.MediaType
import java.io.File

/** What must happen before files can be written to the chosen save location. */
enum class StorageAccess {
    READY,
    /** Android 9 and below: the runtime WRITE_EXTERNAL_STORAGE permission is needed. */
    NEEDS_WRITE_PERMISSION,
    /** A custom folder is set and "All files access" is not granted (Android 11+). */
    NEEDS_ALL_FILES_ACCESS,
}

/** Where an engine should write for one job. */
data class OutputLocation(
    /** Directory handed to the engine. */
    val workDir: File,
    /** True when files in [workDir] must be moved to their final place with [DownloadStorage.publish]. */
    val staged: Boolean,
    /** Folder shown to the user, e.g. "Downloads/InstaLoaderApp". */
    val displayRoot: String,
    /** App-private directory for secrets of this job; never backed up, removed by cleanUp. */
    val privateDir: File,
)

data class PublishedFile(
    /** Absolute path or content URI string of the final file. */
    val ref: String,
    val displayName: String,
    val bytes: Long,
    /** Final folder shown to the user, e.g. "Downloads/InstaLoaderApp/natgeo". */
    val displayFolder: String,
    /** Absolute path or content URI string of the final folder. */
    val folderRef: String,
)

class StorageFullException : Exception("No space left on the device")
class FolderUnavailableException(message: String) : Exception(message)

/** Outcome of the user picking a folder in the system picker. */
sealed interface FolderChoice {
    data class Accepted(val path: String, val display: String) : FolderChoice
    /** SD cards and cloud providers cannot be written by path. */
    data class NotOnInternalStorage(val display: String) : FolderChoice
}

interface DownloadStorage {
    suspend fun access(): StorageAccess

    /** Human-readable save location for Settings, e.g. "Downloads/InstaLoaderApp". */
    suspend fun displayRoot(): String

    /** Free bytes at the save location. */
    suspend fun freeBytes(): Long

    /** Creates the working directory for [job]. Throws [FolderUnavailableException]. */
    suspend fun prepare(job: DownloadJob): OutputLocation

    /**
     * Moves one engine-written [file] to its final place, keeping its path relative to
     * [location]'s work directory. A no-op move when the location is not staged.
     * Throws [StorageFullException] or [FolderUnavailableException].
     */
    suspend fun publish(location: OutputLocation, file: File, mediaType: MediaType): PublishedFile

    /** Removes the working directory of a finished or abandoned job. */
    suspend fun cleanUp(location: OutputLocation)

    /** Removes working directories left behind by a dead process. Only call while no job runs. */
    suspend fun sweepStale() {}

    /** True when the file behind [ref] still exists. */
    suspend fun exists(ref: String): Boolean

    /** Writes a small JPEG thumbnail of [ref] into app storage and returns its path, or null. */
    suspend fun createThumbnail(ref: String, mediaType: MediaType, jobId: Long): String?

    /** Intents to try, in order, for showing a folder in a file manager. Empty when none can. */
    fun openFolderIntents(folderRef: String): List<Intent>

    /** Intent that opens one saved file in another app. */
    fun openFileIntent(ref: String, mediaType: MediaType): Intent

    /** Interprets the tree URI returned by the system folder picker. */
    fun resolvePickedFolder(treeUri: android.net.Uri): FolderChoice

    /** Intent for the "All files access" settings page, or null below Android 11. */
    fun allFilesAccessIntent(): Intent?
}
