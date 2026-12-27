package com.alphacorp.instaloader.core.data.db

import com.alphacorp.instaloader.core.model.DownloadChoices
import com.alphacorp.instaloader.core.model.DownloadTarget
import com.alphacorp.instaloader.core.model.EngineId
import com.alphacorp.instaloader.core.model.ProfileSection
import org.junit.Assert.assertEquals
import org.junit.Test

class ConvertersTest {

    private val converters = Converters()

    @Test
    fun everyTargetTypeRoundTrips() {
        val targets = listOf(
            DownloadTarget.Profile("natgeo"),
            DownloadTarget.Post("CxYz123_-a"),
            DownloadTarget.Post("CxYz123_-a", owner = "natgeo"),
            DownloadTarget.Reel("DAbc98765", owner = "nasa"),
            DownloadTarget.Story("natgeo"),
            DownloadTarget.Story("natgeo", storyId = "3141592653589793238"),
            DownloadTarget.Highlight("17900000000000000"),
            DownloadTarget.Hashtag("sunset"),
            DownloadTarget.Link("https://www.instagram.com/share/reel/BAxyz?igsh=abc&x=1"),
        )

        for (target in targets) {
            val restored = converters.targetFromJson(converters.targetToJson(target))
            assertEquals(target, restored)
            assertEquals(target.key, restored.key)
            assertEquals(target.url, restored.url)
        }
    }

    @Test
    fun choicesRoundTrip() {
        val all = listOf(
            DownloadChoices(),
            DownloadChoices(sections = emptySet(), limit = null),
            DownloadChoices(sections = ProfileSection.entries.toSet(), limit = 500, sinceEpochDay = 19_800),
            DownloadChoices(sections = setOf(ProfileSection.STORIES, ProfileSection.TAGGED), limit = null, sinceEpochDay = 0),
        )

        for (choices in all) {
            assertEquals(choices, converters.choicesFromJson(converters.choicesToJson(choices)))
        }
    }

    @Test
    fun nullLimitIsWrittenSoItIsNotReadBackAsTheDefault() {
        val json = converters.choicesToJson(DownloadChoices(limit = null))

        assertEquals(null, converters.choicesFromJson(json).limit)
    }

    @Test
    fun unknownKeysInStoredJsonAreIgnored() {
        val target = converters.targetFromJson("""{"type":"profile","username":"natgeo","added_later":true}""")
        val choices = converters.choicesFromJson("""{"sections":["reels"],"limit":10,"added_later":1}""")

        assertEquals(DownloadTarget.Profile("natgeo"), target)
        assertEquals(DownloadChoices(sections = setOf(ProfileSection.REELS), limit = 10), choices)
    }

    @Test
    fun engineRoundTripsAndUnknownNamesFallBackToTheDefault() {
        for (engine in EngineId.entries) {
            assertEquals(engine, converters.engineFromWireName(converters.engineToWireName(engine)))
        }
        assertEquals(EngineId.Default, converters.engineFromWireName("removed_engine"))
    }
}
