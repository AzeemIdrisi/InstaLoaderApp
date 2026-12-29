package com.alphacorp.instaloader.feature.settings

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.alphacorp.instaloader.core.designsystem.component.ConfirmDialog
import com.alphacorp.instaloader.core.designsystem.component.MessageBlock
import com.alphacorp.instaloader.core.designsystem.component.NoticeRow
import com.alphacorp.instaloader.core.designsystem.component.PrimaryButton
import com.alphacorp.instaloader.core.designsystem.component.RadioRow
import com.alphacorp.instaloader.core.designsystem.component.SectionHeader
import com.alphacorp.instaloader.core.designsystem.component.SettingsRow
import com.alphacorp.instaloader.core.designsystem.component.SwitchRow
import com.alphacorp.instaloader.core.designsystem.component.TextAction
import com.alphacorp.instaloader.core.designsystem.component.ValueDialog
import com.alphacorp.instaloader.core.designsystem.component.screenMargin
import com.alphacorp.instaloader.core.designsystem.icon.AppIcon
import com.alphacorp.instaloader.core.designsystem.theme.Sizes
import com.alphacorp.instaloader.core.designsystem.theme.Spacing
import com.alphacorp.instaloader.core.designsystem.theme.themeSwatch
import com.alphacorp.instaloader.core.model.AppSettings
import com.alphacorp.instaloader.core.model.DownloadOptions
import com.alphacorp.instaloader.core.model.ThemeMode
import com.alphacorp.instaloader.core.storage.StorageAccess
import kotlinx.coroutines.launch

@Composable
fun SaveLocationScreen(
    onBack: () -> Unit,
    viewModel: SaveLocationViewModel = hiltViewModel(),
    settingsModel: SettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val settings by settingsModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) viewModel.onFolderPicked(uri)
    }
    val writePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        // Refused for good, Android no longer asks; the app's own page is where it can be allowed.
        if (granted) viewModel.refresh() else context.openAppSettings()
    }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val noPicker = stringResource(R.string.set_no_picker)
    val pick: () -> Unit = {
        try {
            picker.launch(null)
        } catch (_: ActivityNotFoundException) {
            scope.launch { snackbar.showSnackbar(noPicker) }
        }
    }
    LifecycleResumeEffect(Unit) {
        viewModel.refresh()
        onPauseOrDispose {}
    }

    SettingsPage(stringResource(R.string.set_location), onBack, snackbar) {
        RadioRow(
            title = stringResource(R.string.set_default_folder),
            selected = state.customFolder == null || !state.customFolderSupported,
            onClick = viewModel::useDefault,
            supporting = stringResource(R.string.set_default_folder_note),
        )
        RadioRow(
            title = stringResource(R.string.set_other_folder),
            selected = state.customFolder != null && state.customFolderSupported,
            onClick = pick,
            supporting = when {
                !state.customFolderSupported -> stringResource(R.string.set_other_folder_android_10)
                state.customFolder != null -> state.display
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> stringResource(R.string.set_other_folder_note)
                else -> stringResource(R.string.set_other_folder_note_old)
            },
            enabled = state.customFolderSupported,
        )
        if (state.access != StorageAccess.READY) {
            val allFiles = state.access == StorageAccess.NEEDS_ALL_FILES_ACCESS
            Column(Modifier.padding(horizontal = screenMargin(), vertical = Spacing.xs)) {
                MessageBlock(
                    icon = AppIcon.FolderOpen,
                    title = stringResource(if (allFiles) R.string.set_access_title else R.string.set_write_title),
                    body = stringResource(R.string.set_access_body),
                )
                PrimaryButton(
                    label = stringResource(R.string.set_allow_access),
                    onClick = {
                        if (allFiles) {
                            viewModel.allFilesAccessIntent()?.let(context::tryOpen)
                        } else {
                            writePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        }
                    },
                    modifier = Modifier.padding(top = Spacing.sm),
                )
            }
        }
        if (state.lowSpace) NoticeRow(AppIcon.Warning, stringResource(R.string.set_low_space))

        val options = settings.settings.options
        SectionHeader(stringResource(R.string.set_folders), Modifier.padding(top = Spacing.md))
        RadioRow(
            title = stringResource(R.string.set_folder_per_account),
            selected = options.folderTemplate == DownloadOptions.FOLDER_PER_ACCOUNT,
            onClick = {
                settingsModel.updateOptions { it.copy(folderTemplate = DownloadOptions.FOLDER_PER_ACCOUNT) }
            },
        )
        RadioRow(
            title = stringResource(R.string.set_folder_single),
            selected = options.folderTemplate == DownloadOptions.FOLDER_SINGLE,
            onClick = { settingsModel.updateOptions { it.copy(folderTemplate = DownloadOptions.FOLDER_SINGLE) } },
        )

        SectionHeader(stringResource(R.string.set_file_names), Modifier.padding(top = Spacing.md))
        FileNamePreset.entries.forEach { preset ->
            RadioRow(
                title = stringResource(
                    when (preset) {
                        FileNamePreset.DATE_TIME -> R.string.set_name_date
                        FileNamePreset.ACCOUNT_DATE -> R.string.set_name_account
                    },
                ),
                selected = fileNamePreset(options.fileTemplate) == preset,
                onClick = { settingsModel.updateOptions { it.copy(fileTemplate = preset.template) } },
                supporting = fileExample(preset.template),
            )
        }
        if (fileNamePreset(options.fileTemplate) == null) {
            RadioRow(
                title = stringResource(R.string.set_name_custom),
                selected = true,
                onClick = {},
                supporting = fileExample(options.fileTemplate),
            )
        }
    }

    state.rejectedFolder?.let { folder ->
        ConfirmDialog(
            title = stringResource(R.string.set_rejected_title, folder),
            body = stringResource(R.string.set_rejected_body),
            confirmLabel = stringResource(R.string.set_choose_another),
            onConfirm = {
                viewModel.dismissRejection()
                pick()
            },
            onDismiss = viewModel::dismissRejection,
        )
    }
}

