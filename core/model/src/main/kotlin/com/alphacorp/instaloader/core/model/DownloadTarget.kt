package com.alphacorp.instaloader.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The kinds of Instagram content the app can be asked to download. */
@Serializable
enum class TargetType {
    @SerialName("profile") PROFILE,
    @SerialName("post") POST,
    @SerialName("reel") REEL,
    @SerialName("story") STORY,
    @SerialName("highlight") HIGHLIGHT,
    @SerialName("hashtag") HASHTAG,

    /** A share or short link whose real type is only known after following its redirect. */
    @SerialName("link") LINK,
}

/**
 * What the user asked for, parsed from text. [url] is always a canonical https URL that every
 * engine can accept; [key] identifies the target for de-duplication in the queue.
 */
@Serializable
sealed interface DownloadTarget {
    val type: TargetType
    val url: String
    val key: String

    @Serializable
    @SerialName("profile")
    data class Profile(val username: String) : DownloadTarget {
        override val type get() = TargetType.PROFILE
        override val url get() = "https://www.instagram.com/$username/"
        override val key get() = "profile:$username"
    }

    @Serializable
    @SerialName("post")
    data class Post(val shortcode: String, val owner: String? = null) : DownloadTarget {
        override val type get() = TargetType.POST
        override val url get() = "https://www.instagram.com/p/$shortcode/"
        override val key get() = "media:$shortcode"
    }

    @Serializable
    @SerialName("reel")
    data class Reel(val shortcode: String, val owner: String? = null) : DownloadTarget {
        override val type get() = TargetType.REEL
        override val url get() = "https://www.instagram.com/reel/$shortcode/"
        override val key get() = "media:$shortcode"
    }

    /** All current stories of [username], or one story when [storyId] is set. */
    @Serializable
    @SerialName("story")
    data class Story(val username: String, val storyId: String? = null) : DownloadTarget {
        override val type get() = TargetType.STORY
        override val url
            get() = "https://www.instagram.com/stories/$username/" + (storyId?.let { "$it/" } ?: "")
        override val key get() = "story:$username:${storyId.orEmpty()}"
    }

    @Serializable
    @SerialName("highlight")
    data class Highlight(val highlightId: String) : DownloadTarget {
        override val type get() = TargetType.HIGHLIGHT
        override val url get() = "https://www.instagram.com/stories/highlights/$highlightId/"
        override val key get() = "highlight:$highlightId"
    }

    @Serializable
    @SerialName("hashtag")
    data class Hashtag(val tag: String) : DownloadTarget {
        override val type get() = TargetType.HASHTAG
        override val url get() = "https://www.instagram.com/explore/tags/$tag/"
        override val key get() = "hashtag:$tag"
    }

    @Serializable
    @SerialName("link")
    data class Link(override val url: String) : DownloadTarget {
        override val type get() = TargetType.LINK
        override val key get() = "link:$url"
    }
}
