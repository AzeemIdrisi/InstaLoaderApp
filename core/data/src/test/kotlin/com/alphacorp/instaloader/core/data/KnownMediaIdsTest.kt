package com.alphacorp.instaloader.core.data

import com.alphacorp.instaloader.core.data.db.SavedRef
import com.alphacorp.instaloader.core.model.DownloadTarget
import com.alphacorp.instaloader.core.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KnownMediaIdsTest {

    private fun checker(vararg existing: String) = FileExistenceChecker { it in existing }

    @Test
    fun idWithAnExistingMediaFileIsKnown() {
        val refs = listOf(
            SavedRef("a", MediaType.PHOTO, "/a1.jpg"),
            SavedRef("a", MediaType.PHOTO, "/a2.jpg"),
            SavedRef("b", MediaType.VIDEO, "/b.mp4"),
        )

        assertEquals(setOf("a"), stillSavedMediaIds(refs, checker("/a2.jpg")))
    }

    @Test
    fun captionFileAloneDoesNotKeepAnIdKnown() {
        val refs = listOf(
            SavedRef("a", MediaType.PHOTO, "/a.jpg"),
            SavedRef("a", MediaType.OTHER, "/a.txt"),
        )

        assertEquals(emptySet<String>(), stillSavedMediaIds(refs, checker("/a.txt")))
    }

    @Test
    fun idWithOnlyOtherFilesIsKnownWhileOneExists() {
        val refs = listOf(SavedRef("a", MediaType.OTHER, "/a.json"), SavedRef("b", MediaType.OTHER, "/b.json"))

        assertEquals(setOf("a"), stillSavedMediaIds(refs, checker("/a.json")))
    }

    @Test
    fun nothingSavedMeansNothingKnown() {
        assertEquals(emptySet<String>(), stillSavedMediaIds(emptyList(), checker()))
    }

    @Test
    fun ownerComesFromTheTargetWhenItNamesOne() {
        assertEquals("natgeo", ownerOf(DownloadTarget.Profile("natgeo")))
        assertEquals("natgeo", ownerOf(DownloadTarget.Story("natgeo")))
        assertEquals("nasa", ownerOf(DownloadTarget.Reel("DAbc98765", owner = "nasa")))
        assertNull(ownerOf(DownloadTarget.Post("CxYz123_-a")))
        assertNull(ownerOf(DownloadTarget.Hashtag("sunset")))
        assertNull(ownerOf(DownloadTarget.Link("https://instagr.am/x")))
    }
}