@Composable
fun FilesScreen(onBack: () -> Unit, viewModel: SettingsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val options = state.settings.options
    val engine = state.settings.engine
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val needOne = stringResource(R.string.set_need_one)
    val unavailable = stringResource(R.string.set_not_available, engine.displayName)

    SettingsPage(stringResource(R.string.set_files), onBack, snackbar) {
        val photosWork = engine.honours(EngineOption.PHOTOS)
        SwitchRow(
            title = stringResource(R.string.set_photos),
            checked = options.photos && photosWork,
            onCheckedChange = { on ->
                if (!on && !options.videos) {
                    scope.launch { snackbar.showSnackbar(needOne) }
                } else {
                    viewModel.updateOptions { it.copy(photos = on) }
                }
            },
            supporting = if (photosWork) null else unavailable,
            enabled = photosWork,
        )
        SwitchRow(
            title = stringResource(R.string.set_videos),
            checked = options.videos,
            onCheckedChange = { on ->
                // With an engine that ignores photos, videos are all there is.
                if (!on && !(options.photos && photosWork)) {
                    scope.launch { snackbar.showSnackbar(needOne) }
                } else {
                    viewModel.updateOptions { it.copy(videos = on) }
                }
            },
        )
        SwitchRow(
            title = stringResource(R.string.set_profile_picture),
            checked = options.profilePicture && photosWork,
            onCheckedChange = { on -> viewModel.updateOptions { it.copy(profilePicture = on) } },
            supporting = if (photosWork) stringResource(R.string.set_profile_picture_note) else unavailable,
            enabled = photosWork,
        )
        SectionHeader(stringResource(R.string.set_extras), Modifier.padding(top = Spacing.md))
        ExtraSwitch(
            R.string.set_captions, R.string.set_captions_note, options.captions,
            engine.honours(EngineOption.CAPTIONS), unavailable,
        ) { on -> viewModel.updateOptions { it.copy(captions = on) } }
        ExtraSwitch(
            R.string.set_comments, R.string.set_comments_note, options.comments,
            engine.honours(EngineOption.COMMENTS), unavailable,
        ) { on -> viewModel.updateOptions { it.copy(comments = on) } }
        ExtraSwitch(
            R.string.set_geotags, R.string.set_geotags_note, options.geotags,
            engine.honours(EngineOption.LOCATION), unavailable,
        ) { on -> viewModel.updateOptions { it.copy(geotags = on) } }
        ExtraSwitch(
            R.string.set_metadata, R.string.set_metadata_note, options.metadata,
            engine.honours(EngineOption.POST_DETAILS), unavailable,
        ) { on -> viewModel.updateOptions { it.copy(metadata = on) } }
        ExtraSwitch(
            R.string.set_thumbnails, R.string.set_thumbnails_note, options.videoThumbnails, true, unavailable,
        ) { on -> viewModel.updateOptions { it.copy(videoThumbnails = on) } }
    }
}

