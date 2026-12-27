package com.alphacorp.instaloader.feature.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.alphacorp.instaloader.core.common.Clock
import com.alphacorp.instaloader.core.common.NetworkMonitor
import com.alphacorp.instaloader.core.data.JobRepository
import com.alphacorp.instaloader.core.data.SessionRepository
import com.alphacorp.instaloader.core.data.SettingsRepository
import com.alphacorp.instaloader.core.designsystem.component.JobRowContext
import com.alphacorp.instaloader.core.model.AppSettings
import com.alphacorp.instaloader.core.model.DownloadChoices
import com.alphacorp.instaloader.core.model.DownloadJob
import com.alphacorp.instaloader.core.model.DownloadTarget
import com.alphacorp.instaloader.core.model.EngineCapabilities
import com.alphacorp.instaloader.core.model.EngineId
import com.alphacorp.instaloader.core.model.ErrorCode
import com.alphacorp.instaloader.core.model.InstagramInputParser
import com.alphacorp.instaloader.core.model.JobStatus
import com.alphacorp.instaloader.core.model.LoginState
import com.alphacorp.instaloader.core.model.ParsedInput
import com.alphacorp.instaloader.core.model.ProfileSection
import com.alphacorp.instaloader.core.model.TargetPreview
import com.alphacorp.instaloader.core.storage.DownloadStorage
import com.alphacorp.instaloader.core.storage.StorageAccess
import com.alphacorp.instaloader.downloadservice.DownloadController
import com.alphacorp.instaloader.engine.api.EngineRegistry
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class Lookup { NONE, LOADING, FAILED, DONE }

data class HomeUiState(
    val target: DownloadTarget? = null,
    val preview: TargetPreview? = null,
    val lookup: Lookup = Lookup.NONE,
    val showInputError: Boolean = false,
    val decision: HomeDecision = HomeDecision(HomeAction.PASTE),
    val choices: DownloadChoices = DownloadChoices(),
    val capabilities: EngineCapabilities? = null,
    val engine: EngineId = EngineId.Default,
    val login: LoginState = LoginState.LoggedOut,
    val videosOff: Boolean = false,
    /** When this target was last downloaded, if it was. */
    val lastDownloadedAt: Long? = null,
    val current: DownloadJob? = null,
    val waiting: Int = 0,
    val recent: List<DownloadJob> = emptyList(),
    val loaded: Boolean = false,
) {
    val loggedIn: Boolean get() = login is LoginState.LoggedIn
    val rowContext: JobRowContext get() = JobRowContext(loggedIn, engine)
}

