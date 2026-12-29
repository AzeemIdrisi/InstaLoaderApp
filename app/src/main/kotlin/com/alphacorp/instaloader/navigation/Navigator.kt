package com.alphacorp.instaloader.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.alphacorp.instaloader.core.model.TargetType
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

@Serializable
enum class AppTab { HOME, DOWNLOADS, SETTINGS }

/** Every screen of the app. */
@Serializable
sealed interface Destination {
    @Serializable @SerialName("home") data object Home : Destination
    @Serializable @SerialName("downloads") data object Downloads : Destination
    @Serializable @SerialName("job") data class Job(val id: Long) : Destination
    @Serializable @SerialName("settings") data object Settings : Destination
    @Serializable @SerialName("engine") data class Engine(val forTarget: TargetType? = null) : Destination
    @Serializable @SerialName("location") data object SaveLocation : Destination
    @Serializable @SerialName("files") data object Files : Destination
    @Serializable @SerialName("appearance") data object Appearance : Destination
    @Serializable @SerialName("advanced") data object Advanced : Destination
    @Serializable @SerialName("about") data object About : Destination
    @Serializable @SerialName("login") data object Login : Destination
}

/** One back stack per tab. Never empty: the first entry is the tab's own screen. */
@Serializable
data class NavState(
    val tab: AppTab = AppTab.HOME,
    val home: List<Destination> = listOf(Destination.Home),
    val downloads: List<Destination> = listOf(Destination.Downloads),
    val settings: List<Destination> = listOf(Destination.Settings),
) {
    fun stack(tab: AppTab): List<Destination> = when (tab) {
        AppTab.HOME -> home
        AppTab.DOWNLOADS -> downloads
        AppTab.SETTINGS -> settings
    }

    private fun withStack(tab: AppTab, stack: List<Destination>): NavState = when (tab) {
        AppTab.HOME -> copy(home = stack)
        AppTab.DOWNLOADS -> copy(downloads = stack)
        AppTab.SETTINGS -> copy(settings = stack)
    }

    /** Opens [destination] on top of the current tab. A second tap does not open it twice. */
    fun push(destination: Destination): NavState {
        val current = stack(tab)
        return if (current.last() == destination) this else withStack(tab, current + destination)
    }

    /** Switches tab and keeps where it was; picking the current tab goes back to its first screen. */
    fun select(tab: AppTab): NavState = if (tab == this.tab) toRoot(tab) else copy(tab = tab)

    /** Shows the first screen of [tab]. */
    fun toRoot(tab: AppTab): NavState = withStack(tab, stack(tab).take(1)).copy(tab = tab)

    /** Shows [destination] in [tab] with only the tab's first screen below it. */
    fun open(tab: AppTab, destination: Destination): NavState = toRoot(tab).push(destination)

    /** Null when there is nothing left to go back to and the app should close. */
    fun back(): NavState? {
        val current = stack(tab)
        return when {
            current.size > 1 -> withStack(tab, current.dropLast(1))
            tab != AppTab.HOME -> copy(tab = AppTab.HOME)
            else -> null
        }
    }
}

class Navigator(initial: NavState) {
    var state by mutableStateOf(initial)
        private set

    fun push(destination: Destination) { state = state.push(destination) }
    fun select(tab: AppTab) { state = state.select(tab) }
    fun toRoot(tab: AppTab) { state = state.toRoot(tab) }
    fun open(tab: AppTab, destination: Destination) { state = state.open(tab, destination) }
    fun back() { state = state.back() ?: state }

    companion object {
        val Saver: Saver<Navigator, String> = Saver(
            save = { Json.encodeToString(NavState.serializer(), it.state) },
            restore = {
                try {
                    Navigator(Json.decodeFromString(NavState.serializer(), it))
                } catch (_: SerializationException) {
                    // Saved by an older version of the app: start at the beginning.
                    null
                }
            },
        )
    }
}

@Composable
fun rememberNavigator(): Navigator = rememberSaveable(saver = Navigator.Saver) { Navigator(NavState()) }