@Composable
private fun ExtraSwitch(
    title: Int,
    note: Int,
    checked: Boolean,
    available: Boolean,
    unavailableText: String,
    onChange: (Boolean) -> Unit,
) {
    SwitchRow(
        title = stringResource(title),
        checked = checked && available,
        onCheckedChange = onChange,
        supporting = if (available) stringResource(note) else unavailableText,
        enabled = available,
    )
}

@Composable
fun AppearanceScreen(onBack: () -> Unit, viewModel: SettingsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    SettingsPage(stringResource(R.string.set_appearance), onBack) {
        SectionHeader(stringResource(R.string.set_theme))
        ThemeMode.entries.forEach { mode ->
            RadioRow(
                title = stringResource(themeName(mode)),
                selected = state.settings.theme == mode,
                onClick = { viewModel.update { it.copy(theme = mode) } },
            )
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            SectionHeader(stringResource(R.string.set_colors), Modifier.padding(top = Spacing.md))
            ColorChoice(R.string.set_colors_app, R.string.set_colors_app_note, dynamic = false, state.settings, viewModel)
            ColorChoice(
                R.string.set_colors_wallpaper, R.string.set_colors_wallpaper_note, dynamic = true, state.settings, viewModel,
            )
        }
    }
}

/** One source of colours, with the colours it gives right now. */
@Composable
private fun ColorChoice(title: Int, note: Int, dynamic: Boolean, settings: AppSettings, viewModel: SettingsViewModel) {
    RadioRow(
        title = stringResource(title),
        selected = settings.dynamicColor == dynamic,
        onClick = { viewModel.update { it.copy(dynamicColor = dynamic) } },
        supporting = stringResource(note),
        below = {
            Row(Modifier.padding(top = Spacing.xs), horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                themeSwatch(dynamic).forEach { color ->
                    Box(Modifier.size(Sizes.icon).clip(CircleShape).background(color))
                }
            }
        },
    )
}

private enum class Editing { FOLDER, FILE, RETRIES, TIMEOUT, USER_AGENT, POST_FILTER, STORY_FILTER, RESET }

