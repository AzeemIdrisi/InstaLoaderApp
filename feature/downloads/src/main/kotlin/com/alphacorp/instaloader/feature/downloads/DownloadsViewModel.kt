package com.alphacorp.instaloader.feature.downloads

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import androidx.paging.filter
import androidx.paging.insertSeparators
import androidx.paging.map
import com.alphacorp.instaloader.core.common.ApplicationScope
import com.alphacorp.instaloader.core.common.NetworkMonitor
import com.alphacorp.instaloader.core.data.JobRepository
import com.alphacorp.instaloader.core.data.SessionRepository
import com.alphacorp.instaloader.core.data.SettingsRepository
import com.alphacorp.instaloader.core.designsystem.component.JobRowContext
import com.alphacorp.instaloader.core.model.DownloadJob
import com.alphacorp.instaloader.core.model.EngineId
import com.alphacorp.instaloader.core.model.ErrorCode
import com.alphacorp.instaloader.core.model.LoginState
import com.alphacorp.instaloader.core.storage.DownloadStorage
import com.alphacorp.instaloader.core.storage.StorageAccess
import com.alphacorp.instaloader.downloadservice.DownloadController
import com.alphacorp.instaloader.downloadservice.EnqueueResult
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.Calendar
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DownloadsUiState(
    val queue: List<DownloadJob> = emptyList(),
    val rowContext: JobRowContext = JobRowContext(loggedIn = false, engine = EngineId.Default),
    val online: Boolean = true,
    val pausedBy: ErrorCode? = null,
    val loaded: Boolean = false,
)

/** Said once in a snackbar. */
enum class DownloadsMessage { QUEUED, ALREADY_QUEUED, GONE }

/** A removal that can still be undone. */
sealed interface Removal {
    /** A row that is only hidden until the user lets go of it. */
    data class Hidden(val jobId: Long) : Removal
    /** A waiting download that is gone from the queue; Undo asks for it again. */
    data class Dequeued(val job: DownloadJob) : Removal
}

sealed interface HistoryItem {
    /** Start of a day, in local time. */
    data class Day(val startMillis: Long) : HistoryItem
    data class Entry(val job: DownloadJob) : HistoryItem
}

@HiltViewModel
class DownloadsViewModel @Inject constructor(
    private val jobs: JobRepository,
    private val controller: DownloadController,
    settings: SettingsRepository,
    sessions: SessionRepository,
    network: NetworkMonitor,
    storage: DownloadStorage,
    @param:ApplicationScope private val appScope: CoroutineScope,
) : ViewModel() {

    /** Rows the user removed that can still be brought back with Undo. */
    private val hidden = MutableStateFlow(emptySet<Long>())

    private val rowContext = combine(settings.settings, sessions.loginState) { current, login ->
        JobRowContext(login is LoginState.LoggedIn, current.engine, storage.access() == StorageAccess.READY)
    }

    private val _message = MutableStateFlow<DownloadsMessage?>(null)
    val message: StateFlow<DownloadsMessage?> = _message.asStateFlow()

    val state: StateFlow<DownloadsUiState> = combine(
        jobs.queue, hidden, rowContext, network.isOnline, controller.pausedBy,
    ) { queue, removed, context, online, pausedBy ->
        DownloadsUiState(queue.filter { it.id !in removed }, context, online, pausedBy, loaded = true)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DownloadsUiState())

    val history: Flow<PagingData<HistoryItem>> =
        combine(jobs.history().cachedIn(viewModelScope), hidden) { page, removed ->
            page.filter { it.id !in removed }
                .map { HistoryItem.Entry(it) }
                .insertSeparators { before: HistoryItem.Entry?, after: HistoryItem.Entry? ->
                    val day = after?.job?.day() ?: return@insertSeparators null
                    if (before?.job?.day() == day) null else HistoryItem.Day(day)
                }
        }.cachedIn(viewModelScope)

    fun cancel(jobId: Long) = launch { controller.cancel(jobId) }

    fun cancelAll() = launch {
        // Waiting jobs first, so cancelling the running one does not start the next.
        state.value.queue.filter { it.status.isActive }.asReversed().forEach { controller.cancel(it.id) }
    }

    // The row itself moves to the queue, so only a refusal needs words.
    fun resume(jobId: Long) = launch { say(controller.resume(jobId), quietly = true) }
    fun downloadAgain(jobId: Long) = launch { say(controller.downloadAgain(jobId)) }

    /** Runs the same request again; items that were saved are skipped. */
    fun retryFailed(job: DownloadJob) = launch { say(controller.retryMissing(job.id)) }

    fun continueQueue() = controller.continueQueue()

    fun messageShown() {
        _message.value = null
    }

    /** Undo for a waiting download that was taken out of the queue. */
    fun queueAgain(job: DownloadJob) = launch { controller.enqueue(job.target, job.choices) }

    private fun say(result: EnqueueResult?, quietly: Boolean = false) {
        _message.value = when (result) {
            is EnqueueResult.Queued -> DownloadsMessage.QUEUED.takeUnless { quietly }
            is EnqueueResult.AlreadyQueued -> DownloadsMessage.ALREADY_QUEUED
            null -> DownloadsMessage.GONE
        }
    }

    fun clearHistory() = launch { jobs.clearHistory() }

    fun hide(jobId: Long) = hidden.update { it + jobId }
    fun undoHide(jobId: Long) = hidden.update { it - jobId }

    fun confirmHide(jobId: Long) {
        // The app's scope, so leaving the screen does not bring the row back.
        appScope.launch { if (jobId in hidden.value) jobs.remove(jobId) }
    }

    /** The screen goes away, and with it the chance to undo. */
    fun confirmAll() = hidden.value.forEach(::confirmHide)

    override fun onCleared() = confirmAll()

    private fun launch(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }
}

private fun DownloadJob.day(): Long = startOfDay(finishedAt ?: createdAt)

internal fun startOfDay(millis: Long): Long = Calendar.getInstance().apply {
    timeInMillis = millis
    set(Calendar.HOUR_OF_DAY, 0)
    set(Calendar.MINUTE, 0)
    set(Calendar.SECOND, 0)
    set(Calendar.MILLISECOND, 0)
}.timeInMillis
