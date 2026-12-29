package com.alphacorp.instaloader.core.storage

import com.alphacorp.instaloader.core.model.MediaType
import java.io.File
import java.io.IOException
import java.util.Locale

/** How files reach the save location on this Android version with these settings. */
internal enum class StorageMode {
    /** API 29+, default folder: staged in app storage, then inserted into MediaStore.Downloads. */
    STAGED_MEDIA_STORE,
    /** API 24..28, default folder: written by path into the public Downloads directory. */
    LEGACY_PUBLIC,
    /** A user-picked folder on primary storage, written by path. */
    CUSTOM,
}

/** A tree document id of the form "volume:path". */
internal data class TreeDocument(val volume: String, val path: String)

/** Pure path, name and size rules. Nothing here touches the Android framework. */
internal object StoragePaths {
    const val APP_FOLDER = "InstaLoaderApp"

    /** Value of Environment.DIRECTORY_DOWNLOADS, the first segment of RELATIVE_PATH. */
    const val DOWNLOAD_DIR = "Download"
    const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"
    const val PRIMARY_VOLUME = "primary"
    const val MIME_UNKNOWN = "application/octet-stream"
    const val THUMB_MAX_EDGE = 256
    const val COPY_BUFFER_BYTES = 256 * 1024

    private const val API_Q = 29
    private const val API_R = 30

    // Kept to types where Android's own extension table gives the same answer, so
    // MediaStore never appends a second extension to the display name.
    private val mimeByExtension = mapOf(
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "png" to "image/png",
        "webp" to "image/webp",
        "gif" to "image/gif",
        "heic" to "image/heic",
        "mp4" to "video/mp4",
        "mov" to "video/quicktime",
        "webm" to "video/webm",
        "mkv" to "video/x-matroska",
        "json" to "application/json",
        "txt" to "text/plain",
    )

    /**
     * A custom folder cannot be written by path on API 29 (scoped storage without
     * "All files access"), so it is ignored there.
     */
    fun storageMode(sdk: Int, customFolder: String?): StorageMode = when {
        !customFolder.isNullOrBlank() && supportsCustomFolder(sdk) -> StorageMode.CUSTOM
        sdk >= API_Q -> StorageMode.STAGED_MEDIA_STORE
        else -> StorageMode.LEGACY_PUBLIC
    }

    fun supportsCustomFolder(sdk: Int): Boolean = sdk != API_Q

    /**
     * Moves [file] into [folder]. The target appears only when complete. An existing file of that
     * name is replaced when [mayReplace] allows it; otherwise the new one gets a number.
     */
    fun moveInto(file: File, folder: File, mayReplace: (File) -> Boolean, checkCancelled: () -> Unit): File {
        if (!folder.isDirectory && !folder.mkdirs() && !folder.isDirectory) {
            throw IOException("Cannot create ${folder.path}")
        }
        val target = freeName(File(folder, file.name), mayReplace)
        if (file.renameTo(target)) return target
        // Another volume, or a file system that does not rename across folders.
        val pending = File(folder, ".${target.name}.part")
        try {
            pending.outputStream().use { output ->
                file.inputStream().use { input ->
                    val buffer = ByteArray(COPY_BUFFER_BYTES)
                    while (true) {
                        checkCancelled()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                    }
                }
                output.fd.sync()
            }
            if (!pending.renameTo(target)) throw IOException("Cannot create ${target.path}")
        } finally {
            pending.delete()
        }
        file.delete()
        return target
    }

    private fun freeName(wanted: File, mayReplace: (File) -> Boolean): File {
        if (!wanted.exists() || mayReplace(wanted)) return wanted
        val name = wanted.nameWithoutExtension
        val extension = wanted.extension.let { if (it.isEmpty()) "" else ".$it" }
        return generateSequence(1) { it + 1 }
            .map { File(wanted.parentFile, "$name ($it)$extension") }
            .first { !it.exists() || mayReplace(it) }
    }

    fun requiredAccess(
        mode: StorageMode,
        sdk: Int,
        hasWritePermission: Boolean,
        isStorageManager: Boolean,
    ): StorageAccess = when (mode) {
        StorageMode.STAGED_MEDIA_STORE -> StorageAccess.READY
        StorageMode.LEGACY_PUBLIC -> writeAccess(hasWritePermission)
        StorageMode.CUSTOM ->
            if (sdk >= API_R) {
                if (isStorageManager) StorageAccess.READY else StorageAccess.NEEDS_ALL_FILES_ACCESS
            } else {
                writeAccess(hasWritePermission)
            }
    }

    private fun writeAccess(granted: Boolean) =
        if (granted) StorageAccess.READY else StorageAccess.NEEDS_WRITE_PERMISSION

    /**
     * Directory of [file] relative to [workDir] with '/' separators; empty when the file
     * sits directly in [workDir]. Throws [IllegalArgumentException] when it is not inside.
     */
    fun relativeDir(workDir: File, file: File): String {
        val base = workDir.absoluteFile.normalize().path.trimEnd(File.separatorChar)
        val parent = (file.absoluteFile.normalize().parentFile
            ?: throw IllegalArgumentException("${file.path} has no parent directory"))
            .path.trimEnd(File.separatorChar)
        if (parent == base) return ""
        require(parent.startsWith(base + File.separatorChar)) {
            "${file.path} is not inside ${workDir.path}"
        }
        return parent.substring(base.length + 1)
            .split(File.separatorChar)
            .filter { it.isNotEmpty() }
            .joinToString("/")
    }

