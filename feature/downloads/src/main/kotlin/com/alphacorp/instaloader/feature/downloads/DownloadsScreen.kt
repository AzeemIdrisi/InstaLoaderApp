package com.alphacorp.instaloader.feature.downloads

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Tab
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
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import com.alphacorp.instaloader.core.designsystem.component.AppTopBar
import com.alphacorp.instaloader.core.designsystem.component.ConfirmDialog
import com.alphacorp.instaloader.core.designsystem.component.EmptyState
import com.alphacorp.instaloader.core.designsystem.component.JobRow
import com.alphacorp.instaloader.core.designsystem.component.JobStep
import com.alphacorp.instaloader.core.designsystem.component.MenuAction
import com.alphacorp.instaloader.core.designsystem.component.NoticeRow
import com.alphacorp.instaloader.core.designsystem.component.OverflowMenu
import com.alphacorp.instaloader.core.designsystem.component.ScreenColumn
import com.alphacorp.instaloader.core.designsystem.component.SectionHeader
import com.alphacorp.instaloader.core.designsystem.component.UiAction
import com.alphacorp.instaloader.core.designsystem.icon.AppIcon
import com.alphacorp.instaloader.core.designsystem.theme.Spacing
import com.alphacorp.instaloader.core.model.DownloadJob
import com.alphacorp.instaloader.core.model.JobStatus
import com.alphacorp.instaloader.core.model.TargetType
import kotlinx.coroutines.launch

data class DownloadsNavigation(
    val openJob: (Long) -> Unit,
    val openLogin: () -> Unit,
    val openEngine: (TargetType?) -> Unit,
    val openSaveLocation: () -> Unit,
    val openAdvanced: () -> Unit,
)

enum class DownloadsTab { QUEUE, HISTORY }

