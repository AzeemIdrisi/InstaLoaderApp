package com.alphacorp.instaloader.feature.login

import com.alphacorp.instaloader.core.model.Session
import com.alphacorp.instaloader.core.model.SessionCookie
import java.net.URI
import java.net.URISyntaxException

internal const val LOGIN_URL = "https://www.instagram.com/accounts/login/"
internal const val INSTAGRAM_URL = "https://www.instagram.com/"

private val ALLOWED_DOMAINS = listOf("instagram.com", "facebook.com")

/** What the login page may do with a link it wants to open. */
enum class LinkVerdict { ALLOW, IGNORE, BLOCK }

/** The page is limited to https pages of Instagram, and Facebook for "Log in with Facebook". */
fun judgeLink(url: String): LinkVerdict {
    val uri = try {
        URI(url)
    } catch (_: URISyntaxException) {
        return LinkVerdict.BLOCK
    }
    return when (uri.scheme?.lowercase()) {
        "https" -> {
            val host = uri.host?.lowercase() ?: return LinkVerdict.BLOCK
            if (ALLOWED_DOMAINS.any { host == it || host.endsWith(".$it") }) LinkVerdict.ALLOW else LinkVerdict.BLOCK
        }
        "http" -> LinkVerdict.BLOCK
        // "Open in app" links, which would leave the login half done.
        else -> LinkVerdict.IGNORE
    }
}

/**
 * Pages on which the login is not finished even when its cookies are already set: a security check
 * or a two-factor code still has to be answered.
 */
fun isUnfinished(url: String): Boolean {
    val path = try {
        URI(url).path.orEmpty()
    } catch (_: URISyntaxException) {
        return true
    }
    return UNFINISHED_PATHS.any { path.startsWith(it) }
}

private val UNFINISHED_PATHS = listOf("/accounts/login", "/accounts/suspended", "/challenge", "/auth_platform", "/consent")

/** Reads the `a=1; b=2` text of a cookie store. Null until the page holds a finished login. */
fun sessionFromCookieHeader(header: String?): Session? {
    val cookies = header.orEmpty().split(';').mapNotNull { part ->
        val name = part.substringBefore('=', missingDelimiterValue = "").trim()
        val value = part.substringAfter('=', missingDelimiterValue = "").trim()
        if (name.isEmpty() || value.isEmpty()) null else SessionCookie(name, value)
    }
    val userId = cookies.firstOrNull { it.name == "ds_user_id" }?.value
    return Session(username = null, userId = userId, cookies = cookies).takeIf { it.isUsable && userId != null }
}
