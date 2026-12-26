package com.alphacorp.instaloader.domain.usecase

import com.alphacorp.instaloader.core.model.InstagramInputParser
import com.alphacorp.instaloader.core.model.ParsedInput
import com.alphacorp.instaloader.data.model.DownloadError
import com.alphacorp.instaloader.data.model.DownloadTarget
import com.alphacorp.instaloader.core.model.DownloadTarget as ParsedTarget

/** Maps the shared parser's result onto the targets the current downloader can run. */
class ParseInstagramInputUseCase {

    operator fun invoke(rawInput: String): DownloadTarget =
        when (val parsed = InstagramInputParser.parse(rawInput)) {
            ParsedInput.Empty ->
                throw DownloadError.InvalidTarget("Enter a username, hashtag, or Instagram URL.")
            ParsedInput.NotRecognised ->
                throw DownloadError.InvalidTarget("That doesn't look like an Instagram link, username or hashtag.")
            is ParsedInput.Recognised -> when (val target = parsed.target) {
                is ParsedTarget.Profile -> DownloadTarget.Profile(target.username)
                is ParsedTarget.Post -> DownloadTarget.Post(target.shortcode)
                is ParsedTarget.Reel -> DownloadTarget.Post(target.shortcode)
                is ParsedTarget.Hashtag -> DownloadTarget.Hashtag(target.tag)
                is ParsedTarget.Story, is ParsedTarget.Highlight, is ParsedTarget.Link ->
                    throw DownloadError.InvalidTarget("This kind of link isn't supported yet.")
            }
        }

    fun detectLabel(rawInput: String): String =
        runCatching { invoke(rawInput) }
            .map { target ->
                when (target) {
                    is DownloadTarget.Profile -> "Profile"
                    is DownloadTarget.Post -> "Post / Reel"
                    is DownloadTarget.Hashtag -> "Hashtag"
                }
            }
            .getOrDefault("")
}