/** @param requestedTab a tab asked for from outside, handed over once through [onTabShown]. */
@Composable
fun DownloadsScreen(
    navigation: DownloadsNavigation,
    requestedTab: DownloadsTab?,
    onTabShown: () -> Unit,
    viewModel: DownloadsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val history = viewModel.history.collectAsLazyPagingItems()
    val pager = rememberPagerState { DownloadsTab.entries.size }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var openedOnce by rememberSaveable { mutableStateOf(false) }
    var askCancelAll by rememberSaveable { mutableStateOf(false) }
    var askClear by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(requestedTab, state.loaded) {
        if (requestedTab != null) {
            openedOnce = true
            pager.scrollToPage(requestedTab.ordinal)
            onTabShown()
        } else if (!openedOnce && state.loaded) {
            openedOnce = true
            if (state.queue.isEmpty()) pager.scrollToPage(DownloadsTab.HISTORY.ordinal)
        }
    }

    val onStep: (DownloadJob, JobStep) -> Unit = { job, step ->
        when (step) {
            JobStep.RESUME, JobStep.RETRY -> viewModel.resume(job.id)
            JobStep.RETRY_FAILED -> viewModel.retryFailed(job)
            JobStep.LOG_IN -> navigation.openLogin()
            JobStep.CHANGE_ENGINE -> navigation.openEngine(job.target.type)
            JobStep.OPEN_STORAGE -> navigation.openSaveLocation()
            JobStep.OPEN_ADVANCED -> navigation.openAdvanced()
        }
    }
    val removed = stringResource(R.string.dls_removed)
    val undo = stringResource(R.string.dls_undo)
    val onRemove: (Long) -> Unit = { id ->
        viewModel.hide(id)
        scope.launch {
            val result = snackbar.showSnackbar(removed, actionLabel = undo)
            if (result == SnackbarResult.ActionPerformed) viewModel.undoHide(id) else viewModel.confirmHide(id)
        }
    }

    Scaffold(
        topBar = {
            AppTopBar(
                title = stringResource(R.string.dls_title),
                actions = {
                    OverflowMenu(
                        when {
                            pager.currentPage == DownloadsTab.QUEUE.ordinal && state.queue.any { it.status.isActive } ->
                                listOf(MenuAction(stringResource(R.string.dls_cancel_all)) { askCancelAll = true })
                            pager.currentPage == DownloadsTab.HISTORY.ordinal && history.itemCount > 0 ->
                                listOf(MenuAction(stringResource(R.string.dls_clear)) { askClear = true })
                            else -> emptyList()
                        },
                    )
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding)) {
            PrimaryTabRow(selectedTabIndex = pager.currentPage) {
                DownloadsTab.entries.forEach { tab ->
                    Tab(
                        selected = pager.currentPage == tab.ordinal,
                        onClick = { scope.launch { pager.animateScrollToPage(tab.ordinal) } },
                        text = {
                            Text(
                                stringResource(
                                    if (tab == DownloadsTab.QUEUE) R.string.dls_queue else R.string.dls_history,
                                ),
                            )
                        },
                    )
                }
            }
            HorizontalPager(pager, Modifier.fillMaxSize()) { page ->
                ScreenColumn {
                    if (page == DownloadsTab.QUEUE.ordinal) {
                        QueueList(state, navigation.openJob, onStep, viewModel) {
                            scope.launch { pager.animateScrollToPage(DownloadsTab.HISTORY.ordinal) }
                        }
                    } else {
                        HistoryList(state, history, navigation.openJob, onStep, viewModel::downloadAgain, onRemove)
                    }
                }
            }
        }
    }

    if (askCancelAll) {
        ConfirmDialog(
            title = stringResource(R.string.dls_cancel_all_title),
            body = stringResource(R.string.dls_cancel_all_body),
            confirmLabel = stringResource(R.string.dls_cancel_all),
            onConfirm = {
                askCancelAll = false
                viewModel.cancelAll()
            },
            onDismiss = { askCancelAll = false },
            destructive = true,
            dismissLabel = stringResource(R.string.dls_keep_downloading),
        )
    }
    if (askClear) {
        ConfirmDialog(
            title = stringResource(R.string.dls_clear_title),
            body = stringResource(R.string.dls_clear_body),
            confirmLabel = stringResource(R.string.dls_clear_confirm),
            onConfirm = {
                askClear = false
                viewModel.clearHistory()
            },
            onDismiss = { askClear = false },
            destructive = true,
        )
    }
}

@Composable
private fun QueueList(
    state: DownloadsUiState,
    openJob: (Long) -> Unit,
    onStep: (DownloadJob, JobStep) -> Unit,
    viewModel: DownloadsViewModel,
    seeHistory: () -> Unit,
) {
    if (!state.loaded) return
    if (state.queue.isEmpty()) {
        EmptyState(
            icon = AppIcon.Download,
            title = stringResource(R.string.dls_queue_empty),
            body = stringResource(R.string.dls_queue_empty_body),
            action = UiAction(stringResource(R.string.dls_see_history), seeHistory),
        )
        return
    }
    LazyColumn(contentPadding = PaddingValues(vertical = Spacing.xs)) {
        if (!state.online) {
            item(key = "offline") {
                NoticeRow(AppIcon.WifiOff, stringResource(R.string.dls_offline), Modifier.animateItem())
            }
        }
        itemsIndexed(state.queue, key = { _, job -> job.id }) { _, job ->
            val stopped = job.status == JobStatus.INTERRUPTED
            JobRow(
                job = job,
                context = state.rowContext,
                onClick = { openJob(job.id) },
                onStep = { onStep(job, it) },
                modifier = Modifier.animateItem(),
                onCancel = { if (stopped) viewModel.discard(job.id) else viewModel.cancel(job.id) },
            )
        }
    }
}

@Composable
private fun HistoryList(
    state: DownloadsUiState,
    history: LazyPagingItems<HistoryItem>,
    openJob: (Long) -> Unit,
    onStep: (DownloadJob, JobStep) -> Unit,
    onDownloadAgain: (Long) -> Unit,
    onRemove: (Long) -> Unit,
) {
    if (history.itemCount == 0) {
        if (history.loadState.refresh is LoadState.NotLoading) {
            EmptyState(
                icon = AppIcon.FolderOpen,
                title = stringResource(R.string.dls_history_empty),
                body = stringResource(R.string.dls_history_empty_body),
            )
        }
        return
    }
    val again = stringResource(R.string.dls_download_again)
    val remove = stringResource(R.string.dls_remove)
    LazyColumn(contentPadding = PaddingValues(vertical = Spacing.xs)) {
        items(
            count = history.itemCount,
            key = history.itemKey { item ->
                when (item) {
                    is HistoryItem.Day -> "day-${item.startMillis}"
                    is HistoryItem.Entry -> item.job.id
                }
            },
        ) { index ->
            when (val item = history[index]) {
                is HistoryItem.Day -> SectionHeader(dayLabel(item.startMillis), Modifier.animateItem())
                is HistoryItem.Entry -> JobRow(
                    job = item.job,
                    context = state.rowContext,
                    onClick = { openJob(item.job.id) },
                    onStep = { onStep(item.job, it) },
                    modifier = Modifier.animateItem(),
                    menu = listOf(
                        MenuAction(again) { onDownloadAgain(item.job.id) },
                        MenuAction(remove) { onRemove(item.job.id) },
                    ),
                )
                null -> Unit
            }
        }
    }
}

@Composable
private fun dayLabel(startMillis: Long): String {
    val today = startOfDay(System.currentTimeMillis())
    return when (startMillis) {
        today -> stringResource(R.string.dls_today)
        startOfDay(today - DateUtils.HOUR_IN_MILLIS) -> stringResource(R.string.dls_yesterday)
        // Adds the year by itself when it is not the current one.
        else -> DateUtils.formatDateTime(LocalContext.current, startMillis, DateUtils.FORMAT_SHOW_DATE)
    }
}
