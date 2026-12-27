package com.alphacorp.instaloader.core.python.update

import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EngineOverlayStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val enginesDir by lazy { File(folder.root, "engines") }
    private val store by lazy { EngineOverlayStore(enginesDir) }

    private fun zip(vararg entries: Pair<String, String>): File {
        val file = folder.newFile()
        ZipOutputStream(file.outputStream()).use { output ->
            for ((name, content) in entries) {
                output.putNextEntry(ZipEntry(name))
                output.write(content.toByteArray())
                output.closeEntry()
            }
        }
        return file
    }

    private fun install(version: String) =
        store.install("yt_dlp", version, zip("yt_dlp/__init__.py" to "v = '$version'"), "00", now = 1)

    @Test
    fun `entries that leave the folder are refused`() {
        val destination = folder.newFolder("wheel")
        for (name in listOf("../evil.py", "a/../../evil.py", "/etc/evil", "a\\..\\evil", "C:/evil", "..", "")) {
            assertThrows(name, UnsafeArchiveException::class.java) { WheelExtractor.resolveEntry(destination, name) }
        }
        assertEquals(
            File(destination.canonicalFile, "yt_dlp/a..b.py"),
            WheelExtractor.resolveEntry(destination, "yt_dlp/a..b.py"),
        )
        assertThrows(UnsafeArchiveException::class.java) {
            WheelExtractor.extract(zip("ok.py" to "", "../evil.py" to "x"), destination)
        }
        assertFalse(File(destination.parentFile, "evil.py").exists())
    }

    @Test
    fun `archives that unpack to too much are refused`() {
        assertThrows(UnsafeArchiveException::class.java) {
            WheelExtractor.extract(zip("a.py" to "x".repeat(100)), folder.newFolder("big"), maxUnpackedBytes = 50)
        }
    }

    @Test
    fun `installing switches the active version and pruning removes the old one`() {
        install("1.0")
        install("2.0")
        assertEquals("2.0", store.activeVersion("yt_dlp"))
        assertTrue(File(enginesDir, "yt_dlp/1.0").isDirectory)

        store.prune()
        assertFalse(File(enginesDir, "yt_dlp/1.0").exists())
        assertEquals("2.0", store.activeVersion("yt_dlp"))
    }

    @Test
    fun `a wheel of something else leaves the active version alone`() {
        install("1.0")
        assertThrows(IOException::class.java) {
            store.install("yt_dlp", "2.0", zip("other/__init__.py" to ""), "00", now = 1)
        }
        assertEquals("1.0", store.activeVersion("yt_dlp"))
        assertFalse(File(enginesDir, "yt_dlp/2.0").exists())
    }

    @Test
    fun `a bad version is not active until another is installed`() {
        install("1.0")
        File(enginesDir, "yt_dlp/BAD").writeText("1.0")
        assertNull(store.activeVersion("yt_dlp"))
        assertEquals("1.0", store.badVersion("yt_dlp"))

        install("1.1")
        assertEquals("1.1", store.activeVersion("yt_dlp"))
        assertNull(store.badVersion("yt_dlp"))
    }

    @Test
    fun `reset keeps the files Python is using until the next start`() {
        install("1.0")
        assertTrue(store.reset(inUse = setOf("yt_dlp")))
        assertNull(store.activeVersion("yt_dlp"))
        assertTrue(File(enginesDir, "yt_dlp/1.0/yt_dlp/__init__.py").isFile)

        store.prune()
        assertFalse(enginesDir.exists())
    }

    @Test
    fun `version names cannot be paths`() {
        for (name in listOf("..", "../1", "a/b", "", "current", "BAD", ".tmp")) {
            assertFalse(name, EngineOverlayStore.isSafeVersionName(name))
        }
        assertTrue(EngineOverlayStore.isSafeVersionName("2026.12.12.post1"))
    }
}
