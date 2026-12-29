package com.alphacorp.instaloader.feature.downloads

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Icon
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import coil3.compose.AsyncImage
import com.alphacorp.instaloader.core.designsystem.component.AppTopBar
import com.alphacorp.instaloader.core.designsystem.component.InlineProgress
import com.alphacorp.instaloader.core.designsystem.component.JobStep
import com.alphacorp.instaloader.core.designsystem.component.MediaThumb
import com.alphacorp.instaloader.core.designsystem.component.PrimaryButton
import com.alphacorp.instaloader.core.designsystem.component.SecondaryButton
import com.alphacorp.instaloader.core.designsystem.component.SectionHeader
import com.alphacorp.instaloader.core.designsystem.component.StatusIcon
import com.alphacorp.instaloader.core.designsystem.component.TextAction
import com.alphacorp.instaloader.core.designsystem.component.canAlsoRetry
import com.alphacorp.instaloader.core.designsystem.component.icon
import com.alphacorp.instaloader.core.designsystem.component.jobStepLabel
import com.alphacorp.instaloader.core.designsystem.component.nextStep
import com.alphacorp.instaloader.core.designsystem.component.screenMargin
import com.alphacorp.instaloader.core.designsystem.component.statusVisual
import com.alphacorp.instaloader.core.designsystem.component.thumbShape
import com.alphacorp.instaloader.core.designsystem.icon.AppIcon
import com.alphacorp.instaloader.core.designsystem.icon.imageVector
import com.alphacorp.instaloader.core.designsystem.text.errorSentence
import com.alphacorp.instaloader.core.designsystem.text.jobName
import com.alphacorp.instaloader.core.designsystem.text.jobStatusLine
import com.alphacorp.instaloader.core.designsystem.theme.Sizes
import com.alphacorp.instaloader.core.designsystem.theme.Spacing
import com.alphacorp.instaloader.core.model.DownloadJob
import com.alphacorp.instaloader.core.model.JobProblem
import com.alphacorp.instaloader.core.model.JobStatus
import com.alphacorp.instaloader.core.model.MediaType
import com.alphacorp.instaloader.core.model.SavedItem
import java.io.File
import kotlinx.coroutines.launch

