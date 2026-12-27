package com.alphacorp.instaloader.feature.settings

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.app.NotificationManagerCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.alphacorp.instaloader.core.designsystem.component.AppTopBar
import com.alphacorp.instaloader.core.designsystem.component.ScreenColumn
import com.alphacorp.instaloader.core.designsystem.component.SettingsRow
import com.alphacorp.instaloader.core.designsystem.icon.AppIcon
import com.alphacorp.instaloader.core.designsystem.theme.Spacing
import com.alphacorp.instaloader.core.model.LoginState
import com.alphacorp.instaloader.core.model.ThemeMode
import com.alphacorp.instaloader.core.storage.StorageAccess

data class SettingsNavigation(
    val openEngine: () -> Unit,
    val openLogin: () -> Unit,
    val openSaveLocation: () -> Unit,
    val openFiles: () -> Unit,
    val openAppearance: () -> Unit,
    val openAdvanced: () -> Unit,
    val openAbout: () -> Unit,
)

@Composable
fun SettingsScreen(
    navigation: SettingsNavigation,
    viewModel: SettingsViewModel = hiltViewModel(),
    storageModel: SaveLocationViewModel = hiltViewModel(),
    engineModel: EngineViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val storage by storageModel.state.collectAsStateWithLifecycle()
    val engines by engineModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var notificationsOn by remember {
        mutableStateOf(NotificationManagerCompat.from(context).areNotificationsEnabled())
    }
    LifecycleResumeEffect(Unit) {
        notificationsOn = NotificationManagerCompat.from(context).areNotificationsEnabled()
        storageModel.refresh()
        onPauseOrDispose {}
    }

    SettingsPage(stringResource(R.string.set_title), onBack = null) {
        if (!state.loaded) return@SettingsPage
        val settings = state.settings
        SettingsRow(
            title = stringResource(R.string.set_engine),
            onClick = navigation.openEngine,
            value = when {
                engines.restartPending -> stringResource(R.string.set_engine_restart)
                engines.engines.any { it.update?.available != null } ->
                    stringResource(R.string.set_engine_update, settings.engine.displayName)
                else -> settings.engine.displayName
            },
            leadingIcon = AppIcon.Download,
        )
        val login = state.login
        val loggedInAs = (login as? LoginState.LoggedIn)?.username
        SettingsRow(
            title = stringResource(R.string.set_account),
            onClick = navigation.openLogin,
            value = when {
                login is LoginState.LoggedOut -> stringResource(R.string.set_logged_out)
                login is LoginState.Expired -> stringResource(R.string.set_login_expired)
                loggedInAs != null -> stringResource(R.string.set_username, loggedInAs)
                else -> stringResource(R.string.set_logged_in)
            },
            leadingIcon = AppIcon.Person,
            valueIsError = login is LoginState.Expired,
        )
        SettingsRow(
            title = stringResource(R.string.set_location),
            onClick = navigation.openSaveLocation,
            value = if (storage.access == StorageAccess.NEEDS_ALL_FILES_ACCESS) {
                stringResource(R.string.set_access_needed)
            } else {
                storage.display
            },
            leadingIcon = AppIcon.FolderOpen,
            valueIsError = storage.access == StorageAccess.NEEDS_ALL_FILES_ACCESS,
        )
        SettingsRow(
            title = stringResource(R.string.set_files),
            onClick = navigation.openFiles,
            value = stringResource(
                when {
                    settings.options.photos && settings.options.videos -> R.string.set_photos_videos
                    settings.options.photos -> R.string.set_photos_only
                    else -> R.string.set_videos_only
                },
            ),
            leadingIcon = AppIcon.Image,
        )
        SettingsRow(
            title = stringResource(R.string.set_notifications),
            onClick = { context.openNotificationSettings() },
            value = stringResource(if (notificationsOn) R.string.set_on else R.string.set_off),
            leadingIcon = AppIcon.Info,
        )
        SettingsRow(
            title = stringResource(R.string.set_appearance),
            onClick = navigation.openAppearance,
            value = stringResource(themeName(settings.theme)),
            leadingIcon = AppIcon.Highlight,
        )
        HorizontalDivider(Modifier.padding(vertical = Spacing.xs))
        SettingsRow(
            title = stringResource(R.string.set_advanced),
            onClick = navigation.openAdvanced,
            value = stringResource(R.string.set_advanced_value),
            leadingIcon = AppIcon.Settings,
        )
        SettingsRow(
            title = stringResource(R.string.set_about),
            onClick = navigation.openAbout,
            value = stringResource(R.string.set_version, context.appVersion()),
            leadingIcon = AppIcon.Shield,
        )
        DeveloperCredits()
    }
}

internal fun themeName(mode: ThemeMode): Int = when (mode) {
    ThemeMode.SYSTEM -> R.string.set_theme_system
    ThemeMode.LIGHT -> R.string.set_theme_light
    ThemeMode.DARK -> R.string.set_theme_dark
}

/** Frame of every settings page: title, scrolling column, snackbar. */
@Composable
internal fun SettingsPage(
    title: String,
    onBack: (() -> Unit)?,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    content: @Composable ColumnScope.() -> Unit,
) {
    Scaffold(
        topBar = { AppTopBar(title = title, onBack = onBack) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        ScreenColumn(contentPadding = padding, scrollState = rememberScrollState(), content = content)
    }
}
