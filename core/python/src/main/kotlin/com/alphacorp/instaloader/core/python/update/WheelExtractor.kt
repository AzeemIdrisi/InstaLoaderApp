package com.alphacorp.instaloader.core.python.update

import java.io.File
import java.io.IOException
import java.util.zip.ZipException
import java.util.zip.ZipFile

/** The archive tried to write outside its folder, or is far larger than an engine can be. */
internal class UnsafeArchiveException(message: String) : IOException(message)

/** Unpacks a wheel (a zip file) into a directory. */
internal object WheelExtractor {

    const val MAX_UNPACKED_BYTES = 256L * 1024 * 1024
    const val MAX_ENTRIES = 50_000

    /**
     * Unpacks [archive] into [destination], which is created if missing.
     *
     * @throws UnsafeArchiveException when an entry would land outside [destination] or the limits
     * are exceeded
     * @throws IOException when the archive cannot be read or a file cannot be written
     */
    fun extract(
        archive: File,
        destination: File,
        maxUnpackedBytes: Long = MAX_UNPACKED_BYTES,
        maxEntries: Int = MAX_ENTRIES,
    ) {
        if (!destination.isDirectory && !destination.mkdirs()) {
            throw IOException("Cannot create ${destination.path}")
        }
        val zip = try {
            ZipFile(archive)
        } catch (error: ZipException) {
            throw IOException("Not a wheel file: ${error.message}", error)
        }
        zip.use {
            if (zip.size() > maxEntries) throw UnsafeArchiveException("Too many files in archive")
            var remaining = maxUnpackedBytes
            val buffer = ByteArray(64 * 1024)
            for (entry in zip.entries()) {
                val target = resolveEntry(destination, entry.name)
                if (entry.isDirectory) {
                    if (!target.isDirectory && !target.mkdirs()) throw IOException("Cannot create ${target.path}")
                    continue
                }
                val parent = target.parentFile
                if (parent != null && !parent.isDirectory && !parent.mkdirs()) {
                    throw IOException("Cannot create ${parent.path}")
                }
                zip.getInputStream(entry).use { input ->
                    target.outputStream().use { output ->
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            remaining -= read
                            // Counted while copying: the size in the zip header can lie.
                            if (remaining < 0) throw UnsafeArchiveException("Archive unpacks to too much data")
                            output.write(buffer, 0, read)
                        }
                    }
                }
            }
        }
    }

    /**
     * The file an entry called [name] unpacks to, guaranteed to be inside [destination].
     *
     * @throws UnsafeArchiveException for absolute paths, `..` segments and anything else that
     * resolves outside [destination]
     */
    fun resolveEntry(destination: File, name: String): File {
        if (name.isEmpty() || name.startsWith("/") || name.contains('\\') || name.contains('\u0000') ||
            (name.length > 1 && name[1] == ':')
        ) {
            throw UnsafeArchiveException("Unsafe path in archive: $name")
        }
        val segments = name.split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty() || segments.any { it == ".." || it == "." }) {
            throw UnsafeArchiveException("Unsafe path in archive: $name")
        }
        val root = destination.canonicalFile
        val target = File(root, segments.joinToString(File.separator)).canonicalFile
        if (!target.path.startsWith(root.path + File.separator)) {
            throw UnsafeArchiveException("Unsafe path in archive: $name")
        }
        return target
    }
}
