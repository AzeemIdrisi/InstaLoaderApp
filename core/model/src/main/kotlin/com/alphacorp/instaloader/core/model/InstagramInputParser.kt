package com.alphacorp.instaloader.core.model

import java.net.URLDecoder
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** Result of reading what the user typed, pasted or shared. */
sealed interface ParsedInput {
    data class Recognised(val target: DownloadTarget) : ParsedInput
    data object Empty : ParsedInput
    data object NotRecognised : ParsedInput
}

/**
 * Turns free text into a [DownloadTarget]. Accepts `@user`, bare usernames, `#tag`, and Instagram
 * links in any of the shapes the app and website produce, including links buried in shared text
 * ("Check this out https://…").
 */
object InstagramInputParser {

    fun parse(rawInput: String): ParsedInput {
        val input = rawInput.trim()
        if (input.isEmpty()) return ParsedInput.Empty

        findInstagramUrl(input)?.let { return parseUrl(it) }

        if (input.startsWith("#")) {
            val tag = input.removePrefix("#").trim()
            return if (HASHTAG.matches(tag)) recognised(DownloadTarget.Hashtag(tag.lowercase())) else ParsedInput.NotRecognised
        }

        val username = input.removePrefix("@").trim().lowercase()
        return if (isUsername(username)) recognised(DownloadTarget.Profile(username)) else ParsedInput.NotRecognised
    }

    private fun recognised(target: DownloadTarget) = ParsedInput.Recognised(target)

    private fun findInstagramUrl(text: String): String? =
        URL_IN_TEXT.find(text)?.value?.trimEnd('.', ',', ')', '!')

    private fun parseUrl(url: String): ParsedInput {
        val match = HOST_AND_PATH.find(url) ?: return ParsedInput.NotRecognised
        val host = match.groupValues[1].lowercase()
        val segments = match.groupValues[2]
            .substringBefore('?').substringBefore('#')
            .split('/').filter { it.isNotEmpty() }.map(::decode)

        if (segments.isEmpty()) return ParsedInput.NotRecognised
        // Short links never reveal their type; an engine resolves them when the job starts.
        if (host == "instagr.am" && segments[0] != "p") return recognised(DownloadTarget.Link(normalise(url)))

        val first = segments[0].lowercase()
        val second = segments.getOrNull(1)
        val third = segments.getOrNull(2)

        return when {
            first == "share" -> recognised(DownloadTarget.Link(normalise(url)))
            first == "s" -> highlightOf(second)?.let(::recognised) ?: ParsedInput.NotRecognised
            // instagram.com/reels/audio/<id>/ lists the reels that use a sound.
            first in REEL_PATHS && second == "audio" -> ParsedInput.NotRecognised
            first == "p" && isShortcode(second) -> recognised(DownloadTarget.Post(second!!))
            first in REEL_PATHS && isShortcode(second) -> recognised(DownloadTarget.Reel(second!!))
            first == "explore" && second == "tags" && third != null && HASHTAG.matches(third) ->
                recognised(DownloadTarget.Hashtag(third.lowercase()))
            first == "stories" && second == "highlights" && third != null && third.all(Char::isDigit) ->
                recognised(DownloadTarget.Highlight(third))
            first == "stories" && second != null && isUsername(second.lowercase()) ->
                recognised(DownloadTarget.Story(second.lowercase(), third?.takeIf { it.all(Char::isDigit) }))
            first in RESERVED_PATHS -> ParsedInput.NotRecognised
            // Newer links put the owner first: instagram.com/<user>/p/<code>/
            isUsername(first) && second == "p" && isShortcode(third) ->
                recognised(DownloadTarget.Post(third!!, owner = first))
            isUsername(first) && second in REEL_PATHS && isShortcode(third) ->
                recognised(DownloadTarget.Reel(third!!, owner = first))
            isUsername(first) && (second == null || second in PROFILE_TABS) ->
                recognised(DownloadTarget.Profile(first))
            else -> ParsedInput.NotRecognised
        }
    }

    /** The app shares highlights as /s/<base64 of "highlight:ID">. */
    @OptIn(ExperimentalEncodingApi::class)
    private fun highlightOf(encoded: String?): DownloadTarget.Highlight? {
        val text = try {
            Base64.UrlSafe.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL).decode(encoded.orEmpty()).decodeToString()
        } catch (_: IllegalArgumentException) {
            return null
        }
        return text.removePrefix("highlight:")
            .takeIf { text.startsWith("highlight:") && it.isNotEmpty() && it.all(Char::isDigit) }
            ?.let(DownloadTarget::Highlight)
    }

    private fun decode(segment: String): String = try {
        URLDecoder.decode(segment.replace("+", "%2B"), "UTF-8")
    } catch (_: IllegalArgumentException) {
        segment
    }

    private fun normalise(url: String): String =
        if (url.startsWith("http", ignoreCase = true)) url else "https://$url"

    private fun isUsername(value: String): Boolean =
        value.length in 1..30 && USERNAME.matches(value) && value !in RESERVED_PATHS && value !in OWN_HOSTS

    private fun isShortcode(value: String?): Boolean = value != null && SHORTCODE.matches(value)

    private val URL_IN_TEXT = Regex(
        """(?:https?://)?(?:[\w-]+\.)*(?:instagram\.com|instagr\.am)/[^\s]+""",
        RegexOption.IGNORE_CASE,
    )
    private val HOST_AND_PATH = Regex(
        """(?:https?://)?(?:[\w-]+\.)*(instagram\.com|instagr\.am)/(.*)""",
        RegexOption.IGNORE_CASE,
    )
    private val USERNAME = Regex("""[a-z0-9._]+""")
    private val HASHTAG = Regex("""[\p{L}\p{M}\p{N}_]{1,100}""")
    private val SHORTCODE = Regex("""[A-Za-z0-9_-]{5,}""")
    private val REEL_PATHS = setOf("reel", "reels", "tv")
    private val PROFILE_TABS = setOf("reels", "tagged", "saved", "feed", "channel")
    /** Typed without a path, these look like usernames. */
    private val OWN_HOSTS = setOf("instagram.com", "www.instagram.com", "m.instagram.com", "instagr.am")
    private val RESERVED_PATHS = setOf(
        "p", "reel", "reels", "tv", "stories", "explore", "accounts", "direct", "about", "legal",
        "api", "developer", "privacy", "share", "challenge", "web", "emails", "graphql", "static", "s",
    )
}
