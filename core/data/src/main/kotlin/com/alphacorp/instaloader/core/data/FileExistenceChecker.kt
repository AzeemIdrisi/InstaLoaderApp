package com.alphacorp.instaloader.core.data

import android.content.Context
import android.provider.BaseColumns
import androidx.core.net.toUri
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject

/** Tells which saved files are still there, so deleted files are downloaded again. */
fun interface FileExistenceChecker {
    /** The members of [refs] that exist. Each is an absolute path, a `file://` or a `content://` URI. */
    fun existing(refs: Collection<String>): Set<String>
}

class DefaultFileExistenceChecker @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : FileExistenceChecker {

    override fun existing(refs: Collection<String>): Set<String> {
        val (uris, paths) = refs.filter { it.isNotBlank() }.partition { it.startsWith(CONTENT_PREFIX) }
        val found = paths.filterTo(HashSet()) { ref ->
            val path = if (ref.startsWith(FILE_PREFIX)) ref.toUri().path else ref
            path != null && File(path).exists()
        }
        // One question per folder of the media store instead of one per file: a large profile has
        // thousands.
        uris.groupBy { it.substringBeforeLast('/') }.forEach { (collection, members) ->
            members.chunked(IDS_PER_QUERY).forEach { chunk -> found += existingRows(collection, chunk) }
        }
        return found
    }

    private fun existingRows(collection: String, refs: List<String>): List<String> {
        val byId = refs.mapNotNull { ref -> ref.substringAfterLast('/').toLongOrNull()?.let { it to ref } }.toMap()
        if (byId.isEmpty()) return emptyList()
        // A row that cannot be read (deleted, or permission to it lost) counts as missing: the worst
        // outcome is that the item is downloaded again.
        return try {
            context.contentResolver.query(
                collection.toUri(),
                arrayOf(BaseColumns._ID),
                // Numbers only, so they can be part of the text.
                "${BaseColumns._ID} IN (${byId.keys.joinToString(",")})",
                null,
                null,
            )?.use { cursor ->
                buildList { while (cursor.moveToNext()) byId[cursor.getLong(0)]?.let(::add) }
            }.orEmpty()
        } catch (_: RuntimeException) {
            emptyList()
        }
    }

    private companion object {
        const val CONTENT_PREFIX = "content://"
        const val FILE_PREFIX = "file://"
        const val IDS_PER_QUERY = 500
    }
}