@Composable
fun AdvancedScreen(onBack: () -> Unit, viewModel: SettingsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val options = state.settings.options
    val engine = state.settings.engine
    var editing by rememberSaveable { mutableStateOf<Editing?>(null) }
    val done = { editing = null }

    SettingsPage(stringResource(R.string.set_advanced), onBack) {
        Text(
            text = stringResource(R.string.set_advanced_intro),
            modifier = Modifier.padding(horizontal = screenMargin(), vertical = Spacing.xs),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
        SwitchRow(
            title = stringResource(R.string.set_stop_at_saved),
            checked = options.stopAtSaved,
            onCheckedChange = { on -> viewModel.updateOptions { it.copy(stopAtSaved = on) } },
            supporting = stringResource(R.string.set_stop_at_saved_note),
        )
        SectionHeader(stringResource(R.string.set_names), Modifier.padding(top = Spacing.md))
        SettingsRow(
            title = stringResource(R.string.set_folder_name),
            onClick = { editing = Editing.FOLDER },
            value = options.folderTemplate.ifEmpty { stringResource(R.string.set_folder_single) },
        )
        SettingsRow(
            title = stringResource(R.string.set_file_name),
            onClick = { editing = Editing.FILE },
            value = options.fileTemplate,
        )
        SectionHeader(stringResource(R.string.set_filters), Modifier.padding(top = Spacing.md))
        val filtersWork = engine.honours(EngineOption.FILTERS)
        val none = stringResource(R.string.set_none)
        SettingsRow(
            title = stringResource(R.string.set_post_filter),
            onClick = { editing = Editing.POST_FILTER },
            value = options.postFilter.takeIf { filtersWork && it.isNotBlank() }
                ?: if (filtersWork) none else stringResource(R.string.set_not_available, engine.displayName),
            enabled = filtersWork,
        )
        SettingsRow(
            title = stringResource(R.string.set_story_filter),
            onClick = { editing = Editing.STORY_FILTER },
            value = options.storyFilter.takeIf { filtersWork && it.isNotBlank() }
                ?: if (filtersWork) none else stringResource(R.string.set_not_available, engine.displayName),
            enabled = filtersWork,
        )
        SectionHeader(stringResource(R.string.set_network), Modifier.padding(top = Spacing.md))
        SettingsRow(
            title = stringResource(R.string.set_retries),
            onClick = { editing = Editing.RETRIES },
            value = options.maxAttempts.toString(),
        )
        SettingsRow(
            title = stringResource(R.string.set_timeout),
            onClick = { editing = Editing.TIMEOUT },
            value = stringResource(R.string.set_seconds, options.timeoutSeconds),
        )
        SettingsRow(
            title = stringResource(R.string.set_user_agent),
            onClick = { editing = Editing.USER_AGENT },
            value = options.userAgent.ifBlank { stringResource(R.string.set_default) },
        )
        TextAction(
            label = stringResource(R.string.set_reset_all),
            onClick = { editing = Editing.RESET },
            modifier = Modifier.padding(horizontal = Spacing.xxs, vertical = Spacing.md),
            destructive = true,
        )
    }

    when (editing) {
        Editing.FOLDER -> TemplateDialog(
            R.string.set_folder_name, R.string.set_folder_help, options.folderTemplate, ::checkFolderTemplate,
            example = { it.replace("{target}", "natgeo") }, onDismiss = done,
        ) { value ->
            viewModel.updateOptions { it.copy(folderTemplate = value.trim().trim('/')) }
            done()
        }
        Editing.FILE -> TemplateDialog(
            R.string.set_file_name, R.string.set_file_help, options.fileTemplate, ::checkFileTemplate,
            example = ::fileExample, onDismiss = done,
        ) { value ->
            viewModel.updateOptions { it.copy(fileTemplate = value.trim()) }
            done()
        }
        Editing.RETRIES -> NumberDialog(R.string.set_retries, options.maxAttempts, 1..10, done) { value ->
            viewModel.updateOptions { it.copy(maxAttempts = value) }
            done()
        }
        Editing.TIMEOUT -> NumberDialog(R.string.set_timeout, options.timeoutSeconds, DownloadOptions.MIN_TIMEOUT_SECONDS..DownloadOptions.MAX_TIMEOUT_SECONDS, done) { value ->
            viewModel.updateOptions { it.copy(timeoutSeconds = value) }
            done()
        }
        Editing.USER_AGENT -> ValueDialog(
            title = stringResource(R.string.set_user_agent),
            value = options.userAgent,
            onSave = { value ->
                // A line break here would let the text add its own request headers.
                viewModel.updateOptions { it.copy(userAgent = value.filterNot(Char::isISOControl).trim()) }
                done()
            },
            onDismiss = done,
            body = stringResource(R.string.set_user_agent_help),
        )
        Editing.POST_FILTER, Editing.STORY_FILTER -> {
            val story = editing == Editing.STORY_FILTER
            FilterDialog(
                story = story,
                value = if (story) options.storyFilter else options.postFilter,
                viewModel = viewModel,
                onClose = done,
            )
        }
        Editing.RESET -> ConfirmDialog(
            title = stringResource(R.string.set_reset_all_title),
            body = stringResource(R.string.set_reset_all_body),
            confirmLabel = stringResource(R.string.set_reset),
            onConfirm = {
                viewModel.resetAll()
                done()
            },
            onDismiss = done,
            destructive = true,
        )
        null -> Unit
    }
}

@Composable
private fun TemplateDialog(
    title: Int,
    help: Int,
    value: String,
    check: (String) -> TemplateProblem?,
    example: (String) -> String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    val resources = LocalResources.current
    ValueDialog(
        title = stringResource(title),
        value = value,
        onSave = onSave,
        onDismiss = onDismiss,
        body = stringResource(help),
        helper = { resources.getString(R.string.set_example, example(it)) },
        validate = { text ->
            when (val problem = check(text.trim())) {
                is TemplateProblem.UnknownField -> resources.getString(R.string.set_unknown_field, problem.field)
                TemplateProblem.BadCharacters -> resources.getString(R.string.set_bad_characters)
                TemplateProblem.NotUnique -> resources.getString(R.string.set_not_unique)
                null -> null
            }
        },
    )
}

@Composable
private fun NumberDialog(title: Int, value: Int, range: IntRange, onDismiss: () -> Unit, onSave: (Int) -> Unit) {
    val error = stringResource(R.string.set_number_range, range.first, range.last)
    ValueDialog(
        title = stringResource(title),
        value = value.toString(),
        onSave = { onSave(it.trim().toInt()) },
        onDismiss = onDismiss,
        keyboardType = KeyboardType.Number,
        validate = { if (it.trim().toIntOrNull() in range) null else error },
    )
}

/** Filters are checked by Python, so the dialog stays open with the reason when one is wrong. */
@Composable
private fun FilterDialog(story: Boolean, value: String, viewModel: SettingsViewModel, onClose: () -> Unit) {
    val resources = LocalResources.current
    val check by viewModel.filterCheck.collectAsStateWithLifecycle()
    val close = {
        viewModel.endFilterEdit()
        onClose()
    }
    LaunchedEffect(check) { if (check == FilterCheck.Saved) close() }
    ValueDialog(
        title = stringResource(if (story) R.string.set_story_filter else R.string.set_post_filter),
        value = value,
        onSave = { if (check != FilterCheck.Checking) viewModel.saveFilter(it, story) },
        onDismiss = close,
        body = stringResource(if (story) R.string.set_story_filter_help else R.string.set_post_filter_help),
        helper = { resources.getString(R.string.set_checking).takeIf { check == FilterCheck.Checking } },
        validate = { text ->
            (check as? FilterCheck.Invalid)?.takeIf { it.expression == text }
                ?.let { resources.getString(R.string.set_filter_invalid, it.reason) }
        },
    )
}

@Composable
fun AboutScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val links = LocalUriHandler.current
    SettingsPage(stringResource(R.string.set_about), onBack) {
        SettingsRow(
            title = stringResource(R.string.set_app_version),
            onClick = { context.tryOpen(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(RELEASES_URL))) },
            value = context.appVersion(),
        )
        SettingsRow(
            title = stringResource(R.string.set_source),
            onClick = { runCatching { links.openUri(REPOSITORY_URL) }.getOrDefault(Unit) },
            value = REPOSITORY_URL.removePrefix("https://"),
        )
        SettingsRow(
            title = stringResource(R.string.set_report),
            onClick = { runCatching { links.openUri("$REPOSITORY_URL/issues") }.getOrDefault(Unit) },
            value = stringResource(R.string.set_report_value),
        )
        SectionHeader(stringResource(R.string.set_privacy), Modifier.padding(top = Spacing.md))
        Body(R.string.set_privacy_text)
        SectionHeader(stringResource(R.string.set_licence), Modifier.padding(top = Spacing.md))
        Body(R.string.set_licence_text)
        Body(R.string.set_credit)
    }
}

@Composable
private fun Body(text: Int) {
    Text(
        text = stringResource(text),
        modifier = Modifier.padding(horizontal = screenMargin(), vertical = Spacing.xs),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
}

internal fun Context.appVersion(): String =
    packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()

internal fun Context.openNotificationSettings() {
    val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
    } else {
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", packageName, null))
    }
    tryOpen(intent)
}

internal fun Context.tryOpen(intent: Intent) {
    try {
        startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        openAppSettings()
    }
}

internal fun Context.openAppSettings() {
    try {
        startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", packageName, null)),
        )
    } catch (_: ActivityNotFoundException) {
        // Every Android has this page; nothing sensible is left to offer without it.
    }
}

internal const val REPOSITORY_URL = "https://github.com/AzeemIdrisi/InstaLoaderApp"
private const val RELEASES_URL = "$REPOSITORY_URL/releases"
