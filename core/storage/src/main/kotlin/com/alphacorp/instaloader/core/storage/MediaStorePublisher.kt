package com.alphacorp.instaloader.core.storage

import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.system.ErrnoException
import android.system.OsConstants
import androidx.annotation.RequiresApi
import androidx.core.net.toUri
import java.io.File
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

/** Why a MediaStore insert or copy did not complete. */
internal sealed class PublishFailure(cause: Throwable?) : Exception(cause) {
    class NoSpace(cause: Throwable?) : PublishFailure(cause)
    class Unavailable(val reason: String, cause: Throwable?) : PublishFailure(cause)
}

internal data class MediaStoreEntry(
    val uri: Uri,
    val displayName: String,
    val bytes: Long,
    val replaced: Set<String>,
)

/** Copies staged files into MediaStore.Downloads under Download/InstaLoaderApp. Blocking. */
@RequiresApi(Build.VERSION_CODES.Q)
internal class MediaStorePublisher(
    private val resolver: ContentResolver,
) {
    private val collection: Uri
        get() = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    /**
     * Inserts [file] under [relativeDir] and copies its bytes. [checkCancelled] is called
     * between chunks and may throw to abandon the copy; the half-written row is removed.
     *
     * [olderCopies] with the same name and place are deleted, but only after the new file is
     * complete. Any other file of that name stays, and MediaStore numbers the new one.
     */
    fun publish(
        file: File,
        relativeDir: String,
        mimeType: String,
        olderCopies: Set<String>,
        checkCancelled: () -> Unit,
    ): MediaStoreEntry {
        val relativePath = StoragePaths.mediaStoreRelativePath(relativeDir)

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = try {
            resolver.insert(collection, values)
        } catch (e: RuntimeException) {
            throw failureFor(e)
        } ?: throw PublishFailure.Unavailable("MediaStore returned no row", null)

        try {
            val output = resolver.openOutputStream(uri, "w")
                ?: throw IOException("MediaStore returned no stream")
            var copied = 0L
            output.use { out ->
                file.inputStream().use { input ->
                    val buffer = ByteArray(COPY_BUFFER_BYTES)
                    while (true) {
                        checkCancelled()
                        val read = input.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                        copied += read
                    }
                }
            }
            val replaced = deleteOlderCopies(olderCopies, relativePath, file.name)
            finish(uri, wantedName = file.name.takeIf { replaced.isNotEmpty() })
            return MediaStoreEntry(uri, displayNameOf(uri) ?: file.name, copied, replaced)
        } catch (t: Throwable) {
            try {
                resolver.delete(uri, null, null)
            } catch (_: RuntimeException) {
                // The pending row expires on its own if it cannot be removed now.
            }
            throw when (t) {
                is CancellationException, is Error -> t
                else -> failureFor(t)
            }
        }
    }


    /** Makes the file visible. [wantedName] takes back the name of a copy that has just been deleted. */
    private fun finish(uri: Uri, wantedName: String?) {
        val visible = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        if (wantedName != null && displayNameOf(uri) != wantedName) {
            try {
                val renamed = ContentValues(visible).apply { put(MediaStore.MediaColumns.DISPLAY_NAME, wantedName) }
                if (resolver.update(uri, renamed, null, null) > 0) return
            } catch (_: RuntimeException) {
                // Something else took the name; the numbered one is fine.
            }
        }
        resolver.update(uri, visible, null, null)
    }

    private fun deleteOlderCopies(olderCopies: Set<String>, relativePath: String, displayName: String): Set<String> =
        olderCopies.filterTo(HashSet()) { ref ->
            try {
                val uri = ref.toUri()
                val samePlace = resolver.query(
                    uri,
                    arrayOf(MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.DISPLAY_NAME),
                    null, null, null,
                )?.use { it.moveToFirst() && it.getString(0) == relativePath && it.getString(1) == displayName } ?: false
                samePlace && resolver.delete(uri, null, null) > 0
            } catch (_: RuntimeException) {
                // Already gone, or not ours any more: then both copies stay.
                false
            }
        }

    private fun displayNameOf(uri: Uri): String? = try {
        resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0)?.takeIf { it.isNotBlank() } else null
        }
    } catch (_: RuntimeException) {
        null
    }

    private fun failureFor(t: Throwable): PublishFailure =
        if (isNoSpace(t)) {
            PublishFailure.NoSpace(t)
        } else {
            PublishFailure.Unavailable(t.message ?: t.javaClass.simpleName, t)
        }

    private companion object {
        const val COPY_BUFFER_BYTES = 64 * 1024
        const val MAX_CAUSE_DEPTH = 8

        fun isNoSpace(error: Throwable): Boolean {
            var current: Throwable? = error
            var depth = 0
            while (current != null && depth < MAX_CAUSE_DEPTH) {
                if (current is ErrnoException && current.errno == OsConstants.ENOSPC) return true
                if (StoragePaths.isNoSpaceMessage(current.message)) return true
                current = current.cause
                depth++
            }
            return false
        }
    }
}
