package com.alphacorp.instaloader

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.alphacorp.instaloader.core.data.JobRepository
import com.alphacorp.instaloader.core.data.SettingsRepository
import com.alphacorp.instaloader.core.model.AppSettings
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** Something another app or a notification asked for. */
sealed interface AppRequest {
    data class Shared(val text: String) : AppRequest
    data class Job(val id: Long) : AppRequest
    data object Queue : AppRequest
}

@HiltViewModel
class MainViewModel @Inject constructor(
    settings: SettingsRepository,
    jobs: JobRepository,
) : ViewModel() {

    val settings: StateFlow<AppSettings?> =
        settings.settings.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Everything in the queue, including interrupted downloads that wait for the user. */
    val activeCount: StateFlow<Int> =
        jobs.queue.map { queue -> queue.size }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    private val _request = MutableStateFlow<AppRequest?>(null)
    val request: StateFlow<AppRequest?> = _request.asStateFlow()

    fun request(value: AppRequest) {
        _request.value = value
    }

    fun requestHandled() {
        _request.value = null
    }
}
