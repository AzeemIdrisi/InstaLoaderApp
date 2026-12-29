package com.alphacorp.instaloader.core.data.session

import com.alphacorp.instaloader.core.model.Session
import com.alphacorp.instaloader.core.model.SessionCookie
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/**
 * What a cookie export contained. [parsedCount] counts every well-formed cookie, whatever its
 * site, so a real cookie file without Instagram cookies can be told apart from a wrong file.
 */
data class ParsedCookies(
    val parsedCount: Int,
    val instagram: List<SessionCookie>,
)

/**
 * Reads browser cookie exports: the Netscape `cookies.txt` format and the JSON array written by
 * cookie-export extensions. Never throws; unreadable input gives a result with nothing in it.
 */
object CookiesTxtParser {

    private const val HTTP_ONLY_PREFIX = "#HttpOnly_"
    private const val NETSCAPE_FIELDS = 7
    private const val INSTAGRAM_HOST = "instagram.com"

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }
    private val whitespace = Regex("""\s+""")

    fun parse(text: String): ParsedCookies {
        val body = text.removePrefix("\uFEFF").trim()
        if (body.isEmpty()) return ParsedCookies(0, emptyList())

        val all = if (body.startsWith("[") || body.startsWith("{")) parseJson(body) else parseNetscape(body)

        // The same cookie can appear more than once in a merged export; the last one wins.
        val instagram = all.filter { isInstagramDomain(it.domain) }
            .associateBy { Triple(it.name, it.domain.lowercase(), it.path) }
            .values
            .toList()
        return ParsedCookies(parsedCount = all.size, instagram = instagram)
    }

    internal fun isInstagramDomain(domain: String): Boolean {
        val host = domain.trim().trimStart('.').lowercase()
        return host == INSTAGRAM_HOST || host.endsWith(".$INSTAGRAM_HOST")
    }

    private fun parseNetscape(body: String): List<SessionCookie> =
        body.lineSequence().mapNotNull(::parseNetscapeLine).toList()

    private fun parseNetscapeLine(rawLine: String): SessionCookie? {
        var line = rawLine.trimEnd('\r', '\n')
        if (line.isBlank()) return null
        if (line.startsWith(HTTP_ONLY_PREFIX)) {
            line = line.substring(HTTP_ONLY_PREFIX.length)
        } else if (line.trimStart().startsWith("#")) {
            return null
        }

        // The value is last and may itself be empty or contain separators.
        var fields = line.split('\t', limit = NETSCAPE_FIELDS)
        if (fields.size < NETSCAPE_FIELDS - 1) {
            // Some editors turn the tabs into spaces.
            fields = line.trim().split(whitespace, limit = NETSCAPE_FIELDS)
        }
        if (fields.size < NETSCAPE_FIELDS - 1) return null

        val domain = fields[0].trim()
        val includeSubdomains = parseFlag(fields[1])
        val path = fields[2].trim()
        val secure = parseFlag(fields[3])
        val expires = parseExpiry(fields[4].trim())
        val name = fields[5].trim()
        val value = fields.getOrElse(6) { "" }.trim()

        if (domain.isEmpty() || name.isEmpty() || includeSubdomains == null || secure == null || expires == null) {
            return null
        }
        return SessionCookie(
            name = name,
            value = value,
            domain = domain,
            path = path.ifEmpty { "/" },
            expires = expires,
            secure = secure,
        )
    }

    private fun parseFlag(field: String): Boolean? = when (field.trim().uppercase()) {
        "TRUE" -> true
        "FALSE" -> false
        else -> null
    }

    /** Epoch seconds; blank or negative means a session cookie. Null when it is not a number. */
    private fun parseExpiry(field: String): Long? {
        if (field.isEmpty()) return 0
        val seconds = field.toDoubleOrNull() ?: return null
        if (seconds.isNaN() || seconds.isInfinite()) return null
        return seconds.toLong().coerceAtLeast(0)
    }

    private fun parseJson(body: String): List<SessionCookie> {
        val root = try {
            json.parseToJsonElement(body)
        } catch (_: SerializationException) {
            return emptyList()
        } catch (_: IllegalArgumentException) {
            return emptyList()
        }
        val items = when (root) {
            is JsonArray -> root
            // Some tools wrap the list: {"cookies": [...]}.
            is JsonObject -> root["cookies"] as? JsonArray ?: return emptyList()
            else -> return emptyList()
        }
        return items.mapNotNull { (it as? JsonObject)?.let(::cookieFromJson) }
    }

    private fun cookieFromJson(item: JsonObject): SessionCookie? {
        val name = item.string("name")?.trim().orEmpty()
        val domain = (item.string("domain") ?: item.string("host"))?.trim().orEmpty()
        val value = item.string("value") ?: return null
        if (name.isEmpty() || domain.isEmpty()) return null

        val expires = (item.number("expirationDate") ?: item.number("expires") ?: item.number("expiry"))
            ?.takeIf { !it.isNaN() && !it.isInfinite() }
            ?.toLong()
            ?.coerceAtLeast(0)
            ?: 0
        return SessionCookie(
            name = name,
            value = value,
            domain = domain,
            path = item.string("path")?.trim()?.takeIf { it.isNotEmpty() } ?: "/",
            expires = expires,
            secure = item.boolean("secure") ?: true,
        )
    }

    private fun JsonObject.primitive(key: String): JsonPrimitive? =
        (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }

    // Lenient parsing reads unquoted text as a non-string primitive, so any primitive is accepted.
    private fun JsonObject.string(key: String): String? = primitive(key)?.content

    private fun JsonObject.number(key: String): Double? = primitive(key)?.doubleOrNull

    private fun JsonObject.boolean(key: String): Boolean? = primitive(key)?.booleanOrNull
}

/**
 * Builds the login from imported cookies, or null when they hold no Instagram login. Cookies
 * that have already expired are dropped; [nowSeconds] is the current time in epoch seconds.
 */
internal fun sessionFromCookies(cookies: List<SessionCookie>, nowSeconds: Long): Session? {
    val live = cookies.filter { it.expires == 0L || it.expires > nowSeconds }
    val session = Session(
        username = null,
        userId = live.firstOrNull { it.name == "ds_user_id" }?.value?.takeIf { it.isNotBlank() },
        cookies = live,
    )
    return session.takeIf { it.isUsable }
}
