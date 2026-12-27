package com.alphacorp.instaloader.core.data

import android.content.Context
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject

/** Tells whether a saved file is still there, so deleted files are downloaded again. */
fun interface FileExistenceChecker {
    /** [ref] is an absolute path, a `file://` URI or a `content://` URI string. */
    fun exists(ref: String): Boolean
}

class DefaultFileExistenceChecker @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : FileExistenceChecker {

    override fun exists(ref: String): Boolean = when {
        ref.isBlank() -> false
        ref.startsWith(CONTENT_PREFIX) -> contentExists(Uri.parse(ref))
        ref.startsWith(FILE_PREFIX) -> Uri.parse(ref).path?.let { File(it).exists() } ?: false
        else -> File(ref).exists()
    }

    // A row that cannot be read (deleted, or permission to it lost) counts as missing: the worst
    // outcome is that the item is downloaded again.
    private fun contentExists(uri: Uri): Boolean = try {
        context.contentResolver.query(uri, null, null, null, null)?.use { it.count > 0 } ?: false
    } catch (_: SecurityException) {
        false
    } catch (_: IllegalArgumentException) {
        false
    } catch (_: UnsupportedOperationException) {
        false
    } catch (_: IllegalStateException) {
        false
    }

    private companion object {
        const val CONTENT_PREFIX = "content://"
        const val FILE_PREFIX = "file://"
    }
}
