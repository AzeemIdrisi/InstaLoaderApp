package com.alphacorp.instaloader.feature.home

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.alphacorp.instaloader.core.designsystem.component.AppIconButton
import com.alphacorp.instaloader.core.designsystem.component.BrandHeader
import com.alphacorp.instaloader.core.designsystem.component.BrandStatusBar
import com.alphacorp.instaloader.core.designsystem.component.ChoicesRow
import com.alphacorp.instaloader.core.designsystem.component.HeaderCard
import com.alphacorp.instaloader.core.designsystem.component.JobRow
import com.alphacorp.instaloader.core.designsystem.component.JobStep
import com.alphacorp.instaloader.core.designsystem.component.LinkField
import com.alphacorp.instaloader.core.designsystem.component.MessageBlock
import com.alphacorp.instaloader.core.designsystem.component.NowCard
import com.alphacorp.instaloader.core.designsystem.component.PrimaryButton
import com.alphacorp.instaloader.core.designsystem.component.ScreenColumn
import com.alphacorp.instaloader.core.designsystem.component.SectionHeader
import com.alphacorp.instaloader.core.designsystem.component.TargetLeading
import com.alphacorp.instaloader.core.designsystem.component.TargetRow
import com.alphacorp.instaloader.core.designsystem.component.UiAction
import com.alphacorp.instaloader.core.designsystem.component.icon
import com.alphacorp.instaloader.core.designsystem.component.screenMargin
import com.alphacorp.instaloader.core.designsystem.component.shortTime
import com.alphacorp.instaloader.core.designsystem.icon.AppIcon
import com.alphacorp.instaloader.core.designsystem.text.jobName
import com.alphacorp.instaloader.core.designsystem.text.jobStatusLine
import com.alphacorp.instaloader.core.designsystem.text.targetName
import com.alphacorp.instaloader.core.designsystem.theme.Spacing
import com.alphacorp.instaloader.core.model.DownloadTarget
import com.alphacorp.instaloader.core.model.JobStatus
import com.alphacorp.instaloader.core.model.LoginState
import com.alphacorp.instaloader.core.model.TargetType
import com.alphacorp.instaloader.core.storage.StorageAccess
import kotlinx.coroutines.launch

/** Where Home can send the user. */
data class HomeNavigation(
    val openLogin: () -> Unit,
    /** Opens the engine page, explaining which kind of link has to work. */
    val openEngine: (TargetType?) -> Unit,
    val openQueue: () -> Unit,
    val openHistory: () -> Unit,
    val openJob: (Long) -> Unit,
    val openSaveLocation: () -> Unit,
    val openAdvanced: () -> Unit,
)

