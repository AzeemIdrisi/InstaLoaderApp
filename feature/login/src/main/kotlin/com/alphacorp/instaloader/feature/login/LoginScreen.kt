package com.alphacorp.instaloader.feature.login

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.alphacorp.instaloader.core.designsystem.component.AppTopBar
import com.alphacorp.instaloader.core.designsystem.component.ConfirmDialog
import com.alphacorp.instaloader.core.designsystem.component.MediaThumb
import com.alphacorp.instaloader.core.designsystem.component.NoticeRow
import com.alphacorp.instaloader.core.designsystem.component.PrimaryButton
import com.alphacorp.instaloader.core.designsystem.component.ScreenColumn
import com.alphacorp.instaloader.core.designsystem.component.SettingsRow
import com.alphacorp.instaloader.core.designsystem.component.StatusTone
import com.alphacorp.instaloader.core.designsystem.component.TextAction
import com.alphacorp.instaloader.core.designsystem.component.ThumbShape
import com.alphacorp.instaloader.core.designsystem.component.screenMargin
import com.alphacorp.instaloader.core.designsystem.icon.AppIcon
import com.alphacorp.instaloader.core.designsystem.theme.Spacing
import com.alphacorp.instaloader.core.model.LoginState

@Composable
fun LoginScreen(
    onBack: () -> Unit,
    /** Told whether Instagram's page needs the whole window. */
    onFullScreen: (Boolean) -> Unit,
    viewModel: LoginViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var askLogOut by rememberSaveable { mutableStateOf(false) }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importFile(uri)
    }
    val saveFailed = stringResource(R.string.login_save_failed)
    val rejected = stringResource(R.string.login_rejected)
    LaunchedEffect(state.saveFailed, state.rejected) {
        if (state.saveFailed || state.rejected) {
            snackbar.showSnackbar(if (state.rejected) rejected else saveFailed)
            viewModel.messageShown()
        }
    }
    DisposableEffect(state.webOpen) {
        onFullScreen(state.webOpen)
        onDispose { onFullScreen(false) }
    }
    val useFile: () -> Unit = {
        try {
            // Exported files arrive with all sorts of types, so none is ruled out here.
            filePicker.launch(arrayOf("*/*"))
        } catch (_: ActivityNotFoundException) {
            // No document picker on this phone: the web login remains.
        }
    }

    if (state.webOpen) {
        LoginWebPage(finishing = state.finishing, onPageShown = viewModel::onPageShown, onClose = viewModel::closeWeb)
        return
    }

    Scaffold(
        topBar = { AppTopBar(stringResource(R.string.login_title), onBack = onBack) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        ScreenColumn(contentPadding = padding, scrollState = rememberScrollState()) {
            if (!state.loaded) return@ScreenColumn
            when (val login = state.login) {
                LoginState.LoggedOut -> LoggedOut(
                    busy = state.finishing,
                    onLogIn = viewModel::openWeb,
                    onUseFile = useFile,
                )
                is LoginState.LoggedIn -> Account(
                    name = login.username,
                    avatarUrl = login.avatarUrl,
                    status = when {
                        state.checking -> stringResource(R.string.login_checking)
                        state.checkFailed -> stringResource(R.string.login_check_failed)
                        else -> stringResource(R.string.login_logged_in)
                    },
                    expired = false,
                    onLogIn = viewModel::openWeb,
                    onLogOut = { askLogOut = true },
                    onUseFile = useFile,
                    busy = state.finishing,
                )
                is LoginState.Expired -> Account(
                    name = login.username,
                    avatarUrl = null,
                    status = stringResource(R.string.login_expired),
                    expired = true,
                    onLogIn = viewModel::openWeb,
                    onLogOut = { askLogOut = true },
                    onUseFile = useFile,
                    busy = state.finishing,
                )
            }
        }
    }

    if (askLogOut) {
        ConfirmDialog(
            title = stringResource(R.string.login_out_title),
            body = stringResource(R.string.login_out_body),
            confirmLabel = stringResource(R.string.login_out),
            onConfirm = {
                askLogOut = false
                viewModel.logOut()
            },
            onDismiss = { askLogOut = false },
            destructive = true,
        )
    }
    state.fileProblem?.let { problem ->
        ConfirmDialog(
            title = stringResource(
                when (problem) {
                    FileProblem.NOT_READABLE -> R.string.login_file_unreadable_title
                    FileProblem.NO_LOGIN -> R.string.login_file_empty_title
                    FileProblem.EXPIRED -> R.string.login_file_expired_title
                },
            ),
            body = stringResource(
                when (problem) {
                    FileProblem.NOT_READABLE -> R.string.login_file_unreadable_body
                    FileProblem.NO_LOGIN -> R.string.login_file_empty_body
                    FileProblem.EXPIRED -> R.string.login_file_expired_body
                },
            ),
            confirmLabel = stringResource(R.string.login_choose_file),
            onConfirm = {
                viewModel.dismissFileProblem()
                useFile()
            },
            onDismiss = viewModel::dismissFileProblem,
        )
    }
}

