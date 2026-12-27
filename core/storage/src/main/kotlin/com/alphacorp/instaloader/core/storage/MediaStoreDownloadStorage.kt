package com.alphacorp.instaloader.core.storage

import android.Manifest
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.DocumentsContract
import android.provider.Settings
import android.webkit.MimeTypeMap
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.alphacorp.instaloader.core.common.IoDispatcher
import com.alphacorp.instaloader.core.data.SettingsRepository
import com.alphacorp.instaloader.core.model.DownloadJob
import com.alphacorp.instaloader.core.model.MediaType
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Saves to Download/InstaLoaderApp through MediaStore with no permission on Android 10+,
 * by path with the write permission on Android 9 and below, and by path into a
 * user-picked folder when "All files access" is granted.
 */
@Singleton
class MediaStoreDownloadStorage @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: SettingsRepository,
    @IoDispatcher private val io: CoroutineDispatcher,
) : DownloadStorage {

    private val thumbnails = ThumbnailWriter(context)

    private data class Target(val mode: StorageMode, val dir: File, val displayRoot: String)

    override suspend fun access(): StorageAccess = withContext(io) { accessFor(target().mode) }

    override suspend fun displayRoot(): String = withContext(io) { target().displayRoot }

    override suspend fun freeBytes(): Long = withContext(io) {
        val start = target().dir
        availableBytes(existingAncestor(start))
            ?: availableBytes(Environment.getExternalStorageDirectory())
            ?: availableBytes(context.filesDir)
            // Unknown is reported as plenty so the UI does not warn about low storage by mistake.
            ?: Long.MAX_VALUE
    }

    override suspend fun prepare(job: DownloadJob): OutputLocation = withContext(io) {
        val target = target()
        when (accessFor(target.mode)) {
            StorageAccess.READY -> Unit
            StorageAccess.NEEDS_WRITE_PERMISSION ->
                throw FolderUnavailableException(context.getString(R.string.storage_error_write_permission))
            StorageAccess.NEEDS_ALL_FILES_ACCESS ->
                throw FolderUnavailableException(context.getString(R.string.storage_error_all_files_access))
        }
        val destination = target.dir.takeIf { target.mode != StorageMode.STAGED_MEDIA_STORE }
        // Better to find out now than after the first file has been downloaded.
        destination?.let(::ensureWritableDir)
        OutputLocation(createStagingDir(job.id), destination, target.displayRoot, createPrivateDir(job.id))
    }

    override suspend fun publish(
        location: OutputLocation,
        file: File,
        mediaType: MediaType,
        olderCopies: Set<String>,
    ): PublishedFile = withContext(io) {
        if (!file.isFile) {
            throw FileNotSavedException(context.getString(R.string.storage_error_file_missing, file.name))
        }
        val relativeDir = try {
            StoragePaths.relativeDir(location.workDir, file)
        } catch (e: IllegalArgumentException) {
            throw FileNotSavedException(context.getString(R.string.storage_error_outside_work_dir, file.name), e)
        }
        val displayFolder = StoragePaths.joinDisplay(location.displayRoot, relativeDir)
        val coroutineContext = currentCoroutineContext()
        val checkCancelled = { coroutineContext.ensureActive() }
        val destination = location.destination
        if (destination == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            publishToMediaStore(file, relativeDir, displayFolder, olderCopies, checkCancelled)
        } else {
            publishToFolder(file, File(destination ?: publicAppDir(), relativeDir), displayFolder, olderCopies, checkCancelled)
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun publishToMediaStore(
        file: File,
        relativeDir: String,
        displayFolder: String,
        olderCopies: Set<String>,
        checkCancelled: () -> Unit,
    ): PublishedFile {
        val entry = try {
            MediaStorePublisher(context.contentResolver).publish(
                file = file,
                relativeDir = relativeDir,
                mimeType = mimeTypeFor(file.name) ?: StoragePaths.MIME_UNKNOWN,
                olderCopies = olderCopies,
                checkCancelled = checkCancelled,
            )
        } catch (_: PublishFailure.NoSpace) {
            throw StorageFullException()
        } catch (e: PublishFailure.Unavailable) {
            throw FileNotSavedException(
                context.getString(R.string.storage_error_save_failed, file.name, displayFolder, e.reason), e,
            )
        }
        // Left for cleanUp when it cannot be removed now.
        file.delete()
        return PublishedFile(
            ref = entry.uri.toString(),
            displayName = entry.displayName,
            bytes = entry.bytes,
            displayFolder = displayFolder,
            folderRef = File(publicAppDir(), relativeDir).absolutePath,
            replaced = entry.replaced,
        )
    }

    private fun publishToFolder(
        file: File,
        folder: File,
        displayFolder: String,
        olderCopies: Set<String>,
        checkCancelled: () -> Unit,
    ): PublishedFile {
        val target = try {
            StoragePaths.moveInto(file, folder, { it.absolutePath in olderCopies }, checkCancelled)
        } catch (e: IOException) {
            if (StoragePaths.isNoSpaceMessage(e.message)) throw StorageFullException()
            // Tells a lost folder, which ends the job, from a problem with this one file.
            ensureWritableDir(folder)
            throw FileNotSavedException(
                context.getString(R.string.storage_error_save_failed, file.name, displayFolder, e.message.orEmpty()), e,
            )
        }
        MediaScannerConnection.scanFile(
            context,
            arrayOf(target.absolutePath),
            arrayOf(mimeTypeFor(target.name) ?: StoragePaths.MIME_UNKNOWN),
            null,
        )
        return PublishedFile(
            ref = target.absolutePath,
            displayName = target.name,
            bytes = target.length(),
            displayFolder = displayFolder,
            folderRef = folder.absolutePath,
        )
    }

    override suspend fun cleanUp(location: OutputLocation) {
        withContext(io) {
            location.privateDir.deleteRecursively()
            val dir = canonicalOrNull(location.workDir) ?: return@withContext
            // Only ever delete below a staging root, whatever the caller passed in.
            val insideStaging = stagingRoots().mapNotNull(::canonicalOrNull).any { root ->
                dir.path.startsWith(root.path + File.separator)
            }
            if (insideStaging) dir.deleteRecursively()
        }
    }

    override suspend fun sweepStale() {
        withContext(io) {
            // Job folders are named after their numeric id; anything else is not ours to delete.
            (stagingRoots() + privateRoot())
                .flatMap { root -> root.listFiles().orEmpty().toList() }
                .filter { it.isDirectory && it.name.toLongOrNull() != null }
                .forEach { it.deleteRecursively() }
            // Version 3.0.0 test builds kept yt-dlp's cookie file below the download folder.
            listOfNotNull(publicAppDir(), settings.current().customFolder?.let(::File))
                .forEach { StoragePaths.deleteStrayCookieDirs(it) }
        }
    }

    override suspend fun exists(ref: String): Boolean = withContext(io) {
        when {
            ref.isBlank() -> false
            ref.startsWith(CONTENT_PREFIX) -> contentExists(Uri.parse(ref))
            ref.startsWith(FILE_PREFIX) -> Uri.parse(ref).path?.let { File(it).exists() } ?: false
            else -> File(ref).exists()
        }
    }

    override suspend fun createThumbnail(ref: String, mediaType: MediaType, jobId: Long): String? =
        withContext(io) { thumbnails.create(ref, mediaType, jobId) }

    override fun openFolderIntents(folderRef: String): List<Intent> {
        val intents = mutableListOf<Intent>()
        if (folderRef.startsWith(CONTENT_PREFIX)) {
            intents += Intent(Intent.ACTION_VIEW)
                .setDataAndType(Uri.parse(folderRef), DocumentsContract.Document.MIME_TYPE_DIR)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } else {
            val documentId = StoragePaths.primaryDocumentId(folderRef, storageRoot())
            if (documentId != null) {
                val uri = DocumentsContract.buildDocumentUri(StoragePaths.EXTERNAL_STORAGE_AUTHORITY, documentId)
                // No grant flag: the URI belongs to the system provider and this app holds no grant to pass on.
                intents += Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, DocumentsContract.Document.MIME_TYPE_DIR)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        intents += Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return intents
    }

    override fun openFileIntent(ref: String, mediaType: MediaType): Intent {
        val flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION
        if (ref.startsWith(CONTENT_PREFIX)) {
            val uri = Uri.parse(ref)
            val type = try {
                context.contentResolver.getType(uri)
            } catch (_: RuntimeException) {
                null
            } ?: StoragePaths.viewMimeFallback(mediaType)
            return Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(flags)
        }
        val file = if (ref.startsWith(FILE_PREFIX)) File(Uri.parse(ref).path.orEmpty()) else File(ref)
        val type = mimeTypeFor(file.name) ?: StoragePaths.viewMimeFallback(mediaType)
        val uri = try {
            FileProvider.getUriForFile(context, "${context.packageName}$FILE_PROVIDER_SUFFIX", file)
        } catch (_: IllegalArgumentException) {
            null
        }
        // A path outside the provider's roots cannot be shared. The intent then carries no
        // data, so launching it fails with the ordinary ActivityNotFoundException.
        return if (uri != null) {
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(flags)
        } else {
            Intent(Intent.ACTION_VIEW).setType(type).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    override fun resolvePickedFolder(treeUri: Uri): FolderChoice {
        val documentId = try {
            DocumentsContract.getTreeDocumentId(treeUri)
        } catch (_: RuntimeException) {
            null
        }
        val parsed = documentId?.let(StoragePaths::parseTreeDocumentId)
        if (parsed == null ||
            treeUri.authority != StoragePaths.EXTERNAL_STORAGE_AUTHORITY ||
            parsed.volume != StoragePaths.PRIMARY_VOLUME ||
            !StoragePaths.isSafeRelativePath(parsed.path)
        ) {
            return FolderChoice.NotOnInternalStorage(
                StoragePaths.rejectedFolderName(
                    authority = treeUri.authority,
                    documentId = documentId ?: treeUri.lastPathSegment,
                    sdCardLabel = context.getString(R.string.storage_label_sd_card),
                    otherLabel = context.getString(R.string.storage_label_other_folder),
                ),
            )
        }
        val root = storageRoot()
        val path = if (parsed.path.isEmpty()) root else "$root/${parsed.path}"
        return FolderChoice.Accepted(path = path, display = displayPath(path))
    }

    override val supportsCustomFolder: Boolean
        get() = StoragePaths.supportsCustomFolder(Build.VERSION.SDK_INT)

    override fun allFilesAccessIntent(): Intent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.fromParts("package", context.packageName, null),
            )
        } else {
            null
        }

    private suspend fun target(): Target {
        val custom = settings.current().customFolder?.trim()
        return when (val mode = StoragePaths.storageMode(Build.VERSION.SDK_INT, custom)) {
            StorageMode.CUSTOM -> Target(mode, File(custom.orEmpty()), displayPath(custom.orEmpty()))
            StorageMode.STAGED_MEDIA_STORE, StorageMode.LEGACY_PUBLIC -> Target(
                mode,
                publicAppDir(),
                "${context.getString(R.string.storage_label_downloads)}/${StoragePaths.APP_FOLDER}",
            )
        }
    }

    private fun accessFor(mode: StorageMode): StorageAccess = StoragePaths.requiredAccess(
        mode = mode,
        sdk = Build.VERSION.SDK_INT,
        hasWritePermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_EXTERNAL_STORAGE,
        ) == PackageManager.PERMISSION_GRANTED,
        isStorageManager = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Environment.isExternalStorageManager(),
    )

    private fun publicAppDir(): File = File(
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
        StoragePaths.APP_FOLDER,
    )

    private fun storageRoot(): String = Environment.getExternalStorageDirectory().absolutePath

    private fun displayPath(path: String): String =
        StoragePaths.displayPath(path, storageRoot(), context.getString(R.string.storage_label_internal))

    /** External app storage first: it shares a volume with Downloads and is not counted against the app. */
    private fun stagingRoots(): List<File> = listOfNotNull(
        try {
            context.getExternalFilesDir(STAGING_DIR)
        } catch (_: RuntimeException) {
            null
        },
        File(context.filesDir, STAGING_DIR),
    )

    private fun createStagingDir(jobId: Long): File {
        for (root in stagingRoots()) {
            val dir = File(root, jobId.toString())
            if ((dir.isDirectory || dir.mkdirs() || dir.isDirectory) && dir.canWrite()) return dir
        }
        throw FolderUnavailableException(context.getString(R.string.storage_error_staging))
    }

    private fun privateRoot(): File = File(context.noBackupFilesDir, PRIVATE_DIR)

    private fun createPrivateDir(jobId: Long): File {
        val dir = File(privateRoot(), jobId.toString())
        if (dir.isDirectory || dir.mkdirs() || dir.isDirectory) return dir
        throw FolderUnavailableException(context.getString(R.string.storage_error_staging))
    }

    private fun ensureWritableDir(dir: File) {
        val created = try {
            dir.isDirectory || dir.mkdirs() || dir.isDirectory
        } catch (_: SecurityException) {
            false
        }
        if (!created) {
            throw FolderUnavailableException(context.getString(R.string.storage_error_create_folder, dir.absolutePath))
        }
        // canWrite() is not trusted on shared storage; a real write is the only reliable answer.
        try {
            File.createTempFile(PROBE_PREFIX, PROBE_SUFFIX, dir).delete()
        } catch (_: IOException) {
            throw FolderUnavailableException(context.getString(R.string.storage_error_not_writable, dir.absolutePath))
        } catch (_: SecurityException) {
            throw FolderUnavailableException(context.getString(R.string.storage_error_not_writable, dir.absolutePath))
        }
    }

    private fun contentExists(uri: Uri): Boolean = try {
        context.contentResolver.query(uri, arrayOf(android.provider.BaseColumns._ID), null, null, null)
            ?.use { it.count > 0 } ?: false
    } catch (_: RuntimeException) {
        false
    }

    /** Extension table first; Android's own table for the rest so MediaStore agrees with the type. */
    private fun mimeTypeFor(fileName: String): String? =
        StoragePaths.mimeTypeFor(fileName)
            ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(StoragePaths.extensionOf(fileName))

    private fun existingAncestor(dir: File): File {
        var current: File? = dir
        while (current != null && !current.exists()) current = current.parentFile
        return current ?: Environment.getExternalStorageDirectory()
    }

    private fun availableBytes(dir: File?): Long? = try {
        dir?.let { StatFs(it.absolutePath).availableBytes }
    } catch (_: RuntimeException) {
        null
    }

    private fun canonicalOrNull(file: File): File? = try {
        file.canonicalFile
    } catch (_: IOException) {
        null
    }

    private companion object {
        const val STAGING_DIR = "staging"
        const val PRIVATE_DIR = "jobs"
        const val FILE_PROVIDER_SUFFIX = ".files"
        const val CONTENT_PREFIX = "content://"
        const val FILE_PREFIX = "file://"
        const val PROBE_PREFIX = ".instaloader-"
        const val PROBE_SUFFIX = ".tmp"
    }
}
