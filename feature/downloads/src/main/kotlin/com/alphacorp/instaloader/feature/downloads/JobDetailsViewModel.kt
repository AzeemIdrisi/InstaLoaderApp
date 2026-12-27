package com.alphacorp.instaloader.feature.downloads

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.alphacorp.instaloader.core.data.JobRepository
import com.alphacorp.instaloader.core.data.SessionRepository
import com.alphacorp.instaloader.core.data.SettingsRepository
import com.alphacorp.instaloader.core.designsystem.component.JobRowContext
import com.alphacorp.instaloader.core.model.DownloadJob
import com.alphacorp.instaloader.core.model.EngineId
import com.alphacorp.instaloader.core.model.JobProblem
import com.alphacorp.instaloader.core.model.LoginState
import com.alphacorp.instaloader.core.model.SavedItem
import com.alphacorp.instaloader.core.storage.DownloadStorage
import com.alphacorp.instaloader.core.storage.StorageAccess
import com.alphacorp.instaloader.downloadservice.DownloadController
import com.alphacorp.instaloader.downloadservice.EnqueueResult
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class JobDetailsUiState(
    val job: DownloadJob? = null,
    val problems: List<JobProblem> = emptyList(),
    val rowContext: JobRowContext = JobRowContext(loggedIn = false, engine = EngineId.Default),
    val loaded: Boolean = false,
)

@HiltViewModel(assistedFactory = JobDetailsViewModel.Factory::class)
class JobDetailsViewModel @AssistedInject constructor(
    @Assisted private val jobId: Long,
    private val jobs: JobRepository,
    private val controller: DownloadController,
    val storage: DownloadStorage,
    settings: SettingsRepository,
    sessions: SessionRepository,
) : ViewModel() {

    val state: StateFlow<JobDetailsUiState> = combine(
        jobs.observe(jobId), jobs.problems(jobId), settings.settings, sessions.loginState,
    ) { job, problems, current, login ->
        JobDetailsUiState(
            job, problems,
            JobRowContext(login is LoginState.LoggedIn, current.engine, storage.access() == StorageAccess.READY),
            loaded = true,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), JobDetailsUiState())

    val files: Flow<PagingData<SavedItem>> = jobs.savedItems(jobId).cachedIn(viewModelScope)

    fun cancel() = launch { controller.cancel(jobId) }
    fun resume() = launch { say(controller.resume(jobId), quietly = true) }
    fun downloadAgain() = launch { say(controller.downloadAgain(jobId)) }
    fun retryFailed() = launch { say(controller.retryMissing(jobId)) }

    private val _message = MutableStateFlow<DownloadsMessage?>(null)
    val message: StateFlow<DownloadsMessage?> = _message.asStateFlow()

    fun messageShown() {
        _message.value = null
    }

    private fun say(result: EnqueueResult?, quietly: Boolean = false) {
        _message.value = when (result) {
            is EnqueueResult.Queued -> DownloadsMessage.QUEUED.takeUnless { quietly }
            is EnqueueResult.AlreadyQueued -> DownloadsMessage.ALREADY_QUEUED
            null -> DownloadsMessage.GONE
        }
    }

    private fun launch(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }

    @AssistedFactory
    interface Factory {
        fun create(jobId: Long): JobDetailsViewModel
    }
}
