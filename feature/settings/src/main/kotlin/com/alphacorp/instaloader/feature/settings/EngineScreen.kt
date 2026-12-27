package com.alphacorp.instaloader.feature.settings

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.alphacorp.instaloader.core.designsystem.component.ConfirmDialog
import com.alphacorp.instaloader.core.designsystem.component.InlineProgress
import com.alphacorp.instaloader.core.designsystem.component.MessageBlock
import com.alphacorp.instaloader.core.designsystem.component.PrimaryButton
import com.alphacorp.instaloader.core.designsystem.component.RadioRow
import com.alphacorp.instaloader.core.designsystem.component.SecondaryButton
import com.alphacorp.instaloader.core.designsystem.component.SettingsRow
import com.alphacorp.instaloader.core.designsystem.component.screenMargin
import com.alphacorp.instaloader.core.designsystem.icon.AppIcon
import com.alphacorp.instaloader.core.designsystem.theme.Spacing
import com.alphacorp.instaloader.core.model.EngineId
import com.alphacorp.instaloader.core.model.TargetType
import com.alphacorp.instaloader.core.python.UpdateResult
import kotlin.system.exitProcess

/** @param forTarget the kind of link that has to work, when Home sent the user here. */
@Composable
fun EngineScreen(
    forTarget: TargetType?,
    onBack: () -> Unit,
    viewModel: EngineViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    var askReset by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it.text(context))
            viewModel.messageShown()
        }
    }

    SettingsPage(stringResource(R.string.set_engine), onBack, snackbar) {
        Text(
            text = if (forTarget != null) {
                stringResource(R.string.set_engine_for, stringResource(targetPlural(forTarget)))
            } else {
                stringResource(R.string.set_engine_intro)
            },
            modifier = Modifier.padding(horizontal = screenMargin(), vertical = Spacing.xs),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )

        state.engines.forEach { engine ->
            val works = forTarget == null || engine.capabilities.supports(forTarget)
            val update = engine.update
            RadioRow(
                title = engine.id.displayName,
                selected = engine.id == state.selected,
                onClick = { viewModel.select(engine.id) },
                supporting = listOfNotNull(
                    stringResource(engineSummary(engine.id)),
                    update?.installed?.let { stringResource(R.string.set_version, it.version) },
                ).joinToString("\n"),
                trailingLabel = when {
                    forTarget == null -> null
                    works -> stringResource(R.string.set_works_with_link)
                    else -> stringResource(R.string.set_cannot_download, stringResource(targetPlural(forTarget)))
                },
                below = when {
                    state.updating == engine.id -> {
                        {
                            Column(Modifier.padding(vertical = Spacing.xs)) {
                                Text(
                                    text = stringResource(R.string.set_updating),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                InlineProgress(null, Modifier.padding(top = Spacing.xs))
                            }
                        }
                    }
                    update?.available != null && !update.restartPending -> {
                        {
                            SecondaryButton(
                                label = stringResource(R.string.set_update_to, update.available.orEmpty()),
                                onClick = { viewModel.update(engine.id) },
                                enabled = state.updating == null && !state.checking,
                            )
                        }
                    }
                    update?.needsNewerApp == true -> {
                        {
                            Text(
                                text = stringResource(R.string.set_needs_newer_app),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                    else -> null
                },
            )
        }

        if (state.restartPending) {
            Column(Modifier.padding(horizontal = screenMargin(), vertical = Spacing.md)) {
                MessageBlock(
                    icon = AppIcon.Refresh,
                    title = stringResource(R.string.set_restart_title),
                    body = stringResource(
                        if (state.queueBusy) R.string.set_restart_busy else R.string.set_restart_body,
                    ),
                )
                PrimaryButton(
                    label = stringResource(R.string.set_restart_now),
                    onClick = { context.restartApp() },
                    modifier = Modifier.padding(top = Spacing.sm),
                    enabled = !state.queueBusy,
                )
            }
        }

        HorizontalDivider(Modifier.fillMaxWidth().padding(vertical = Spacing.xs))
        SettingsRow(
            title = stringResource(R.string.set_check_updates),
            onClick = viewModel::check,
            value = stringResource(if (state.checking) R.string.set_checking else R.string.set_check_updates_value),
            enabled = !state.checking && state.updating == null,
        )
        SettingsRow(
            title = stringResource(R.string.set_reset_engines),
            onClick = { askReset = true },
            value = stringResource(
                if (state.canReset) R.string.set_reset_engines_value else R.string.set_nothing_to_reset,
            ),
            enabled = state.canReset && state.updating == null,
        )
    }

    if (askReset) {
        ConfirmDialog(
            title = stringResource(R.string.set_reset_engines_title),
            body = stringResource(R.string.set_reset_engines_body),
            confirmLabel = stringResource(R.string.set_reset),
            onConfirm = {
                askReset = false
                viewModel.reset()
            },
            onDismiss = { askReset = false },
        )
    }
}

private fun engineSummary(engine: EngineId): Int = when (engine) {
    EngineId.INSTALOADER -> R.string.set_engine_instaloader
    EngineId.GALLERY_DL -> R.string.set_engine_gallery_dl
    EngineId.YT_DLP -> R.string.set_engine_yt_dlp
}

private fun targetPlural(type: TargetType): Int = when (type) {
    TargetType.PROFILE -> R.string.set_kind_profiles
    TargetType.POST -> R.string.set_kind_posts
    TargetType.REEL -> R.string.set_kind_reels
    TargetType.STORY -> R.string.set_kind_stories
    TargetType.HIGHLIGHT -> R.string.set_kind_highlights
    TargetType.HASHTAG -> R.string.set_kind_hashtags
    TargetType.LINK -> R.string.set_kind_links
}

private fun EngineMessage.text(context: Context): String = when (this) {
    EngineMessage.UpToDate -> context.getString(R.string.set_msg_up_to_date)
    is EngineMessage.UpdatesFound -> context.resources.getQuantityString(R.plurals.set_msg_updates, count, count)
    EngineMessage.WasReset -> context.getString(R.string.set_msg_reset)
    EngineMessage.WasResetNow -> context.getString(R.string.set_msg_reset_now)
    is EngineMessage.Result -> when (val r = result) {
        is UpdateResult.Installed -> context.getString(R.string.set_msg_installed, r.version)
        UpdateResult.Offline -> context.getString(R.string.set_msg_offline)
        UpdateResult.PyPiUnreachable -> context.getString(R.string.set_msg_unreachable)
        UpdateResult.HashMismatch -> context.getString(R.string.set_msg_hash)
        UpdateResult.NeedsNewerApp -> context.getString(R.string.set_needs_newer_app)
        is UpdateResult.Failed -> context.getString(R.string.set_msg_failed)
    }
}

/** Python cannot swap a loaded package, so a new engine version needs a fresh process. */
private fun Context.restartApp() {
    val launch = packageManager.getLaunchIntentForPackage(packageName)?.component ?: return
    startActivity(Intent.makeRestartActivityTask(launch))
    exitProcess(0)
}
