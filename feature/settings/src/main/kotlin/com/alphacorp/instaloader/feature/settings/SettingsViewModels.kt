package com.alphacorp.instaloader.feature.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.alphacorp.instaloader.core.data.JobRepository
import com.alphacorp.instaloader.core.data.SessionRepository
import com.alphacorp.instaloader.core.data.SettingsRepository
import com.alphacorp.instaloader.core.model.AppSettings
import com.alphacorp.instaloader.core.model.DownloadOptions
import com.alphacorp.instaloader.core.model.EngineCapabilities
import com.alphacorp.instaloader.core.model.EngineId
import com.alphacorp.instaloader.core.model.LoginState
import com.alphacorp.instaloader.core.python.EngineUpdateState
import com.alphacorp.instaloader.core.python.EngineUpdater
import com.alphacorp.instaloader.core.python.PythonEngineRunner
import com.alphacorp.instaloader.core.python.UpdateResult
import com.alphacorp.instaloader.core.storage.DownloadStorage
import com.alphacorp.instaloader.core.storage.FolderChoice
import com.alphacorp.instaloader.core.storage.StorageAccess
import com.alphacorp.instaloader.engine.api.EngineRegistry
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val login: LoginState = LoginState.LoggedOut,
    val loaded: Boolean = false,
)

/** Shared by the main page and the simple sub-pages. */
@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val repository: SettingsRepository,
    private val runner: PythonEngineRunner,
    sessions: SessionRepository,
) : ViewModel() {

    val state: StateFlow<SettingsUiState> =
        combine(repository.settings, sessions.loginState) { settings, login ->
            SettingsUiState(settings, login, loaded = true)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState())

    fun update(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch { repository.update(transform) }
    }

    fun updateOptions(transform: (DownloadOptions) -> DownloadOptions) =
        update { it.copy(options = transform(it.options)) }

    fun resetAll() = update { AppSettings() }

    /** Saves the filter when it is valid; otherwise hands the reason to [onInvalid]. */
    fun saveFilter(expression: String, story: Boolean, onSaved: () -> Unit, onInvalid: (String) -> Unit) {
        viewModelScope.launch {
            val trimmed = expression.trim()
            val problem = if (trimmed.isEmpty()) null else runner.validateFilter(trimmed, story)
            if (problem != null) {
                onInvalid(problem)
                return@launch
            }
            repository.update {
                it.copy(
                    options = if (story) it.options.copy(storyFilter = trimmed) else it.options.copy(postFilter = trimmed),
                )
            }
            onSaved()
        }
    }
}

data class StorageUiState(
    val customFolder: String? = null,
    val display: String = "",
    val access: StorageAccess = StorageAccess.READY,
    val lowSpace: Boolean = false,
    val rejectedFolder: String? = null,
)

@HiltViewModel
class SaveLocationViewModel @Inject constructor(
    private val repository: SettingsRepository,
    private val storage: DownloadStorage,
) : ViewModel() {

    private val _state = MutableStateFlow(StorageUiState())
    val state: StateFlow<StorageUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch { repository.settings.collect { refreshNow(it.customFolder) } }
    }

    fun refresh() {
        viewModelScope.launch { refreshNow(repository.current().customFolder) }
    }

    fun useDefault() {
        viewModelScope.launch { repository.update { it.copy(customFolder = null) } }
    }

    fun onFolderPicked(uri: Uri) {
        when (val choice = storage.resolvePickedFolder(uri)) {
            is FolderChoice.Accepted ->
                viewModelScope.launch { repository.update { it.copy(customFolder = choice.path) } }
            is FolderChoice.NotOnInternalStorage -> _state.update { it.copy(rejectedFolder = choice.display) }
        }
    }

    fun dismissRejection() = _state.update { it.copy(rejectedFolder = null) }

    fun allFilesAccessIntent() = storage.allFilesAccessIntent()

    private suspend fun refreshNow(customFolder: String?) {
        val display = storage.displayRoot()
        val access = storage.access()
        val low = storage.freeBytes() < LOW_SPACE_BYTES
        _state.update { it.copy(customFolder = customFolder, display = display, access = access, lowSpace = low) }
    }

    private companion object {
        const val LOW_SPACE_BYTES = 500L * 1024 * 1024
    }
}

data class EngineRowState(
    val id: EngineId,
    val capabilities: EngineCapabilities,
    val update: EngineUpdateState?,
)

data class EngineUiState(
    val selected: EngineId = EngineId.Default,
    val engines: List<EngineRowState> = emptyList(),
    /** Engine being updated, or null. */
    val updating: EngineId? = null,
    val checking: Boolean = false,
    val queueBusy: Boolean = false,
    val loggedIn: Boolean = false,
) {
    val restartPending: Boolean get() = engines.any { it.update?.restartPending == true }
    val canReset: Boolean get() = engines.any { it.update?.installed?.builtIn == false } || restartPending
}

/** One-time results shown in a snackbar. */
sealed interface EngineMessage {
    data object UpToDate : EngineMessage
    data class UpdatesFound(val count: Int) : EngineMessage
    data class Result(val result: UpdateResult) : EngineMessage
    data object WasReset : EngineMessage
}

@HiltViewModel
class EngineViewModel @Inject constructor(
    private val repository: SettingsRepository,
    private val updater: EngineUpdater,
    registry: EngineRegistry,
    jobs: JobRepository,
    sessions: SessionRepository,
) : ViewModel() {

    private val busy = MutableStateFlow<Pair<EngineId?, Boolean>>(null to false)
    private val _message = MutableStateFlow<EngineMessage?>(null)
    val message: StateFlow<EngineMessage?> = _message.asStateFlow()

    val state: StateFlow<EngineUiState> = combine(
        repository.settings,
        updater.states.catch { emit(emptyList()) },
        busy,
        jobs.queue,
        sessions.loginState,
    ) { settings, updates, (updating, checking), queue, login ->
        EngineUiState(
            selected = settings.engine,
            engines = registry.all.map { engine ->
                EngineRowState(engine.id, engine.capabilities, updates.firstOrNull { it.engine == engine.id })
            },
            updating = updating,
            checking = checking,
            queueBusy = queue.any { it.status.isActive },
            loggedIn = login is LoginState.LoggedIn,
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        // Rows are there from the first frame; versions fill in once Python is running.
        EngineUiState(engines = registry.all.map { EngineRowState(it.id, it.capabilities, null) }),
    )

    fun select(engine: EngineId) {
        viewModelScope.launch { repository.update { it.copy(engine = engine) } }
    }

    fun check() = exclusive(null, checking = true) {
        val problem = updater.check()
        if (problem != null) {
            EngineMessage.Result(problem)
        } else {
            val found = state.value.engines.count { it.update?.available != null }
            if (found > 0) EngineMessage.UpdatesFound(found) else EngineMessage.UpToDate
        }
    }

    fun update(engine: EngineId) = exclusive(engine, checking = false) { EngineMessage.Result(updater.update(engine)) }

    fun reset() = exclusive(null, checking = false) {
        updater.resetToBuiltIn()
        EngineMessage.WasReset
    }

    fun messageShown() {
        _message.value = null
    }

    private fun exclusive(engine: EngineId?, checking: Boolean, block: suspend () -> EngineMessage) {
        if (busy.value != IDLE) return
        busy.value = engine to checking
        viewModelScope.launch {
            try {
                _message.value = block()
            } finally {
                busy.value = IDLE
            }
        }
    }

    private companion object {
        val IDLE: Pair<EngineId?, Boolean> = null to false
    }
}
