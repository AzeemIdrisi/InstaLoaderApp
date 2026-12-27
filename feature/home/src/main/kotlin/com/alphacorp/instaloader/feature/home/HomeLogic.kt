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

/** What the one button at the bottom of Home does. */
enum class HomeAction { PASTE, DOWNLOAD, ADD_TO_QUEUE, LOG_IN, LOG_IN_AGAIN, CHANGE_ENGINE, ALLOW_ACCESS, VIEW_QUEUE }

/** The single thing standing in the way, or worth knowing, for the current target. */
enum class HomeMessage {
    UNSUPPORTED,
    LOGIN_EXPIRED,
    NEEDS_LOGIN,
    PRIVATE_LOGGED_OUT,
    PRIVATE_NOT_FOLLOWING,
    STORAGE_ACCESS,
    ALREADY_QUEUED,
    OFFLINE,
    RATE_LIMITED,
}

data class HomeSituation(
    val parsed: ParsedInput,
    val capabilities: EngineCapabilities,
    val login: LoginState,
    val choices: DownloadChoices,
    val preview: TargetPreview? = null,
    val access: StorageAccess = StorageAccess.READY,
    val alreadyQueued: Boolean = false,
    val queueBusy: Boolean = false,
    val online: Boolean = true,
    val rateLimited: Boolean = false,
)

data class HomeDecision(
    val action: HomeAction,
    val enabled: Boolean = true,
    val message: HomeMessage? = null,
)

/** Why a profile section cannot be picked right now. */
enum class SectionBlock { NEEDS_LOGIN, NOT_AVAILABLE }

fun sectionBlock(section: ProfileSection, capabilities: EngineCapabilities, loggedIn: Boolean): SectionBlock? = when {
    section !in capabilities.sections -> SectionBlock.NOT_AVAILABLE
    !loggedIn && section in capabilities.loginRequiredSections -> SectionBlock.NEEDS_LOGIN
    else -> null
}

/** The remembered sections minus the ones that cannot be downloaded now. */
fun usableSections(
    chosen: Set<ProfileSection>,
    capabilities: EngineCapabilities,
    loggedIn: Boolean,
): Set<ProfileSection> = chosen.filterTo(linkedSetOf()) { sectionBlock(it, capabilities, loggedIn) == null }

/** What the user's choices mean for this target. Nothing they cannot see on screen may apply. */
fun effectiveChoices(
    target: DownloadTarget?,
    picked: DownloadChoices,
    capabilities: EngineCapabilities,
    loggedIn: Boolean,
): DownloadChoices = when (target) {
    is DownloadTarget.Profile ->
        picked.copy(sections = usableSections(picked.sections, capabilities, loggedIn).ifEmpty { picked.sections })
    // A hashtag has no end, so it always needs a limit.
    is DownloadTarget.Hashtag ->
        picked.copy(sections = setOf(ProfileSection.POSTS), limit = picked.limit ?: DownloadChoices.DEFAULT_LIMIT)
    // May turn out to be a whole profile once it is followed, so never without a limit.
    is DownloadTarget.Link -> DownloadChoices()
    null -> picked
    else -> DownloadChoices(limit = null)
}

/** Decides the button and the message. The order of the checks is the order of importance. */
fun decide(s: HomeSituation): HomeDecision {
    val target = when (val parsed = s.parsed) {
        ParsedInput.Empty -> return HomeDecision(HomeAction.PASTE)
        ParsedInput.NotRecognised -> return HomeDecision(HomeAction.DOWNLOAD, enabled = false)
        is ParsedInput.Recognised -> parsed.target
    }
    if (s.alreadyQueued) return HomeDecision(HomeAction.VIEW_QUEUE, message = HomeMessage.ALREADY_QUEUED)
    if (!s.capabilities.supports(target.type)) {
        return HomeDecision(HomeAction.CHANGE_ENGINE, message = HomeMessage.UNSUPPORTED)
    }
    val loggedIn = s.login is LoginState.LoggedIn
    if (!loggedIn && needsLogin(target, s)) {
        return if (s.login is LoginState.Expired) {
            HomeDecision(HomeAction.LOG_IN_AGAIN, message = HomeMessage.LOGIN_EXPIRED)
        } else {
            HomeDecision(HomeAction.LOG_IN, message = HomeMessage.NEEDS_LOGIN)
        }
    }
    if (isClosedToViewer(s)) {
        return if (loggedIn) {
            HomeDecision(HomeAction.DOWNLOAD, enabled = false, message = HomeMessage.PRIVATE_NOT_FOLLOWING)
        } else {
            HomeDecision(HomeAction.LOG_IN, message = HomeMessage.PRIVATE_LOGGED_OUT)
        }
    }
    if (s.access != StorageAccess.READY) {
        return HomeDecision(HomeAction.ALLOW_ACCESS, message = HomeMessage.STORAGE_ACCESS)
    }
    if (!s.online) return HomeDecision(HomeAction.ADD_TO_QUEUE, message = HomeMessage.OFFLINE)
    return HomeDecision(
        action = if (s.queueBusy) HomeAction.ADD_TO_QUEUE else HomeAction.DOWNLOAD,
        message = if (s.rateLimited) HomeMessage.RATE_LIMITED else null,
    )
}

private fun needsLogin(target: DownloadTarget, s: HomeSituation): Boolean =
    s.capabilities.needsLogin(target.type) ||
        (target.type == TargetType.PROFILE &&
            usableSections(s.choices.sections, s.capabilities, loggedIn = false).isEmpty())

private fun isClosedToViewer(s: HomeSituation): Boolean {
    val preview = s.preview ?: return false
    val own = (s.login as? LoginState.LoggedIn)?.username
    return preview.isPrivate && !preview.followedByViewer && (own == null || own != preview.owner)
}