sealed interface HomeEvent {
    data class RequestAccess(val access: StorageAccess) : HomeEvent
    data object Queued : HomeEvent
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class HomeViewModel @Inject constructor(
    private val saved: SavedStateHandle,
    private val settings: SettingsRepository,
    private val sessions: SessionRepository,
    private val jobs: JobRepository,
    private val engines: EngineRegistry,
    private val controller: DownloadController,
    private val storage: DownloadStorage,
    private val clock: Clock,
    network: NetworkMonitor,
) : ViewModel() {

    /** Compose state, not a flow: a text field must see its own edits in the same frame. */
    var input by mutableStateOf(saved[KEY_INPUT] ?: "")
        private set

    private data class LookupResult(val key: String, val state: Lookup, val preview: TargetPreview? = null)

    private data class Typed(
        val parsed: ParsedInput,
        val settled: Boolean,
        val lookup: LookupResult?,
        val choices: DownloadChoices?,
        val lastDownloadedAt: Long?,
    )

    private data class Environment(
        val settings: AppSettings,
        val login: LoginState,
        val online: Boolean,
        val access: StorageAccess,
    )

    private val text = MutableStateFlow(input)
    private val lookup = MutableStateFlow<LookupResult?>(null)
    private val choices = MutableStateFlow<DownloadChoices?>(null)
    private val access = MutableStateFlow(StorageAccess.READY)
    private var lookupJob: Job? = null

    private val eventChannel = Channel<HomeEvent>(Channel.BUFFERED)
    val events: Flow<HomeEvent> = eventChannel.receiveAsFlow()

    private val settledText = text.transformLatest { value ->
        emit(value to false)
        delay(TYPING_PAUSE_MS)
        emit(value to true)
    }

    private val lastDownload = combine(text, lookup) { value, found -> targetOf(value, found)?.key }
        .transformLatest { key ->
            emit(null)
            if (key != null) emit(jobs.lastFinishedFor(key)?.finishedAt)
        }

    private val typed = combine(settledText, lookup, choices, lastDownload) { (value, settled), found, picked, last ->
        val parsed = InstagramInputParser.parse(value)
        val target = targetOf(value, found)
        Typed(if (target != null) ParsedInput.Recognised(target) else parsed, settled, found, picked, last)
    }

    private val environment = combine(settings.settings, sessions.loginState, network.isOnline, access, ::Environment)

    val state: StateFlow<HomeUiState> =
        combine(typed, environment, jobs.queue, jobs.recent(RECENT_SCAN), ::buildState)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

    init {
        refreshAccess()
        // Load Python early so the first lookup does not spend its time limit on it.
        viewModelScope.launch { engines[settings.current().engine].version() }
        if (input.isNotBlank()) lookUp()
    }

    fun onInputChange(value: String) {
        replaceInput(value)
    }

    /** Pasted or shared text: keeps just the link when it sits inside a sentence. */
    fun onTextReceived(value: String) {
        val trimmed = value.trim()
        val target = (InstagramInputParser.parse(trimmed) as? ParsedInput.Recognised)?.target
        replaceInput(if (target != null && trimmed.any(Char::isWhitespace)) target.url else trimmed)
        lookUp()
    }

    fun clearInput() = replaceInput("")

    fun setChoices(value: DownloadChoices) {
        choices.value = value
    }

    fun refreshAccess() {
        viewModelScope.launch { access.value = storage.access() }
    }

    fun download() {
        viewModelScope.launch {
            // Read again: the answer may have changed since the screen was drawn.
            val now = storage.access()
            access.value = now
            if (now != StorageAccess.READY) {
                eventChannel.send(HomeEvent.RequestAccess(now))
                return@launch
            }
            val current = state.value
            val target = current.target ?: return@launch
            controller.enqueue(target, current.choices)
            clearInput()
            choices.value = null
            eventChannel.send(HomeEvent.Queued)
        }
    }

    fun requestAccess() {
        viewModelScope.launch { eventChannel.send(HomeEvent.RequestAccess(storage.access())) }
    }

    fun cancel(jobId: Long) {
        viewModelScope.launch { controller.cancel(jobId) }
    }

    fun resume(jobId: Long) {
        viewModelScope.launch { controller.resume(jobId) }
    }

    /** Runs the same request again; items that were saved are skipped. */
    fun retryFailed(job: DownloadJob) {
        viewModelScope.launch { controller.enqueue(job.target, job.choices) }
    }

    private fun replaceInput(value: String) {
        val before = InstagramInputParser.parse(input)
        input = value
        saved[KEY_INPUT] = value
        text.value = value
        if (InstagramInputParser.parse(value) != before) {
            lookupJob?.cancel()
            lookup.value = null
        }
    }

    /** Runs only for pasted and shared text, because every lookup uses up Instagram's patience. */
    private fun lookUp() {
        val target = (InstagramInputParser.parse(input) as? ParsedInput.Recognised)?.target ?: return
        lookupJob?.cancel()
        lookupJob = viewModelScope.launch {
            val engine = engines[settings.settings.first().engine]
            if (!engine.capabilities.supports(target.type)) return@launch
            lookup.value = LookupResult(target.key, Lookup.LOADING)
            val preview = engine.resolve(target, sessions.usableSession())
            lookup.value = LookupResult(target.key, if (preview == null) Lookup.FAILED else Lookup.DONE, preview)
        }
    }

    /** The typed target, replaced by the real one once a share link has been followed. */
    private fun targetOf(value: String, found: LookupResult?): DownloadTarget? {
        val target = (InstagramInputParser.parse(value) as? ParsedInput.Recognised)?.target ?: return null
        val resolved = found?.takeIf { it.key == target.key }?.preview?.resolvedUrl
        if (target !is DownloadTarget.Link || resolved == null) return target
        val real = (InstagramInputParser.parse(resolved) as? ParsedInput.Recognised)?.target
        return real?.takeUnless { it is DownloadTarget.Link } ?: target
    }

    private fun buildState(
        typed: Typed,
        env: Environment,
        queue: List<DownloadJob>,
        recent: List<DownloadJob>,
    ): HomeUiState {
        val target = (typed.parsed as? ParsedInput.Recognised)?.target
        val capabilities = engines[env.settings.engine].capabilities
        val loggedIn = env.login is LoginState.LoggedIn
        val picked = typed.choices ?: env.settings.lastChoices
        val effective = when (target) {
            is DownloadTarget.Profile ->
                picked.copy(sections = usableSections(picked.sections, capabilities, loggedIn).ifEmpty { picked.sections })
            // A hashtag has no end, so it always needs a limit.
            is DownloadTarget.Hashtag ->
                picked.copy(sections = setOf(ProfileSection.POSTS), limit = picked.limit ?: DownloadChoices.DEFAULT_LIMIT)
            else -> picked
        }
        val active = queue.filter { it.status.isActive }
        val now = clock.now()
        return HomeUiState(
            target = target,
            preview = typed.lookup?.preview,
            lookup = typed.lookup?.state ?: Lookup.NONE,
            showInputError = typed.parsed == ParsedInput.NotRecognised && typed.settled,
            decision = decide(
                HomeSituation(
                    parsed = typed.parsed,
                    capabilities = capabilities,
                    login = env.login,
                    choices = effective,
                    preview = typed.lookup?.preview,
                    access = env.access,
                    alreadyQueued = target != null && active.any { it.target.key == target.key },
                    queueBusy = active.isNotEmpty(),
                    online = env.online,
                    rateLimited = recent.any {
                        it.errorCode == ErrorCode.RATE_LIMITED && now - (it.finishedAt ?: 0) < RATE_LIMIT_WINDOW_MS
                    },
                ),
            ),
            choices = effective,
            capabilities = capabilities,
            engine = env.settings.engine,
            login = env.login,
            videosOff = !env.settings.options.videos,
            lastDownloadedAt = typed.lastDownloadedAt,
            current = active.firstOrNull { it.status != JobStatus.QUEUED } ?: active.firstOrNull(),
            waiting = (active.size - 1).coerceAtLeast(0),
            recent = recent.take(RECENT_SHOWN),
            loaded = true,
        )
    }

    private companion object {
        const val KEY_INPUT = "input"
        const val TYPING_PAUSE_MS = 600L
        const val RECENT_SHOWN = 3
        const val RECENT_SCAN = 10
        const val RATE_LIMIT_WINDOW_MS = 30 * 60 * 1000L
    }
}
