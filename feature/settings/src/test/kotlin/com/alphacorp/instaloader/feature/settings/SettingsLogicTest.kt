package com.alphacorp.instaloader.feature.settings

import com.alphacorp.instaloader.core.model.DownloadOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsLogicTest {

    @Test
    fun `presets are valid and recognised`() {
        FileNamePreset.entries.forEach {
            assertNull(checkFileTemplate(it.template))
            assertEquals(it, fileNamePreset(it.template))
        }
        assertNull(fileNamePreset("{shortcode}"))
        assertNull(checkFolderTemplate(DownloadOptions.FOLDER_PER_ACCOUNT))
        assertNull(checkFolderTemplate(DownloadOptions.FOLDER_SINGLE))
    }

    @Test
    fun `broken file names are explained`() {
        assertEquals(TemplateProblem.UnknownField("likes"), checkFileTemplate("{date_utc}_{likes}"))
        assertEquals(TemplateProblem.NotUnique, checkFileTemplate("{owner_username}"))
        assertEquals(TemplateProblem.BadCharacters, checkFileTemplate("{date_utc}:x"))
        assertEquals(TemplateProblem.BadCharacters, checkFileTemplate("a/{date_utc}"))
        assertEquals(TemplateProblem.BadCharacters, checkFileTemplate("{date_utc}{"))
    }

    @Test
    fun `folders may nest but not climb out`() {
        assertNull(checkFolderTemplate("insta/{target}"))
        assertEquals(TemplateProblem.BadCharacters, checkFolderTemplate("../{target}"))
        assertEquals(TemplateProblem.UnknownField("date_utc"), checkFolderTemplate("{date_utc}"))
    }

    @Test
    fun `example shows the final name`() {
        assertEquals("natgeo_2026-12-27_10-32-05_UTC.jpg", fileExample(DownloadOptions.FILE_ACCOUNT_DATE))
    }
}
