package com.alphacorp.instaloader.core.data.session

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class V2LoginCleanupTest {
    @Test
    fun `old login files go, everything else stays`() {
        val files = Files.createTempDirectory("files").toFile()
        try {
            val login = File(files, "sessions/session-me").apply { parentFile!!.mkdirs(); writeText("cookies") }
            val settings = File(files, "datastore/settings").apply { parentFile!!.mkdirs(); writeText("x") }

            deleteV2Sessions(files)

            assertFalse(login.exists())
            assertFalse(login.parentFile!!.exists())
            assertTrue(settings.exists())
            deleteV2Sessions(files) // a second start is harmless
        } finally {
            files.deleteRecursively()
        }
    }
}