@Composable
private fun LoggedOut(busy: Boolean, onLogIn: () -> Unit, onUseFile: () -> Unit) {
    Column(Modifier.padding(horizontal = screenMargin(), vertical = Spacing.md)) {
        Text(
            text = stringResource(R.string.login_headline),
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineSmall,
        )
        Text(
            text = stringResource(R.string.login_why),
            modifier = Modifier.padding(top = Spacing.xs),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyLarge,
        )
    }
    NoticeRow(AppIcon.Shield, stringResource(R.string.login_privacy))
    // Last before the button, so it is read before acting.
    NoticeRow(AppIcon.Warning, stringResource(R.string.login_risk), tone = StatusTone.ERROR)
    PrimaryButton(
        label = stringResource(R.string.login_button),
        onClick = onLogIn,
        modifier = Modifier
            .padding(horizontal = screenMargin())
            .padding(top = Spacing.lg),
        enabled = !busy,
        loading = busy,
    )
    TextAction(
        label = stringResource(if (busy) R.string.login_checking_file else R.string.login_use_file),
        onClick = onUseFile,
        modifier = Modifier.fillMaxWidth().padding(horizontal = screenMargin(), vertical = Spacing.xs),
        enabled = !busy,
    )
}

@Composable
private fun Account(
    name: String?,
    avatarUrl: String?,
    status: String,
    expired: Boolean,
    onLogIn: () -> Unit,
    onLogOut: () -> Unit,
    onUseFile: () -> Unit,
    busy: Boolean,
) {
    Row(
        modifier = Modifier
            .padding(horizontal = screenMargin(), vertical = Spacing.md)
            .semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MediaThumb(avatarUrl, shape = ThumbShape.CIRCLE, placeholder = AppIcon.Person)
        Column {
            Text(
                text = if (name != null) {
                    stringResource(R.string.login_username, name)
                } else {
                    stringResource(R.string.login_unnamed)
                },
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                text = status,
                color = if (expired) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
    if (expired) {
        PrimaryButton(
            label = stringResource(R.string.login_again),
            onClick = onLogIn,
            modifier = Modifier.padding(horizontal = screenMargin(), vertical = Spacing.xs),
        )
    } else {
        SettingsRow(title = stringResource(R.string.login_switch), onClick = onLogIn)
    }
    SettingsRow(
        title = stringResource(if (busy) R.string.login_checking_file else R.string.login_use_file),
        onClick = onUseFile,
        enabled = !busy,
    )
    SettingsRow(title = stringResource(R.string.login_out), onClick = onLogOut, destructive = true)
    NoticeRow(AppIcon.Warning, stringResource(R.string.login_risk), Modifier.padding(top = Spacing.md))
}
