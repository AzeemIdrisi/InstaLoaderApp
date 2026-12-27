package com.alphacorp.instaloader.feature.home

import com.alphacorp.instaloader.core.model.DownloadChoices
import com.alphacorp.instaloader.core.model.DownloadTarget
import com.alphacorp.instaloader.core.model.EngineCapabilities
import com.alphacorp.instaloader.core.model.LoginState
import com.alphacorp.instaloader.core.model.ParsedInput
import com.alphacorp.instaloader.core.model.ProfileSection
import com.alphacorp.instaloader.core.model.TargetPreview
import com.alphacorp.instaloader.core.model.TargetType
import com.alphacorp.instaloader.core.storage.StorageAccess
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeLogicTest {

    private val full = EngineCapabilities(
        targets = TargetType.entries.toSet(),
        sections = ProfileSection.entries.toSet(),
        photos = true,
        videos = true,
        loginRequired = setOf(TargetType.STORY),
        loginRequiredSections = setOf(ProfileSection.STORIES, ProfileSection.HIGHLIGHTS, ProfileSection.TAGGED),
        supportsFilters = true,
        supportsNamingTemplates = true,
    )
    private val profile = DownloadTarget.Profile("natgeo")

    private fun situation(target: DownloadTarget = profile) = HomeSituation(
        parsed = ParsedInput.Recognised(target),
        capabilities = full,
        login = LoginState.LoggedOut,
        choices = DownloadChoices(),
    )

    @Test
    fun `empty field offers paste and nonsense disables download`() {
        assertEquals(HomeDecision(HomeAction.PASTE), decide(situation().copy(parsed = ParsedInput.Empty)))
        assertEquals(
            HomeDecision(HomeAction.DOWNLOAD, enabled = false),
            decide(situation().copy(parsed = ParsedInput.NotRecognised)),
        )
    }

    @Test
    fun `public profile downloads without a login`() {
        assertEquals(HomeDecision(HomeAction.DOWNLOAD), decide(situation()))
        assertEquals(HomeAction.ADD_TO_QUEUE, decide(situation().copy(queueBusy = true)).action)
    }

    @Test
    fun `engine that lacks the target asks to change it before asking for a login`() {
        val videoOnly = full.copy(targets = setOf(TargetType.REEL))
        val decision = decide(situation(DownloadTarget.Story("nasa")).copy(capabilities = videoOnly))
        assertEquals(HomeDecision(HomeAction.CHANGE_ENGINE, message = HomeMessage.UNSUPPORTED), decision)
    }

    @Test
    fun `login is requested only when the target needs it`() {
        val story = situation(DownloadTarget.Story("nasa"))
        assertEquals(HomeAction.LOG_IN, decide(story).action)
        assertEquals(HomeAction.LOG_IN_AGAIN, decide(story.copy(login = LoginState.Expired("me"))).action)
        assertEquals(HomeAction.DOWNLOAD, decide(story.copy(login = LoginState.LoggedIn("me"))).action)
        // An expired login does not stand in the way of a public profile.
        assertEquals(HomeAction.DOWNLOAD, decide(situation().copy(login = LoginState.Expired("me"))).action)
    }

    @Test
    fun `profile with only login sections needs a login`() {
        val stories = DownloadChoices(sections = setOf(ProfileSection.STORIES))
        assertEquals(HomeMessage.NEEDS_LOGIN, decide(situation().copy(choices = stories)).message)
        val mixed = DownloadChoices(sections = setOf(ProfileSection.STORIES, ProfileSection.POSTS))
        assertEquals(HomeAction.DOWNLOAD, decide(situation().copy(choices = mixed)).action)
        assertEquals(setOf(ProfileSection.POSTS), usableSections(mixed.sections, full, loggedIn = false))
    }

    @Test
    fun `private profiles`() {
        val closed = situation().copy(preview = TargetPreview(TargetType.PROFILE, owner = "natgeo", isPrivate = true))
        assertEquals(HomeDecision(HomeAction.LOG_IN, message = HomeMessage.PRIVATE_LOGGED_OUT), decide(closed))
        assertEquals(
            HomeDecision(HomeAction.DOWNLOAD, enabled = false, message = HomeMessage.PRIVATE_NOT_FOLLOWING),
            decide(closed.copy(login = LoginState.LoggedIn("me"))),
        )
        // Your own private account is open to you.
        assertEquals(HomeDecision(HomeAction.DOWNLOAD), decide(closed.copy(login = LoginState.LoggedIn("natgeo"))))
    }

    @Test
    fun `storage, queue, offline and rate limit`() {
        assertEquals(
            HomeAction.ALLOW_ACCESS,
            decide(situation().copy(access = StorageAccess.NEEDS_WRITE_PERMISSION)).action,
        )
        assertEquals(HomeAction.VIEW_QUEUE, decide(situation().copy(alreadyQueued = true)).action)
        assertEquals(
            HomeDecision(HomeAction.ADD_TO_QUEUE, message = HomeMessage.OFFLINE),
            decide(situation().copy(online = false)),
        )
        assertEquals(
            HomeDecision(HomeAction.DOWNLOAD, message = HomeMessage.RATE_LIMITED),
            decide(situation().copy(rateLimited = true)),
        )
    }

    @Test
    fun `choices for profiles do not leak into other targets`() {
        val picked = DownloadChoices(setOf(ProfileSection.STORIES, ProfileSection.POSTS), limit = null, sinceEpochDay = 20_000)
        fun choices(target: DownloadTarget) = effectiveChoices(target, picked, full, loggedIn = false)

        assertEquals(picked.copy(sections = setOf(ProfileSection.POSTS)), choices(profile))
        assertEquals(50, choices(DownloadTarget.Hashtag("sunset")).limit)
        assertEquals(DownloadChoices(limit = null), choices(DownloadTarget.Reel("Cabc123")))
        // A share link can lead to a profile with thousands of posts.
        assertEquals(DownloadChoices.DEFAULT_LIMIT, choices(DownloadTarget.Link("https://www.instagram.com/share/x")).limit)
    }
}
