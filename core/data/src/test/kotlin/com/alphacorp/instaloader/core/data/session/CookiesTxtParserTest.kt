package com.alphacorp.instaloader.core.data.session

import com.alphacorp.instaloader.core.model.SessionCookie
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CookiesTxtParserTest {

    private fun line(vararg fields: String) = fields.joinToString("\t")

    @Test
    fun netscapeFileKeepsOnlyInstagramCookies() {
        val text = listOf(
            "# Netscape HTTP Cookie File",
            "# This is a generated file! Do not edit.",
            "",
            line(".instagram.com", "TRUE", "/", "TRUE", "1893456000", "sessionid", "123%3Aabc%3A7"),
            line(".instagram.com", "TRUE", "/", "TRUE", "1893456000", "ds_user_id", "123"),
            line(".example.com", "TRUE", "/", "FALSE", "0", "other", "x"),
        ).joinToString("\n")

        val parsed = CookiesTxtParser.parse(text)

        assertEquals(3, parsed.parsedCount)
        assertEquals(listOf("sessionid", "ds_user_id"), parsed.instagram.map { it.name })
        val session = parsed.instagram.first()
        assertEquals("123%3Aabc%3A7", session.value)
        assertEquals(".instagram.com", session.domain)
        assertEquals("/", session.path)
        assertEquals(1893456000L, session.expires)
        assertTrue(session.secure)
    }

    @Test
    fun httpOnlyPrefixedLinesAreCookies() {
        val text = "#HttpOnly_.instagram.com\tTRUE\t/\tTRUE\t0\tsessionid\tabc\n"

        val parsed = CookiesTxtParser.parse(text)

        assertEquals(1, parsed.instagram.size)
        assertEquals(".instagram.com", parsed.instagram[0].domain)
        assertEquals("sessionid", parsed.instagram[0].name)
        assertEquals(0L, parsed.instagram[0].expires)
    }

    @Test
    fun toleratesCrlfBlankLinesAndByteOrderMark() {
        val text = "\uFEFF# Netscape HTTP Cookie File\r\n\r\n" +
            line("www.instagram.com", "FALSE", "/", "FALSE", "1893456000", "csrftoken", "tok") + "\r\n" +
            "\r\n"

        val parsed = CookiesTxtParser.parse(text)

        assertEquals(1, parsed.instagram.size)
        assertEquals("tok", parsed.instagram[0].value)
        assertFalse(parsed.instagram[0].secure)
    }

    @Test
    fun acceptsEmptyValueAndSpaceSeparatedFields() {
        val text = line(".instagram.com", "TRUE", "/", "TRUE", "0", "empty", "") + "\n" +
            ".instagram.com TRUE / TRUE 1893456000 mid abc\n"

        val parsed = CookiesTxtParser.parse(text)

        assertEquals(listOf("empty" to "", "mid" to "abc"), parsed.instagram.map { it.name to it.value })
    }

    @Test
    fun malformedLinesAreSkipped() {
        val text = listOf(
            line(".instagram.com", "TRUE", "/", "TRUE"),
            line(".instagram.com", "maybe", "/", "TRUE", "0", "a", "b"),
            line(".instagram.com", "TRUE", "/", "TRUE", "soon", "a", "b"),
            line(".instagram.com", "TRUE", "/", "TRUE", "0", "good", "v"),
        ).joinToString("\n")

        val parsed = CookiesTxtParser.parse(text)

        assertEquals(1, parsed.parsedCount)
        assertEquals("good", parsed.instagram.single().name)
    }

    @Test
    fun lookalikeDomainsAreNotInstagram() {
        assertTrue(CookiesTxtParser.isInstagramDomain(".instagram.com"))
        assertTrue(CookiesTxtParser.isInstagramDomain("instagram.com"))
        assertTrue(CookiesTxtParser.isInstagramDomain("i.Instagram.com"))
        assertFalse(CookiesTxtParser.isInstagramDomain("notinstagram.com"))
        assertFalse(CookiesTxtParser.isInstagramDomain("instagram.com.evil.example"))
    }

    @Test
    fun duplicateCookieKeepsTheLastValue() {
        val text = line(".instagram.com", "TRUE", "/", "TRUE", "0", "sessionid", "old") + "\n" +
            line(".instagram.com", "TRUE", "/", "TRUE", "0", "sessionid", "new")

        val parsed = CookiesTxtParser.parse(text)

        assertEquals(2, parsed.parsedCount)
        assertEquals("new", parsed.instagram.single().value)
    }

    @Test
    fun jsonArrayExportIsParsed() {
        val text = """
            [
              {"name": "sessionid", "value": "abc", "domain": ".instagram.com", "path": "/",
               "expirationDate": 1893456000.5, "secure": true, "httpOnly": true},
              {"name": "ds_user_id", "value": "42", "domain": ".instagram.com", "expires": 1893456000,
               "secure": false},
              {"name": "sid", "value": "zzz", "domain": ".example.org", "path": "/"},
              {"name": "broken"},
              "not an object"
            ]
        """.trimIndent()

        val parsed = CookiesTxtParser.parse(text)

        assertEquals(3, parsed.parsedCount)
        assertEquals(
            listOf(
                SessionCookie("sessionid", "abc", ".instagram.com", "/", 1893456000L, true),
                SessionCookie("ds_user_id", "42", ".instagram.com", "/", 1893456000L, false),
            ),
            parsed.instagram,
        )
    }

    @Test
    fun jsonObjectWithCookiesListIsParsed() {
        val text = """{"cookies": [{"name": "sessionid", "value": "abc", "domain": "instagram.com"}]}"""

        val parsed = CookiesTxtParser.parse(text)

        assertEquals("sessionid", parsed.instagram.single().name)
        assertEquals(0L, parsed.instagram.single().expires)
    }

    @Test
    fun badInputParsesToNothing() {
        val inputs = listOf(
            "",
            "   \n\r\n",
            "hello, this is not a cookie file",
            "# only\n# comments",
            "[{\"name\": ",
            "{\"something\": 1}",
            "[1, 2, 3]",
            "<html><body>Log in</body></html>",
        )
        for (input in inputs) {
            val parsed = CookiesTxtParser.parse(input)
            assertEquals("input: $input", 0, parsed.parsedCount)
            assertTrue(parsed.instagram.isEmpty())
        }
    }

    @Test
    fun sessionNeedsALiveSessionIdCookie() {
        val now = 1_700_000_000L
        val userId = SessionCookie("ds_user_id", "42")
        val live = SessionCookie("sessionid", "abc", expires = now + 100)
        val expired = SessionCookie("sessionid", "abc", expires = now - 100)
        val blank = SessionCookie("sessionid", " ")

        assertNull(sessionFromCookies(listOf(userId), now))
        assertNull(sessionFromCookies(listOf(userId, expired), now))
        assertNull(sessionFromCookies(listOf(userId, blank), now))

        val session = sessionFromCookies(listOf(userId, live, SessionCookie("old", "x", expires = 5)), now)
        assertNotNull(session)
        assertNull(session!!.username)
        assertEquals("42", session.userId)
        assertEquals(listOf("ds_user_id", "sessionid"), session.cookies.map { it.name })
    }

    @Test
    fun sessionWithoutUserIdCookieHasNullUserId() {
        val session = sessionFromCookies(listOf(SessionCookie("sessionid", "abc")), nowSeconds = 0)

        assertNotNull(session)
        assertNull(session!!.userId)
    }
}
