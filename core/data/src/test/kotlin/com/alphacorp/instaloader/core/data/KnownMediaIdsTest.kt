package com.alphacorp.instaloader.core.data

import com.alphacorp.instaloader.core.data.db.SavedRef
import com.alphacorp.instaloader.core.model.DownloadTarget
import com.alphacorp.instaloader.core.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KnownMediaIdsTest {

    private fun checker(vararg existing: String) = FileExistenceChecker { refs -> refs.filterTo(HashSet()) { it in existing } }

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
    fun filesThatAreNotMediaNeverMakeAnIdKnown() {
        val refs = listOf(
            // As recorded before captions had ids of their own.
            SavedRef("a", MediaType.OTHER, "/a.txt"),
            SavedRef("b#caption", MediaType.OTHER, "/b.txt"),
            SavedRef("c#cover", MediaType.PHOTO, "/c.jpg"),
        )

        assertEquals(emptySet<String>(), stillSavedMediaIds(refs, checker("/a.txt", "/b.txt", "/c.jpg")))
    }

    @Test
    fun aCoverDoesNotStandInForItsDeletedVideo() {
        val refs = listOf(SavedRef("a", MediaType.VIDEO, "/a.mp4"), SavedRef("a", MediaType.PHOTO, "/a.jpg"))

        assertEquals(emptySet<String>(), stillSavedMediaIds(refs, checker("/a.jpg")))
        assertEquals(setOf("a"), stillSavedMediaIds(refs, checker("/a.mp4")))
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
