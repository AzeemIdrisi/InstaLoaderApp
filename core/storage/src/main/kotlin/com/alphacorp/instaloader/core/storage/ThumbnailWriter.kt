package com.alphacorp.instaloader.core.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import com.alphacorp.instaloader.core.model.MediaType
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream

/** Writes the small per-job JPEG shown in list rows. Blocking; call from an IO thread. */
internal class ThumbnailWriter(private val context: Context) {

    private sealed interface Source {
        data class Content(val uri: Uri) : Source
        data class Path(val file: File) : Source
    }

    /** Returns the thumbnail path, or null when [ref] cannot be decoded. */
    fun create(ref: String, mediaType: MediaType, jobId: Long): String? = try {
        val source = sourceOf(ref)
        val bitmap = when (mediaType) {
            MediaType.PHOTO -> decodePhoto(source)
            MediaType.VIDEO -> decodeVideo(source)
            MediaType.OTHER -> null
        }
        bitmap?.let { write(it, jobId) }
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }

    private fun sourceOf(ref: String): Source {
        if (ref.startsWith("content://")) return Source.Content(Uri.parse(ref))
        if (ref.startsWith("file://")) {
            return Source.Path(File(requireNotNull(Uri.parse(ref).path) { "file URI without a path" }))
        }
        return Source.Path(File(ref))
    }

    private fun open(source: Source): InputStream? = when (source) {
        is Source.Content -> context.contentResolver.openInputStream(source.uri)
        is Source.Path -> FileInputStream(source.file)
    }

    private fun decodePhoto(source: Source): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open(source)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val options = BitmapFactory.Options().apply {
            inSampleSize = StoragePaths.sampleSize(bounds.outWidth, bounds.outHeight)
        }
        val decoded = open(source)?.use { BitmapFactory.decodeStream(it, null, options) } ?: return null
        return fit(decoded, exifRotation(source))
    }

    private fun exifRotation(source: Source): Int = try {
        open(source)?.use { stream ->
            when (ExifInterface(stream).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        } ?: 0
    } catch (_: Exception) {
        // Not a JPEG or no EXIF block: leave the picture as decoded.
        0
    }

    private fun decodeVideo(source: Source): Bitmap? {
        val retriever = MediaMetadataRetriever()
        try {
            when (source) {
                is Source.Content -> retriever.setDataSource(context, source.uri)
                is Source.Path -> retriever.setDataSource(source.file.absolutePath)
            }
            val edge = StoragePaths.THUMB_MAX_EDGE
            // A negative time lets the decoder pick a representative frame rather than a black first one.
            val frame = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(-1L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, edge, edge)
            } else {
                retriever.getFrameAtTime(-1L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            }
            return frame?.let { fit(it, 0) }
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
                // Nothing to recover: the frame, if any, is already in memory.
            }
        }
    }

    private fun fit(bitmap: Bitmap, rotation: Int): Bitmap {
        val (width, height) = StoragePaths.scaledSize(bitmap.width, bitmap.height)
        if (width == bitmap.width && height == bitmap.height && rotation == 0) return bitmap
        val matrix = Matrix().apply {
            postScale(width.toFloat() / bitmap.width, height.toFloat() / bitmap.height)
            if (rotation != 0) postRotate(rotation.toFloat())
        }
        val result = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (result !== bitmap) bitmap.recycle()
        return result
    }

    private fun write(bitmap: Bitmap, jobId: Long): String? {
        val dir = File(context.filesDir, THUMBS_DIR)
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) return null
        val target = File(dir, "$jobId.jpg")
        val temp = File(dir, "$jobId.jpg.tmp")
        try {
            val written = FileOutputStream(temp).use { bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
            if (!written) return null
            // Written beside the target and renamed so a reader never sees half a file.
            if (!temp.renameTo(target)) return null
            return target.absolutePath
        } finally {
            bitmap.recycle()
            if (temp.exists()) temp.delete()
        }
    }

    private companion object {
        const val THUMBS_DIR = "thumbs"
        const val JPEG_QUALITY = 80
    }
}