/** Everything about one download: its files first, then what went wrong, then the fine print. */
@Composable
fun JobDetailsScreen(
    jobId: Long,
    navigation: DownloadsNavigation,
    onBack: () -> Unit,
    viewModel: JobDetailsViewModel = hiltViewModel<JobDetailsViewModel, JobDetailsViewModel.Factory>(
        creationCallback = { it.create(jobId) },
    ),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val files = viewModel.files.collectAsLazyPagingItems()
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var showTechnical by rememberSaveable { mutableStateOf(false) }

    val copied = stringResource(R.string.dls_copied)
    val copyPath = stringResource(R.string.dls_copy_path)
    val cannotOpen = stringResource(R.string.dls_cannot_open)
    fun say(message: String) {
        scope.launch { snackbar.showSnackbar(message) }
    }
    val message by viewModel.message.collectAsStateWithLifecycle()
    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(resources.getString(messageText(it)))
            viewModel.messageShown()
        }
    }
    fun openFolder(job: DownloadJob) {
        val folder = job.folderRef ?: return
        if (viewModel.storage.openFolderIntents(folder).any(context::tryStart)) return
        scope.launch {
            val place = resources.getString(R.string.dls_files_are_in, job.displayFolder ?: folder)
            val result = snackbar.showSnackbar(place, actionLabel = copyPath, duration = SnackbarDuration.Long)
            if (result == SnackbarResult.ActionPerformed) {
                context.copy(folder)
            }
        }
    }

    val job = state.job
    Scaffold(
        topBar = { AppTopBar(title = if (job != null) jobName(job) else "", onBack = onBack) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        if (job == null) {
            if (state.loaded) {
                Text(
                    text = stringResource(R.string.dls_gone),
                    modifier = Modifier
                        .padding(padding)
                        .padding(screenMargin()),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
            return@Scaffold
        }
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = Sizes.minTouch * 2),
                modifier = Modifier.widthIn(max = Sizes.contentMaxWidth).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xxs),
                verticalArrangement = Arrangement.spacedBy(Spacing.xxs),
            ) {
                full { Summary(job) }
                full {
                    Actions(
                        job = job,
                        step = job.nextStep(state.rowContext),
                        alsoRetry = job.canAlsoRetry(state.rowContext),
                        onOpenFolder = { openFolder(job) },
                        onDownloadAgain = viewModel::downloadAgain,
                        onCancel = viewModel::cancel,
                        onStep = { step ->
                            when (step) {
                                JobStep.RESUME, JobStep.RETRY -> viewModel.resume()
                                JobStep.RETRY_FAILED -> viewModel.retryFailed()
                                JobStep.LOG_IN, JobStep.CONFIRM_ACCOUNT -> navigation.openLogin()
                                JobStep.CHANGE_ENGINE -> navigation.openEngine(job.target.type)
                                JobStep.OPEN_STORAGE -> navigation.openSaveLocation()
                                JobStep.OPEN_ADVANCED -> navigation.openAdvanced()
                            }
                        },
                    )
                }
                if (state.problems.isNotEmpty()) {
                    full { SectionHeader(stringResource(R.string.dls_problems)) }
                    items(state.problems, span = { GridItemSpan(maxLineSpan) }) { ProblemRow(it) }
                }
                if (files.itemCount > 0) {
                    full { SectionHeader(stringResource(R.string.dls_files)) }
                    fileTiles(files) { item ->
                        if (!context.tryStart(viewModel.storage.openFileIntent(item.ref, item.mediaType))) say(cannotOpen)
                    }
                }
                full {
                    Column(Modifier.padding(vertical = Spacing.md)) {
                        TextAction(
                            label = stringResource(
                                if (showTechnical) R.string.dls_hide_technical else R.string.dls_show_technical,
                            ),
                            onClick = { showTechnical = !showTechnical },
                            modifier = Modifier.padding(horizontal = Spacing.xxs),
                        )
                        if (showTechnical) {
                            Technical(job) { text ->
                                context.copy(text)
                                say(copied)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun LazyGridScope.full(content: @Composable () -> Unit) {
    item(span = { GridItemSpan(maxLineSpan) }) { content() }
}

private fun LazyGridScope.fileTiles(files: LazyPagingItems<SavedItem>, onOpen: (SavedItem) -> Unit) {
    items(count = files.itemCount, key = files.itemKey { "file-${it.id}" }) { index ->
        files[index]?.let { FileTile(it) { onOpen(it) } }
    }
}

@Composable
private fun Summary(job: DownloadJob) {
    val visual = job.statusVisual()
    Row(
        modifier = Modifier.padding(horizontal = screenMargin(), vertical = Spacing.md),
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MediaThumb(
            model = job.thumbPath?.let(::File),
            shape = job.target.type.thumbShape(),
            placeholder = job.target.type.icon(),
        )
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                visual.icon?.let { StatusIcon(it, visual.tone) }
                Text(jobStatusLine(job), style = MaterialTheme.typography.titleMedium)
            }
            val folder = job.displayFolder
            if (folder != null) {
                Text(
                    text = if (job.totalBytes > 0) {
                        stringResource(
                            R.string.dls_size_and_folder,
                            Formatter.formatShortFileSize(LocalContext.current, job.totalBytes),
                            folder,
                        )
                    } else {
                        folder
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (job.status == JobStatus.RUNNING || job.status == JobStatus.SAVING || job.status == JobStatus.STOPPING) {
                InlineProgress(job.counts.fraction.takeIf { job.status == JobStatus.RUNNING }, Modifier.padding(top = Spacing.xs))
            }
        }
    }
}

@Composable
private fun Actions(
    job: DownloadJob,
    step: JobStep?,
    alsoRetry: Boolean,
    onOpenFolder: () -> Unit,
    onDownloadAgain: () -> Unit,
    onCancel: () -> Unit,
    onStep: (JobStep) -> Unit,
) {
    Column(
        modifier = Modifier.padding(horizontal = screenMargin()),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        // The next step outranks the folder: a stopped download needs an answer first.
        if (step != null) PrimaryButton(jobStepLabel(step), { onStep(step) })
        if (alsoRetry) {
            SecondaryButton(jobStepLabel(JobStep.RETRY), { onStep(JobStep.RETRY) }, Modifier.fillMaxWidth())
        }
        if (job.folderRef != null) {
            val open = stringResource(R.string.dls_open_folder)
            if (step == null) {
                PrimaryButton(open, onOpenFolder, icon = AppIcon.FolderOpen)
            } else {
                SecondaryButton(open, onOpenFolder, Modifier.fillMaxWidth(), icon = AppIcon.FolderOpen)
            }
        }
        if (job.status.isActive) {
            SecondaryButton(stringResource(R.string.dls_cancel), onCancel, Modifier.fillMaxWidth())
        } else if (job.status == JobStatus.FINISHED || job.status == JobStatus.FINISHED_WITH_PROBLEMS) {
            SecondaryButton(stringResource(R.string.dls_download_again), onDownloadAgain, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun ProblemRow(problem: JobProblem) {
    Column(Modifier.padding(horizontal = screenMargin(), vertical = Spacing.xs)) {
        Text(errorSentence(problem.code), style = MaterialTheme.typography.bodyLarge)
        Text(
            text = listOf(problem.item, problem.detail).filter { it.isNotBlank() }.joinToString(" · "),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 3,
        )
    }
}

@Composable
private fun FileTile(item: SavedItem, onClick: () -> Unit) {
    val label = stringResource(
        when (item.mediaType) {
            MediaType.PHOTO -> R.string.dls_open_photo
            MediaType.VIDEO -> R.string.dls_open_video
            MediaType.OTHER -> R.string.dls_open_file
        },
    )
    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .clip(MaterialTheme.shapes.extraSmall)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.material3.Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
        ) {}
        if (item.mediaType == MediaType.OTHER) {
            Text(
                text = item.displayName.substringAfterLast('.').uppercase(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelLarge,
            )
        } else {
            AsyncImage(
                model = if (item.ref.startsWith("/")) File(item.ref) else item.ref,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
        if (item.mediaType == MediaType.VIDEO) {
            androidx.compose.material3.Surface(
                modifier = Modifier.align(Alignment.BottomEnd).padding(Spacing.xxs),
                shape = MaterialTheme.shapes.extraSmall,
                color = MaterialTheme.colorScheme.surface,
            ) {
                Icon(AppIcon.Movie.imageVector, contentDescription = null, Modifier.padding(Spacing.xxs))
            }
        }
    }
}

@Composable
private fun Technical(job: DownloadJob, onCopy: (String) -> Unit) {
    val context = LocalContext.current
    val stamp = DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME
    val rows = listOfNotNull(
        stringResource(R.string.dls_link) to job.target.url,
        stringResource(R.string.dls_engine) to job.engine.displayName,
        job.startedAt?.let { stringResource(R.string.dls_started) to DateUtils.formatDateTime(context, it, stamp) },
        job.finishedAt?.let { stringResource(R.string.dls_ended) to DateUtils.formatDateTime(context, it, stamp) },
        stringResource(R.string.dls_counts) to stringResource(
            R.string.dls_counts_value, job.counts.saved, job.counts.skipped, job.counts.failed,
        ),
        job.errorCode?.let { stringResource(R.string.dls_error) to it.name.lowercase() },
        job.errorDetail.takeIf { it.isNotBlank() }?.let { stringResource(R.string.dls_error_detail) to it },
    )
    Column {
        rows.forEach { (label, value) ->
            Column(Modifier.padding(horizontal = screenMargin(), vertical = Spacing.xs)) {
                Text(
                    text = label,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(value, style = MaterialTheme.typography.bodyLarge)
            }
        }
        TextAction(
            label = stringResource(R.string.dls_copy_details),
            onClick = { onCopy(rows.joinToString("\n") { (label, value) -> "$label: $value" }) },
            modifier = Modifier.padding(horizontal = Spacing.xxs),
        )
    }
}

private fun Context.tryStart(intent: Intent): Boolean = try {
    startActivity(intent)
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    // Some file managers advertise folders they then refuse to show.
    false
}

private fun Context.copy(text: String) {
    getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(null, text))
}