    /** RELATIVE_PATH as MediaStore stores it: always with a trailing slash. */
    fun mediaStoreRelativePath(relativeDir: String): String {
        val dir = relativeDir.trim('/')
        return if (dir.isEmpty()) "$DOWNLOAD_DIR/$APP_FOLDER/" else "$DOWNLOAD_DIR/$APP_FOLDER/$dir/"
    }

    fun joinDisplay(root: String, relativeDir: String): String {
        val dir = relativeDir.trim('/')
        return if (dir.isEmpty()) root.trimEnd('/') else "${root.trimEnd('/')}/$dir"
    }

    fun extensionOf(fileName: String): String =
        fileName.substringAfterLast('/').substringAfterLast('.', "").lowercase(Locale.ROOT)

    /** MIME type from the file extension, or null when the extension is not a known media type. */
    fun mimeTypeFor(fileName: String): String? = mimeByExtension[extensionOf(fileName)]

    /** MIME type for a view intent when the extension says nothing. */
    fun viewMimeFallback(mediaType: MediaType): String = when (mediaType) {
        MediaType.PHOTO -> "image/*"
        MediaType.VIDEO -> "video/*"
        MediaType.OTHER -> "*/*"
    }

    /** Splits "primary:DCIM/Insta" into volume and path; null when there is no volume part. */
    fun parseTreeDocumentId(documentId: String): TreeDocument? {
        val colon = documentId.indexOf(':')
        if (colon <= 0) return null
        val path = documentId.substring(colon + 1)
            .split('/')
            .filter { it.isNotEmpty() }
            .joinToString("/")
        return TreeDocument(documentId.substring(0, colon), path)
    }

    fun isSafeRelativePath(path: String): Boolean =
        path.split('/').none { it == ".." || it == "." }

    /** Document id on the primary volume for [folderPath], or null when it is elsewhere. */
    fun primaryDocumentId(folderPath: String, storageRoot: String): String? {
        val relative = relativeToRoot(folderPath, storageRoot) ?: return null
        return "$PRIMARY_VOLUME:$relative"
    }

    /** "Internal storage/DCIM/Insta" for a path on primary storage; the path itself otherwise. */
    fun displayPath(path: String, storageRoot: String, internalLabel: String): String {
        val relative = relativeToRoot(path, storageRoot) ?: return path
        return if (relative.isEmpty()) internalLabel else "$internalLabel/$relative"
    }

    /** Name to show for a picked folder that cannot be used. */
    fun rejectedFolderName(
        authority: String?,
        documentId: String?,
        sdCardLabel: String,
        otherLabel: String,
    ): String {
        val parsed = documentId?.let(::parseTreeDocumentId)
        if (authority == EXTERNAL_STORAGE_AUTHORITY && parsed != null) {
            return if (parsed.path.isEmpty()) sdCardLabel else "$sdCardLabel/${parsed.path}"
        }
        val tail = (parsed?.path ?: documentId.orEmpty())
            .trimEnd('/')
            .substringAfterLast('/')
            .substringAfterLast(':')
        return tail.ifBlank { otherLabel }
    }

    /** Largest power of two that keeps the long edge at or above [maxEdge]. */
    fun sampleSize(width: Int, height: Int, maxEdge: Int = THUMB_MAX_EDGE): Int {
        val longEdge = maxOf(width, height)
        var sample = 1
        while (longEdge / (sample * 2) >= maxEdge) sample *= 2
        return sample
    }

    /** Size with the long edge at most [maxEdge], aspect ratio kept, never enlarged. */
    fun scaledSize(width: Int, height: Int, maxEdge: Int = THUMB_MAX_EDGE): Pair<Int, Int> {
        val longEdge = maxOf(width, height)
        if (longEdge <= maxEdge) return width to height
        val scale = maxEdge.toDouble() / longEdge
        return maxOf(1, Math.round(width * scale).toInt()) to maxOf(1, Math.round(height * scale).toInt())
    }

    fun isNoSpaceMessage(message: String?): Boolean =
        message != null && (message.contains("ENOSPC") || message.contains("No space left", ignoreCase = true))

    /** Removes `.tmp/ytdlp-<job>` folders, which may hold a login, and `.tmp` once it is empty. */
    fun deleteStrayCookieDirs(downloadFolder: File) {
        val parent = File(downloadFolder, ".tmp")
        parent.listFiles().orEmpty()
            .filter { it.isDirectory && STRAY_COOKIE_DIR.matches(it.name) }
            .forEach { it.deleteRecursively() }
        // Fails, as it should, when anything else is in there.
        if (parent.isDirectory) parent.delete()
    }

    private val STRAY_COOKIE_DIR = Regex("""ytdlp-\d+""")

    private fun relativeToRoot(path: String, root: String): String? {
        val cleanRoot = root.trimEnd('/')
        val cleanPath = path.trimEnd('/')
        return when {
            cleanRoot.isEmpty() -> null
            cleanPath == cleanRoot -> ""
            cleanPath.startsWith("$cleanRoot/") -> cleanPath.substring(cleanRoot.length + 1)
            else -> null
        }
    }
}
