package com.alphacorp.instaloader.feature.login

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LoginLogicTest {

    @Test
    fun `only https pages of instagram and facebook open`() {
        listOf(LOGIN_URL, "https://instagram.com/", "https://m.facebook.com/login/").forEach {
            assertEquals(it, LinkVerdict.ALLOW, judgeLink(it))
        }
        listOf(
            "http://www.instagram.com/accounts/login/",
            "https://instagram.com.evil.example/login",
            "https://evilinstagram.com/",
            "https://instagram.com@evil.example/",
            "https:///nohost",
            "not a url",
        ).forEach { assertEquals(it, LinkVerdict.BLOCK, judgeLink(it)) }
    }

    @Test
    fun `app links are ignored`() {
        assertEquals(LinkVerdict.IGNORE, judgeLink("intent://instagram.com/#Intent;scheme=https;end"))
        assertEquals(LinkVerdict.IGNORE, judgeLink("instagram://login"))
    }

    @Test
    fun `cookies count as a login only when complete`() {
        assertNull(sessionFromCookieHeader(null))
        assertNull(sessionFromCookieHeader("csrftoken=a; mid=b"))
        assertNull(sessionFromCookieHeader("sessionid=; ds_user_id=5"))
        val session = sessionFromCookieHeader("csrftoken=a; sessionid=5%3Ax%3D=; ds_user_id=5")!!
        assertEquals("5", session.userId)
        assertEquals("5%3Ax%3D=", session.cookies.single { it.name == "sessionid" }.value)
    }

    @Test
    fun `a login is not finished while Instagram still asks something`() {
        listOf("accounts/login/two_factor?next=%2F", "challenge/action/AX/", "auth_platform/codeentry/").forEach {
            assertEquals(it, true, isUnfinished(INSTAGRAM_URL + it))
        }
        listOf("", "accounts/onetap/?next=%2F", "natgeo/").forEach {
            assertEquals(it, false, isUnfinished(INSTAGRAM_URL + it))
        }
    }
}
