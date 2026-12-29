package com.alphacorp.instaloader.core.storage

import com.alphacorp.instaloader.core.model.MediaType
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class StoragePathsTest {

    private val root = "/storage/emulated/0"

    @Test
    fun `default folder is staged from Android 10`() {
        assertEquals(StorageMode.STAGED_MEDIA_STORE, StoragePaths.storageMode(29, null))
        assertEquals(StorageMode.STAGED_MEDIA_STORE, StoragePaths.storageMode(35, "  "))
        assertEquals(StorageMode.LEGACY_PUBLIC, StoragePaths.storageMode(28, null))
        assertEquals(StorageMode.LEGACY_PUBLIC, StoragePaths.storageMode(24, ""))
    }

    @Test
    fun `custom folder is ignored on Android 10 only`() {
        val custom = "$root/DCIM/Insta"
        assertEquals(StorageMode.STAGED_MEDIA_STORE, StoragePaths.storageMode(29, custom))
        assertEquals(StorageMode.CUSTOM, StoragePaths.storageMode(28, custom))
        assertEquals(StorageMode.CUSTOM, StoragePaths.storageMode(30, custom))
        assertEquals(StorageMode.CUSTOM, StoragePaths.storageMode(35, custom))
    }

    @Test
    fun `staged default folder never needs a permission`() {
        assertEquals(
            StorageAccess.READY,
            StoragePaths.requiredAccess(StorageMode.STAGED_MEDIA_STORE, 35, hasWritePermission = false, isStorageManager = false),
        )
    }

    @Test
    fun `legacy default folder needs the write permission`() {
        assertEquals(
            StorageAccess.NEEDS_WRITE_PERMISSION,
            StoragePaths.requiredAccess(StorageMode.LEGACY_PUBLIC, 28, hasWritePermission = false, isStorageManager = false),
        )
        assertEquals(
            StorageAccess.READY,
            StoragePaths.requiredAccess(StorageMode.LEGACY_PUBLIC, 28, hasWritePermission = true, isStorageManager = false),
        )
    }

    @Test
    fun `custom folder needs all files access from Android 11 and write permission below`() {
        assertEquals(
            StorageAccess.NEEDS_ALL_FILES_ACCESS,
            StoragePaths.requiredAccess(StorageMode.CUSTOM, 30, hasWritePermission = true, isStorageManager = false),
        )
        assertEquals(
            StorageAccess.READY,
            StoragePaths.requiredAccess(StorageMode.CUSTOM, 35, hasWritePermission = false, isStorageManager = true),
        )
        assertEquals(
            StorageAccess.NEEDS_WRITE_PERMISSION,
            StoragePaths.requiredAccess(StorageMode.CUSTOM, 26, hasWritePermission = false, isStorageManager = false),
        )
        assertEquals(
            StorageAccess.READY,
            StoragePaths.requiredAccess(StorageMode.CUSTOM, 26, hasWritePermission = true, isStorageManager = false),
        )
    }

    @Test
    fun `relative dir of a file directly in the work dir is empty`() {
        assertEquals("", StoragePaths.relativeDir(File("/data/staging/7"), File("/data/staging/7/a.jpg")))
        assertEquals("", StoragePaths.relativeDir(File("/data/staging/7/"), File("/data/staging/7/./a.jpg")))
    }

    @Test
    fun `relative dir keeps nested folders`() {
        assertEquals("natgeo", StoragePaths.relativeDir(File("/data/staging/7"), File("/data/staging/7/natgeo/a.jpg")))
        assertEquals(
            "natgeo/stories",
            StoragePaths.relativeDir(File("/data/staging/7"), File("/data/staging/7/natgeo/stories/b.mp4")),
        )
    }

    @Test
    fun `relative dir rejects files outside the work dir`() {
        assertThrows(IllegalArgumentException::class.java) {
            StoragePaths.relativeDir(File("/data/staging/7"), File("/data/staging/70/a.jpg"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            StoragePaths.relativeDir(File("/data/staging/7"), File("/data/staging/7/../8/a.jpg"))
        }
    }

    @Test
    fun `media store relative path always ends with a slash`() {
        assertEquals("Download/InstaLoaderApp/", StoragePaths.mediaStoreRelativePath(""))
        assertEquals("Download/InstaLoaderApp/natgeo/", StoragePaths.mediaStoreRelativePath("natgeo"))
        assertEquals("Download/InstaLoaderApp/natgeo/stories/", StoragePaths.mediaStoreRelativePath("/natgeo/stories/"))
    }

    @Test
    fun `display folder joins root and relative dir`() {
        assertEquals("Downloads/InstaLoaderApp", StoragePaths.joinDisplay("Downloads/InstaLoaderApp", ""))
        assertEquals("Downloads/InstaLoaderApp/natgeo", StoragePaths.joinDisplay("Downloads/InstaLoaderApp", "natgeo"))
        assertEquals("Internal storage/DCIM/a/b", StoragePaths.joinDisplay("Internal storage/DCIM/", "a/b"))
    }

    @Test
    fun `mime type comes from the extension`() {
        assertEquals("image/jpeg", StoragePaths.mimeTypeFor("2024-01-01_UTC.jpg"))
        assertEquals("image/jpeg", StoragePaths.mimeTypeFor("PHOTO.JPEG"))
        assertEquals("image/png", StoragePaths.mimeTypeFor("a.png"))
        assertEquals("image/webp", StoragePaths.mimeTypeFor("a.webp"))
        assertEquals("image/heic", StoragePaths.mimeTypeFor("a.heic"))
        assertEquals("video/mp4", StoragePaths.mimeTypeFor("reel.mp4"))
        assertEquals("video/quicktime", StoragePaths.mimeTypeFor("clip.mov"))
        assertEquals("video/webm", StoragePaths.mimeTypeFor("clip.webm"))
        assertEquals("application/json", StoragePaths.mimeTypeFor("post.json"))
        assertEquals("text/plain", StoragePaths.mimeTypeFor("caption.txt"))
    }

    @Test
    fun `unknown or missing extensions have no mime type`() {
        assertNull(StoragePaths.mimeTypeFor("post.json.xz"))
        assertNull(StoragePaths.mimeTypeFor("README"))
        assertNull(StoragePaths.mimeTypeFor("folder.v2/README"))
        assertEquals("xz", StoragePaths.extensionOf("post.json.XZ"))
        assertEquals("", StoragePaths.extensionOf("README"))
    }

    @Test
    fun `view fallback follows the media type`() {
        assertEquals("image/*", StoragePaths.viewMimeFallback(MediaType.PHOTO))
        assertEquals("video/*", StoragePaths.viewMimeFallback(MediaType.VIDEO))
        assertEquals("*/*", StoragePaths.viewMimeFallback(MediaType.OTHER))
    }

    @Test
    fun `tree document id splits into volume and path`() {
        assertEquals(TreeDocument("primary", "DCIM/Insta"), StoragePaths.parseTreeDocumentId("primary:DCIM/Insta"))
        assertEquals(TreeDocument("primary", ""), StoragePaths.parseTreeDocumentId("primary:"))
        assertEquals(TreeDocument("1A2B-3C4D", "Pictures"), StoragePaths.parseTreeDocumentId("1A2B-3C4D:Pictures/"))
        assertEquals(TreeDocument("primary", "a:b/c"), StoragePaths.parseTreeDocumentId("primary:a:b//c"))
    }

    @Test
    fun `tree document id without a volume is rejected`() {
        assertNull(StoragePaths.parseTreeDocumentId("DCIM/Insta"))
        assertNull(StoragePaths.parseTreeDocumentId(":DCIM"))
        assertNull(StoragePaths.parseTreeDocumentId(""))
    }

    @Test
    fun `paths that climb out are not safe`() {
        assertTrue(StoragePaths.isSafeRelativePath("DCIM/Insta"))
        assertTrue(StoragePaths.isSafeRelativePath(""))
        assertTrue(StoragePaths.isSafeRelativePath("my..folder/x"))
        assertFalse(StoragePaths.isSafeRelativePath("DCIM/../../data"))
        assertFalse(StoragePaths.isSafeRelativePath(".."))
    }

    @Test
    fun `primary document id is built only for paths on primary storage`() {
        assertEquals(
            "primary:Download/InstaLoaderApp/natgeo",
            StoragePaths.primaryDocumentId("$root/Download/InstaLoaderApp/natgeo", root),
        )
        assertEquals("primary:", StoragePaths.primaryDocumentId("$root/", root))
        assertNull(StoragePaths.primaryDocumentId("/storage/1A2B-3C4D/DCIM", root))
        assertNull(StoragePaths.primaryDocumentId("/storage/emulated/00/DCIM", root))
    }

    @Test
    fun `display path names internal storage`() {
        assertEquals("Internal storage/DCIM/Insta", StoragePaths.displayPath("$root/DCIM/Insta", root, "Internal storage"))
        assertEquals("Internal storage/DCIM/Insta", StoragePaths.displayPath("$root/DCIM/Insta/", "$root/", "Internal storage"))
        assertEquals("Internal storage", StoragePaths.displayPath(root, root, "Internal storage"))
        assertEquals("/storage/1A2B-3C4D/DCIM", StoragePaths.displayPath("/storage/1A2B-3C4D/DCIM", root, "Internal storage"))
    }

    @Test
    fun `rejected folder gets a readable name`() {
        val authority = StoragePaths.EXTERNAL_STORAGE_AUTHORITY
        assertEquals("SD card/DCIM/Insta", StoragePaths.rejectedFolderName(authority, "1A2B-3C4D:DCIM/Insta", "SD card", "This folder"))
        assertEquals("SD card", StoragePaths.rejectedFolderName(authority, "1A2B-3C4D:", "SD card", "This folder"))
        assertEquals(
            "Holiday",
            StoragePaths.rejectedFolderName("com.google.android.apps.docs.storage", "acc=1;doc=x:Photos/Holiday", "SD card", "This folder"),
        )
        assertEquals("This folder", StoragePaths.rejectedFolderName("com.example.cloud", null, "SD card", "This folder"))
        assertEquals("msf-42", StoragePaths.rejectedFolderName("com.example.cloud", "msf-42", "SD card", "This folder"))
    }

    @Test
    fun `sample size keeps the long edge at or above the target`() {
        assertEquals(1, StoragePaths.sampleSize(200, 100))
        assertEquals(1, StoragePaths.sampleSize(511, 300))
        assertEquals(2, StoragePaths.sampleSize(512, 300))
        assertEquals(4, StoragePaths.sampleSize(1080, 1350))
        assertEquals(8, StoragePaths.sampleSize(4000, 3000))
    }

    @Test
    fun `scaled size caps the long edge and keeps the shape`() {
        assertEquals(256 to 128, StoragePaths.scaledSize(1024, 512))
        assertEquals(205 to 256, StoragePaths.scaledSize(1080, 1350))
        assertEquals(100 to 80, StoragePaths.scaledSize(100, 80))
        assertEquals(256 to 1, StoragePaths.scaledSize(5000, 3))
    }

    @Test
    fun `no space is recognised from the message`() {
        assertTrue(StoragePaths.isNoSpaceMessage("write failed: ENOSPC (No space left on device)"))
        assertTrue(StoragePaths.isNoSpaceMessage("No space left on device"))
        assertFalse(StoragePaths.isNoSpaceMessage("EACCES (Permission denied)"))
        assertFalse(StoragePaths.isNoSpaceMessage(null))
    }

    @Test
    fun `stray cookie folders are removed and nothing else is touched`() {
        val root = java.nio.file.Files.createTempDirectory("storage").toFile()
        try {
            val stray = File(root, ".tmp/ytdlp-12").apply { mkdirs() }
            File(stray, "cookies.txt").writeText("sessionid")
            val foreign = File(root, ".tmp/other/keep.txt").apply { parentFile!!.mkdirs(); writeText("x") }
            val photo = File(root, "natgeo/a.jpg").apply { parentFile!!.mkdirs(); writeText("x") }

            StoragePaths.deleteStrayCookieDirs(root)

            assertFalse(stray.exists())
            assertTrue(foreign.exists())
            assertTrue(photo.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    private fun inFolders(test: (staging: File, folder: File) -> Unit) {
        val root = java.nio.file.Files.createTempDirectory("move").toFile()
        try {
            test(File(root, "staging").apply { mkdirs() }, File(root, "out/natgeo"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `a file moves into a folder that did not exist`() = inFolders { staging, folder ->
        val file = File(staging, "a.jpg").apply { writeText("new") }

        val target = StoragePaths.moveInto(file, folder, { false }, {})

        assertEquals("new", target.readText())
        assertEquals(File(folder, "a.jpg"), target)
        assertFalse(file.exists())
        assertEquals(listOf("a.jpg"), folder.list()!!.toList())
    }

    @Test
    fun `only an older copy of the same item is replaced`() = inFolders { staging, folder ->
        folder.mkdirs()
        val existing = File(folder, "a.jpg").apply { writeText("someone else's") }

        val second = StoragePaths.moveInto(File(staging, "a.jpg").apply { writeText("new") }, folder, { false }, {})
        assertEquals("a (1).jpg", second.name)
        assertEquals("someone else's", existing.readText())

        val again = StoragePaths.moveInto(File(staging, "a.jpg").apply { writeText("newer") }, folder, { it == existing }, {})
        assertEquals(existing, again)
        assertEquals("newer", existing.readText())
    }
}
