package com.alphacorp.instaloader.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class InstagramInputParserTest {

    private fun target(input: String): DownloadTarget? =
        (InstagramInputParser.parse(input) as? ParsedInput.Recognised)?.target

    @Test
    fun `empty input`() {
        assertEquals(ParsedInput.Empty, InstagramInputParser.parse("   "))
    }

    @Test
    fun `usernames with and without at sign`() {
        assertEquals(DownloadTarget.Profile("natgeo"), target("natgeo"))
        assertEquals(DownloadTarget.Profile("nat.geo_1"), target("@Nat.Geo_1"))
    }

    @Test
    fun `invalid usernames are rejected`() {
        assertEquals(ParsedInput.NotRecognised, InstagramInputParser.parse("two words"))
        assertEquals(ParsedInput.NotRecognised, InstagramInputParser.parse("@"))
        assertEquals(ParsedInput.NotRecognised, InstagramInputParser.parse("bad!name"))
    }

    @Test
    fun hashtags() {
        assertEquals(DownloadTarget.Hashtag("sunset"), target("#Sunset"))
        assertEquals(ParsedInput.NotRecognised, InstagramInputParser.parse("#"))
        assertEquals(ParsedInput.NotRecognised, InstagramInputParser.parse("#two words"))
        assertEquals(DownloadTarget.Hashtag("travel"), target("https://www.instagram.com/explore/tags/travel/"))
    }

    @Test
    fun `profile links`() {
        assertEquals(DownloadTarget.Profile("natgeo"), target("https://www.instagram.com/natgeo/"))
        assertEquals(DownloadTarget.Profile("natgeo"), target("instagram.com/NatGeo?igsh=abc"))
        assertEquals(DownloadTarget.Profile("natgeo"), target("https://www.instagram.com/natgeo/reels/"))
    }

    @Test
    fun `post and reel links`() {
        assertEquals(DownloadTarget.Post("Cabc123_-x"), target("https://www.instagram.com/p/Cabc123_-x/?img_index=1"))
        assertEquals(DownloadTarget.Reel("Cabc123"), target("https://instagram.com/reel/Cabc123"))
        assertEquals(DownloadTarget.Reel("Cabc123"), target("https://www.instagram.com/reels/Cabc123/"))
        assertEquals(DownloadTarget.Reel("Cabc123"), target("https://www.instagram.com/tv/Cabc123/"))
    }

    @Test
    fun `links that start with the owner`() {
        assertEquals(DownloadTarget.Post("Cabc123", owner = "nasa"), target("https://www.instagram.com/nasa/p/Cabc123/"))
        assertEquals(DownloadTarget.Reel("Cabc123", owner = "nasa"), target("https://www.instagram.com/nasa/reel/Cabc123/?igsh=x"))
    }

    @Test
    fun `stories and highlights`() {
        assertEquals(DownloadTarget.Story("nasa", "3141592653"), target("https://www.instagram.com/stories/nasa/3141592653/"))
        assertEquals(DownloadTarget.Story("nasa"), target("https://www.instagram.com/stories/nasa/"))
        assertEquals(DownloadTarget.Highlight("17900000000000000"), target("https://www.instagram.com/stories/highlights/17900000000000000/"))
    }

    @Test
    fun `share and short links are kept as links`() {
        assertEquals(
            DownloadTarget.Link("https://www.instagram.com/share/reel/BAbc123"),
            target("https://www.instagram.com/share/reel/BAbc123"),
        )
        assertEquals(DownloadTarget.Link("https://instagr.am/xyz"), target("instagr.am/xyz"))
    }

    @Test
    fun `link inside shared text`() {
        assertEquals(
            DownloadTarget.Reel("Cabc123"),
            target("Look at this! https://www.instagram.com/reel/Cabc123/?igsh=MTIz. So good"),
        )
    }

    @Test
    fun `reserved paths are not profiles`() {
        assertEquals(ParsedInput.NotRecognised, InstagramInputParser.parse("https://www.instagram.com/accounts/login/"))
        assertEquals(ParsedInput.NotRecognised, InstagramInputParser.parse("https://www.instagram.com/explore/"))
        assertEquals(ParsedInput.NotRecognised, InstagramInputParser.parse("explore"))
    }

    @Test
    fun `highlight share links`() {
        // base64 of "highlight:17900000000000000"
        assertEquals(
            DownloadTarget.Highlight("17900000000000000"),
            target("https://www.instagram.com/s/aGlnaGxpZ2h0OjE3OTAwMDAwMDAwMDAwMDAw?story_media_id=1&igsh=x"),
        )
        assertEquals(ParsedInput.NotRecognised, InstagramInputParser.parse("https://www.instagram.com/s/%%%"))
        assertEquals(ParsedInput.NotRecognised, InstagramInputParser.parse("https://www.instagram.com/s/abcd"))
    }

    @Test
    fun `hashtags in any script, encoded or not`() {
        assertEquals(DownloadTarget.Hashtag("caf\u00e9"), target("https://www.instagram.com/explore/tags/caf%C3%A9/"))
        val hindi = "\u0939\u093f\u0928\u094d\u0926\u0940"
        assertEquals(DownloadTarget.Hashtag(hindi), target("#$hindi"))
    }

    @Test
    fun `pages that are not content`() {
        assertEquals(ParsedInput.NotRecognised, InstagramInputParser.parse("https://www.instagram.com/reels/audio/123456/"))
        assertEquals(ParsedInput.NotRecognised, InstagramInputParser.parse("www.instagram.com"))
        assertEquals(ParsedInput.NotRecognised, InstagramInputParser.parse("https://www.instagram.com/"))
    }
}
