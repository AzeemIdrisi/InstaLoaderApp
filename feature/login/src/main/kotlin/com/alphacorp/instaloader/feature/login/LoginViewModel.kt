package com.alphacorp.instaloader.feature.login

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.alphacorp.instaloader.core.common.ApplicationScope
import com.alphacorp.instaloader.core.common.IoDispatcher
import com.alphacorp.instaloader.core.data.CookieImportResult
import com.alphacorp.instaloader.core.data.SessionRepository
import com.alphacorp.instaloader.core.model.LoginState
import com.alphacorp.instaloader.core.model.Session
import com.alphacorp.instaloader.core.python.PythonEngineRunner
import com.alphacorp.instaloader.core.python.SessionCheck
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class FileProblem { NOT_READABLE, NO_LOGIN, EXPIRED }

data class LoginUiState(
    val login: LoginState = LoginState.LoggedOut,
    val loaded: Boolean = false,
    /** Showing Instagram's own page. */
    val webOpen: Boolean = false,
    /** A login was found and is being checked and stored. */
    val finishing: Boolean = false,
    val checking: Boolean = false,
    /** The last check could not reach Instagram. */
    val checkFailed: Boolean = false,
    val fileProblem: FileProblem? = null,
    val saveFailed: Boolean = false,
    /** Instagram did not accept the login it had just issued. */
    val rejected: Boolean = false,
)

@HiltViewModel
class LoginViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val sessions: SessionRepository,
    private val runner: PythonEngineRunner,
    @param:IoDispatcher private val io: CoroutineDispatcher,
    @param:ApplicationScope private val appScope: CoroutineScope,
) : ViewModel() {

    private val local = MutableStateFlow(LoginUiState())

    val state: StateFlow<LoginUiState> =
        combine(local, sessions.loginState) { screen, login -> screen.copy(login = login, loaded = true) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LoginUiState())

    init {
        check()
    }

    fun openWeb() {
        // Start clean, so switching accounts does not land in the old one.
        clearWebCookies()
        local.update { it.copy(webOpen = true, saveFailed = false, rejected = false) }
    }

    fun closeWeb() {
        if (local.value.finishing) return
        clearWebCookies()
        local.update { it.copy(webOpen = false) }
    }

    /** Called after each page of the login; does nothing until the login is complete. */
    fun onPageShown(url: String) {
        if (local.value.finishing || !local.value.webOpen || isUnfinished(url)) return
        val session = sessionFromCookieHeader(CookieManager.getInstance().getCookie(INSTAGRAM_URL)) ?: return
        local.update { it.copy(finishing = true) }
        // In the app's scope: a login that has succeeded is kept even when the screen goes away now.
        appScope.launch {
            val check = runner.whoAmI(session)
            val found = check as? SessionCheck.Valid
            val rejected = check == SessionCheck.Invalid
            val saved = !rejected && trySave(session.copy(username = found?.username), found?.avatarUrl)
            clearWebCookies()
            local.update {
                it.copy(webOpen = false, finishing = false, saveFailed = !saved && !rejected, rejected = rejected)
            }
        }
    }

    override fun onCleared() {
        // While finishing, the job above still needs nothing from the web view and clears it itself.
        if (local.value.webOpen && !local.value.finishing) clearWebCookies()
    }

    fun messageShown() = local.update { it.copy(saveFailed = false, rejected = false) }

    fun importFile(uri: Uri) {
        local.update { it.copy(finishing = true, fileProblem = null) }
        viewModelScope.launch {
            val problem = importFrom(uri)
            local.update { it.copy(finishing = false, fileProblem = problem) }
        }
    }

    fun dismissFileProblem() = local.update { it.copy(fileProblem = null) }

    fun logOut() {
        viewModelScope.launch {
            sessions.logOut()
            clearWebCookies()
        }
    }

    private fun check() {
        viewModelScope.launch {
            val session = sessions.usableSession() ?: return@launch
            local.update { it.copy(checking = true) }
            val result = runner.whoAmI(session)
            // The login may have been replaced or removed while Instagram was answering.
            if (sessions.session()?.cookies == session.cookies) {
                when (result) {
                    is SessionCheck.Valid -> trySave(session.copy(username = result.username), result.avatarUrl)
                    SessionCheck.Invalid -> sessions.markExpired(session)
                    SessionCheck.Unknown -> Unit
                }
            }
            local.update { it.copy(checking = false, checkFailed = result == SessionCheck.Unknown) }
        }
    }

    private suspend fun importFrom(uri: Uri): FileProblem? {
        val text = try {
            withContext(io) { context.contentResolver.readSmallText(uri) }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        } ?: return FileProblem.NOT_READABLE
        // A login that works now must survive a file that turns out to be useless.
        val previous = sessions.session()
        val previousExpired = previous != null && sessions.usableSession() == null
        return try {
            when (sessions.importCookiesTxt(text)) {
                CookieImportResult.NotACookieFile -> FileProblem.NOT_READABLE
                CookieImportResult.NoInstagramLogin -> FileProblem.NO_LOGIN
                is CookieImportResult.Imported -> verifyImport(previous, previousExpired)
            }
        } catch (_: IOException) {
            local.update { it.copy(saveFailed = true) }
            null
        }
    }

    private suspend fun verifyImport(previous: Session?, previousExpired: Boolean): FileProblem? {
        val imported = sessions.session() ?: return FileProblem.NO_LOGIN
        return when (val result = runner.whoAmI(imported)) {
            is SessionCheck.Valid -> {
                sessions.save(imported.copy(username = result.username), result.avatarUrl)
                null
            }
            SessionCheck.Invalid -> {
                if (previous == null) {
                    sessions.logOut()
                } else {
                    sessions.save(previous)
                    if (previousExpired) sessions.markExpired(previous)
                }
                FileProblem.EXPIRED
            }
            SessionCheck.Unknown -> null
        }
    }

    private suspend fun trySave(session: Session, avatarUrl: String?): Boolean = try {
        sessions.save(session, avatarUrl)
        true
    } catch (_: IOException) {
        false
    }

    /** The app keeps its own encrypted copy; none is left behind in the web view. */
    private fun clearWebCookies() {
        try {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
        } catch (_: RuntimeException) {
            // No WebView on this phone, so there are no web cookies either.
        }
    }

    private fun ContentResolver.readSmallText(uri: Uri): String? = openInputStream(uri)?.use { stream ->
        val buffer = ByteArray(MAX_FILE_BYTES + 1)
        var size = 0
        while (size < buffer.size) {
            val read = stream.read(buffer, size, buffer.size - size)
            if (read < 0) break
            size += read
        }
        if (size > MAX_FILE_BYTES) null else String(buffer, 0, size, Charsets.UTF_8)
    }

    private companion object {
        const val MAX_FILE_BYTES = 2 * 1024 * 1024
    }
}