/** @param sharedText text sent from another app, handed over once through [onSharedTextUsed]. */
@Composable
fun HomeScreen(
    navigation: HomeNavigation,
    sharedText: String?,
    onSharedTextUsed: () -> Unit,
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var showChoices by rememberSaveable { mutableStateOf(false) }
    val clipboard = rememberCopiedLink()

    val writePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        viewModel.refreshAccess()
        if (granted) {
            viewModel.download()
        } else {
            scope.launch {
                // After a second refusal Android stops asking, so the app's settings page is the way.
                val result = snackbar.showSnackbar(
                    message = resources.getString(R.string.home_storage_denied),
                    actionLabel = resources.getString(R.string.home_open_settings),
                    duration = SnackbarDuration.Long,
                )
                if (result == SnackbarResult.ActionPerformed) context.openAppSettings()
            }
        }
    }
    val notificationPermission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

    LifecycleResumeEffect(Unit) {
        viewModel.refreshAccess()
        onPauseOrDispose {}
    }
    // Android only shows the clipboard to the window that has the focus, which comes after resuming.
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(focused) { if (focused) clipboard.refresh() }

    LaunchedEffect(sharedText) {
        if (sharedText != null) {
            showChoices = false
            viewModel.onTextReceived(sharedText)
            onSharedTextUsed()
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is HomeEvent.RequestAccess -> when (event.access) {
                    StorageAccess.NEEDS_WRITE_PERMISSION ->
                        writePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    StorageAccess.NEEDS_ALL_FILES_ACCESS -> navigation.openSaveLocation()
                    StorageAccess.READY -> viewModel.refreshAccess()
                }
                HomeEvent.Queued -> if (
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && shouldAskForNotifications(context)
                ) {
                    notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }
    }

    val onPrimary: () -> Unit = {
        focus.clearFocus()
        when (state.decision.action) {
            HomeAction.PASTE -> {
                val copied = clipboard.read()
                if (copied.isNullOrBlank()) {
                    scope.launch { snackbar.showSnackbar(resources.getString(R.string.home_nothing_to_paste)) }
                } else {
                    viewModel.onTextReceived(copied)
                }
            }
            HomeAction.DOWNLOAD, HomeAction.ADD_TO_QUEUE -> viewModel.download()
            HomeAction.LOG_IN, HomeAction.LOG_IN_AGAIN -> navigation.openLogin()
            HomeAction.CHANGE_ENGINE -> navigation.openEngine(state.target?.type)
            HomeAction.ALLOW_ACCESS -> viewModel.requestAccess()
            HomeAction.VIEW_QUEUE -> navigation.openQueue()
        }
    }
    val onStep: (com.alphacorp.instaloader.core.model.DownloadJob, JobStep) -> Unit = { job, step ->
        when (step) {
            JobStep.RESUME, JobStep.RETRY -> viewModel.resume(job.id)
            JobStep.RETRY_FAILED -> viewModel.retryFailed(job)
            JobStep.LOG_IN, JobStep.CONFIRM_ACCOUNT -> navigation.openLogin()
            JobStep.CHANGE_ENGINE -> navigation.openEngine(job.target.type)
            JobStep.OPEN_STORAGE -> navigation.openSaveLocation()
            JobStep.OPEN_ADVANCED -> navigation.openAdvanced()
        }
    }

    Scaffold(
        topBar = { BrandStatusBar() },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        ScreenColumn(
            contentPadding = padding,
            scrollState = rememberScrollState(),
            header = {
                BrandHeader(
                    tagline = stringResource(R.string.home_tagline),
                    kinds = HEADER_KINDS
                        .filter { (type, _) -> state.capabilities?.supports(type) != false }
                        .map { (_, name) -> stringResource(name) },
                    action = {
                        AppIconButton(
                            icon = AppIcon.Person,
                            contentDescription = stringResource(
                                if (state.loggedIn) R.string.home_account else R.string.home_log_in,
                            ),
                            onClick = navigation.openLogin,
                        )
                    },
                )
            },
        ) {
            HeaderCard {
                Text(
                    text = stringResource(R.string.home_title),
                    modifier = Modifier
                        .padding(horizontal = Spacing.md)
                        .padding(top = Spacing.lg, bottom = Spacing.sm)
                        .semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                )
                LinkField(
                    value = viewModel.input,
                    onValueChange = viewModel::onInputChange,
                    onGo = { if (state.decision.enabled) onPrimary() },
                    onClear = viewModel::clearInput,
                    placeholder = stringResource(R.string.home_placeholder),
                    modifier = Modifier.padding(horizontal = Spacing.md),
                    error = if (state.showInputError) stringResource(R.string.home_not_recognised) else null,
                )
                state.target?.let { target ->
                    Spacer(Modifier.height(Spacing.xs))
                    TargetRow(
                        leading = if (target is DownloadTarget.Profile) {
                            TargetLeading.Avatar(state.preview?.avatarUrl)
                        } else {
                            TargetLeading.TypeIcon(target.type.icon())
                        },
                        headline = targetName(target, state.preview?.owner, state.preview?.title),
                        supporting = targetSupporting(target, state),
                        loading = state.lookup == Lookup.LOADING,
                    )
                    if (target is DownloadTarget.Profile || target is DownloadTarget.Hashtag) {
                        ChoicesRow(
                            summary = choicesSummary(state.choices, hashtag = target is DownloadTarget.Hashtag),
                            actionLabel = stringResource(R.string.home_change),
                            onClick = {
                                focus.clearFocus()
                                showChoices = true
                            },
                        )
                    }
                }
                state.decision.message?.let { message ->
                    HomeMessageBlock(
                        message = message,
                        state = state,
                        modifier = Modifier
                            .padding(horizontal = Spacing.md)
                            .padding(top = Spacing.xs),
                    )
                }
                Spacer(Modifier.height(if (state.target != null && state.decision.message == null) Spacing.xs else Spacing.lg))
            }
            PrimaryButton(
                label = primaryLabel(state.decision.action, clipboard.hasLink),
                onClick = onPrimary,
                modifier = Modifier.padding(horizontal = screenMargin(), vertical = Spacing.md),
                icon = primaryIcon(state.decision.action),
                enabled = state.decision.enabled,
            )

            val current = state.current
            AnimatedVisibility(visible = current != null) {
                if (current != null) {
                    NowCard(
                        name = jobName(current),
                        statusLine = if (state.pausedBy != null) {
                            stringResource(R.string.home_paused)
                        } else {
                            jobStatusLine(current)
                        },
                        fraction = current.counts.fraction.takeIf { current.status == JobStatus.RUNNING },
                        onCancel = { viewModel.cancel(current.id) },
                        onClick = navigation.openQueue,
                        modifier = Modifier
                            .padding(horizontal = screenMargin())
                            .padding(top = Spacing.lg),
                        note = if (state.waiting > 0) {
                            pluralStringResource(R.plurals.home_more_waiting, state.waiting, state.waiting)
                        } else {
                            null
                        },
                        showProgress = current.status != JobStatus.QUEUED,
                        cancelEnabled = current.status != JobStatus.STOPPING,
                    )
                }
            }

            if (state.recent.isNotEmpty()) {
                SectionHeader(
                    title = stringResource(R.string.home_recent),
                    modifier = Modifier.padding(top = Spacing.lg),
                    action = UiAction(stringResource(R.string.home_see_all), navigation.openHistory),
                )
                state.recent.forEach { job ->
                    JobRow(
                        job = job,
                        context = state.rowContext,
                        onClick = { navigation.openJob(job.id) },
                        onStep = { onStep(job, it) },
                    )
                }
            } else if (state.loaded && current == null && state.target == null) {
                FirstRunHint()
            }
            Spacer(Modifier.height(Spacing.md))
        }
    }

    val capabilities = state.capabilities
    val target = state.target
    if (showChoices && capabilities != null && target != null) {
        ChoicesSheet(
            choices = state.choices,
            capabilities = capabilities,
            engine = state.engine,
            loggedIn = state.loggedIn,
            hashtag = target is DownloadTarget.Hashtag,
            videosOff = state.videosOff,
            onChange = viewModel::setChoices,
            onDismiss = { showChoices = false },
        )
    }
}

