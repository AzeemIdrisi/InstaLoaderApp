package com.alphacorp.instaloader.core.model

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** Everything the user can change in Settings. */
data class AppSettings(
    val engine: EngineId = EngineId.Default,
    val options: DownloadOptions = DownloadOptions(),
    /** Choices used for the last profile download, offered again next time. */
    val lastChoices: DownloadChoices = DownloadChoices(),
    /** Absolute path of a user-picked folder on primary storage; null means the default folder. */
    val customFolder: String? = null,
    val theme: ThemeMode = ThemeMode.SYSTEM,
    /** Wallpaper colours instead of the app's own blue. */
    val dynamicColor: Boolean = false,
)

/** State of the user's Instagram login. */
sealed interface LoginState {
    data object LoggedOut : LoginState
    data class LoggedIn(val username: String?, val avatarUrl: String? = null) : LoginState
    /** A login exists but Instagram no longer accepts it. */
    data class Expired(val username: String?) : LoginState
}