@Composable
private fun FirstRunHint() {
    Column(
        Modifier
            .padding(horizontal = screenMargin())
            .padding(top = Spacing.sm),
    ) {
        Text(
            text = stringResource(R.string.home_empty),
            style = MaterialTheme.typography.bodyLarge,
        )
        Text(
            text = stringResource(R.string.home_tip),
            modifier = Modifier.padding(top = Spacing.xs),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun primaryLabel(action: HomeAction, copiedLink: Boolean): String = stringResource(
    when (action) {
        HomeAction.PASTE -> if (copiedLink) R.string.home_paste_copied else R.string.home_paste
        HomeAction.DOWNLOAD -> R.string.home_download
        HomeAction.ADD_TO_QUEUE -> R.string.home_add_to_queue
        HomeAction.LOG_IN -> R.string.home_log_in
        HomeAction.LOG_IN_AGAIN -> R.string.home_log_in_again
        HomeAction.CHANGE_ENGINE -> R.string.home_change_engine
        HomeAction.ALLOW_ACCESS -> R.string.home_allow_access
        HomeAction.VIEW_QUEUE -> R.string.home_view_queue
    },
)

private fun primaryIcon(action: HomeAction): AppIcon? = when (action) {
    HomeAction.PASTE -> AppIcon.ContentPaste
    HomeAction.DOWNLOAD, HomeAction.ADD_TO_QUEUE -> AppIcon.Download
    else -> null
}

@Composable
private fun targetSupporting(target: DownloadTarget, state: HomeUiState): String? {
    val lastDownload = state.lastDownloadedAt
    if (lastDownload != null) return stringResource(R.string.home_downloaded_before, shortTime(lastDownload))
    // Not next to a message that says the opposite.
    if (state.lookup == Lookup.FAILED && state.decision.message == null) return stringResource(R.string.home_no_preview)
    if (state.lookup == Lookup.LOADING && target is DownloadTarget.Link) return null
    val preview = state.preview
    val type = stringResource(typeName(target.type))
    return when {
        target !is DownloadTarget.Profile -> preview?.title?.takeIf { it.isNotBlank() } ?: type
        preview?.isPrivate == true -> stringResource(R.string.home_type_private, type)
        preview?.itemCount != null -> {
            val count = preview.itemCount ?: 0
            stringResource(
                R.string.home_type_count,
                type,
                pluralStringResource(R.plurals.home_posts, count, count),
            )
        }
        else -> type
    }
}

private fun typeName(type: TargetType): Int = when (type) {
    TargetType.PROFILE -> R.string.home_type_profile
    TargetType.POST -> R.string.home_type_post
    TargetType.REEL -> R.string.home_type_reel
    TargetType.STORY -> R.string.home_type_story
    TargetType.HIGHLIGHT -> R.string.home_type_highlight
    TargetType.HASHTAG -> R.string.home_type_hashtag
    TargetType.LINK -> R.string.home_type_link
}

private fun typePlural(type: TargetType): Int = when (type) {
    TargetType.PROFILE -> R.string.home_kind_profiles
    TargetType.POST -> R.string.home_kind_posts
    TargetType.REEL -> R.string.home_kind_reels
    TargetType.STORY -> R.string.home_kind_stories
    TargetType.HIGHLIGHT -> R.string.home_kind_highlights
    TargetType.HASHTAG -> R.string.home_kind_hashtags
    TargetType.LINK -> R.string.home_kind_links
}

@Composable
private fun HomeMessageBlock(message: HomeMessage, state: HomeUiState, modifier: Modifier) {
    val engine = state.engine.displayName
    val kind = stringResource(typePlural(state.target?.type ?: TargetType.POST))
    val me = (state.login as? LoginState.LoggedIn)?.username
    val (icon, title, body) = when (message) {
        HomeMessage.UNSUPPORTED -> Triple(
            AppIcon.Info,
            stringResource(R.string.home_unsupported_title, engine, kind),
            stringResource(R.string.home_unsupported_body),
        )
        HomeMessage.LOGIN_EXPIRED -> Triple(
            AppIcon.Lock,
            stringResource(R.string.home_expired_title),
            stringResource(R.string.home_expired_body),
        )
        HomeMessage.NEEDS_LOGIN -> Triple(
            AppIcon.Lock,
            stringResource(R.string.home_needs_login_title, engine),
            stringResource(R.string.home_needs_login_body),
        )
        HomeMessage.PRIVATE_LOGGED_OUT -> Triple(
            AppIcon.Lock,
            stringResource(R.string.home_private_title),
            stringResource(R.string.home_private_logged_out),
        )
        HomeMessage.PRIVATE_NOT_FOLLOWING -> Triple(
            AppIcon.Lock,
            stringResource(R.string.home_private_title),
            if (me != null) {
                stringResource(R.string.home_private_not_following, me)
            } else {
                stringResource(R.string.home_private_not_following_unknown)
            },
        )
        HomeMessage.STORAGE_ACCESS -> Triple(
            AppIcon.FolderOpen,
            stringResource(R.string.home_storage_title),
            stringResource(R.string.home_storage_body),
        )
        HomeMessage.ALREADY_QUEUED -> Triple(
            AppIcon.Schedule,
            stringResource(R.string.home_already_title),
            stringResource(R.string.home_already_body),
        )
        HomeMessage.OFFLINE -> Triple(
            AppIcon.WifiOff,
            stringResource(R.string.home_offline_title),
            stringResource(R.string.home_offline_body),
        )
        HomeMessage.RATE_LIMITED -> Triple(
            AppIcon.Schedule,
            stringResource(R.string.home_limited_title),
            stringResource(R.string.home_limited_body),
        )
    }
    MessageBlock(icon = icon, title = title, body = body, modifier = modifier)
}

private fun Context.openAppSettings() {
    try {
        startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
        )
    } catch (_: ActivityNotFoundException) {
        // Every Android has this page; nothing sensible is left to offer without it.
    }
}

/** Asks once, right after the first download, and never again. */
private fun shouldAskForNotifications(context: Context): Boolean {
    if (NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
    val prefs = context.getSharedPreferences("home", Context.MODE_PRIVATE)
    if (prefs.getBoolean(KEY_ASKED_NOTIFICATIONS, false)) return false
    prefs.edit { putBoolean(KEY_ASKED_NOTIFICATIONS, true) }
    return true
}

private const val KEY_ASKED_NOTIFICATIONS = "asked_notifications"
/** What the header says the app can download. Highlights are left out so the rest fits on one line. */
private val HEADER_KINDS = listOf(
    TargetType.PROFILE to R.string.home_header_profiles,
    TargetType.POST to R.string.home_header_posts,
    TargetType.REEL to R.string.home_header_reels,
    TargetType.STORY to R.string.home_header_stories,
    TargetType.HASHTAG to R.string.home_header_hashtags,
)
