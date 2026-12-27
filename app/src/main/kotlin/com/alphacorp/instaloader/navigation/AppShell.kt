package com.alphacorp.instaloader.navigation

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.alphacorp.instaloader.AppRequest
import com.alphacorp.instaloader.MainViewModel
import com.alphacorp.instaloader.R
import com.alphacorp.instaloader.core.designsystem.component.AppNavItem
import com.alphacorp.instaloader.core.designsystem.component.AppNavigationSuite
import com.alphacorp.instaloader.core.designsystem.icon.AppIcon
import com.alphacorp.instaloader.feature.downloads.DownloadsNavigation
import com.alphacorp.instaloader.feature.downloads.DownloadsScreen
import com.alphacorp.instaloader.feature.downloads.DownloadsTab
import com.alphacorp.instaloader.feature.downloads.JobDetailsScreen
import com.alphacorp.instaloader.feature.home.HomeNavigation
import com.alphacorp.instaloader.feature.home.HomeScreen
import com.alphacorp.instaloader.feature.login.LoginScreen
import com.alphacorp.instaloader.feature.settings.AboutScreen
import com.alphacorp.instaloader.feature.settings.AdvancedScreen
import com.alphacorp.instaloader.feature.settings.AppearanceScreen
import com.alphacorp.instaloader.feature.settings.EngineScreen
import com.alphacorp.instaloader.feature.settings.FilesScreen
import com.alphacorp.instaloader.feature.settings.SaveLocationScreen
import com.alphacorp.instaloader.feature.settings.SettingsNavigation
import com.alphacorp.instaloader.feature.settings.SettingsScreen

/** The three tabs and everything they open. */
@Composable
fun AppShell(viewModel: MainViewModel, activeDownloads: Int) {
    val navigator = rememberNavigator()
    val request by viewModel.request.collectAsStateWithLifecycle()
    var sharedText by rememberSaveable { mutableStateOf<String?>(null) }
    var downloadsTab by rememberSaveable { mutableStateOf<DownloadsTab?>(null) }

    var fullScreen by remember { mutableStateOf(false) }

    LaunchedEffect(request) {
        when (val wanted = request) {
            is AppRequest.Shared -> {
                sharedText = wanted.text
                navigator.toRoot(AppTab.HOME)
            }
            is AppRequest.Job -> navigator.open(AppTab.DOWNLOADS, Destination.Job(wanted.id))
            AppRequest.Queue -> {
                downloadsTab = DownloadsTab.QUEUE
                navigator.toRoot(AppTab.DOWNLOADS)
            }
            null -> return@LaunchedEffect
        }
        viewModel.requestHandled()
    }

    val downloadsNavigation = remember(navigator) {
        DownloadsNavigation(
            openJob = { navigator.push(Destination.Job(it)) },
            openLogin = { navigator.push(Destination.Login) },
            openEngine = { navigator.push(Destination.Engine(it)) },
            openSaveLocation = { navigator.push(Destination.SaveLocation) },
            openAdvanced = { navigator.push(Destination.Advanced) },
        )
    }
    val homeNavigation = remember(navigator) {
        HomeNavigation(
            openLogin = { navigator.push(Destination.Login) },
            openEngine = { navigator.push(Destination.Engine(it)) },
            openQueue = {
                downloadsTab = DownloadsTab.QUEUE
                navigator.toRoot(AppTab.DOWNLOADS)
            },
            openHistory = {
                downloadsTab = DownloadsTab.HISTORY
                navigator.toRoot(AppTab.DOWNLOADS)
            },
            openJob = { navigator.push(Destination.Job(it)) },
            openSaveLocation = { navigator.push(Destination.SaveLocation) },
            openAdvanced = { navigator.push(Destination.Advanced) },
        )
    }
    val settingsNavigation = remember(navigator) {
        SettingsNavigation(
            openEngine = { navigator.push(Destination.Engine()) },
            openLogin = { navigator.push(Destination.Login) },
            openSaveLocation = { navigator.push(Destination.SaveLocation) },
            openFiles = { navigator.push(Destination.Files) },
            openAppearance = { navigator.push(Destination.Appearance) },
            openAdvanced = { navigator.push(Destination.Advanced) },
            openAbout = { navigator.push(Destination.About) },
        )
    }

    val screen: @Composable (Destination) -> Unit = { destination ->
        val back: () -> Unit = navigator::back
        when (destination) {
            Destination.Home -> HomeScreen(homeNavigation, sharedText, onSharedTextUsed = { sharedText = null })
            Destination.Downloads -> DownloadsScreen(downloadsNavigation, downloadsTab, onTabShown = { downloadsTab = null })
            is Destination.Job -> JobDetailsScreen(destination.id, downloadsNavigation, back)
            Destination.Settings -> SettingsScreen(settingsNavigation)
            is Destination.Engine -> EngineScreen(destination.forTarget, back)
            Destination.SaveLocation -> SaveLocationScreen(back)
            Destination.Files -> FilesScreen(back)
            Destination.Appearance -> AppearanceScreen(back)
            Destination.Advanced -> AdvancedScreen(back)
            Destination.About -> AboutScreen(back)
            Destination.Login -> LoginScreen(back, onFullScreen = { fullScreen = it })
        }
    }

    // Each tab keeps its own decorated entries, so its scroll positions and view models survive
    // while another tab is showing.
    val home = tabEntries(navigator.state, AppTab.HOME, screen)
    val downloads = tabEntries(navigator.state, AppTab.DOWNLOADS, screen)
    val settings = tabEntries(navigator.state, AppTab.SETTINGS, screen)
    // Home lies below the other tabs, because that is where Back leads.
    val shown = when (navigator.state.tab) {
        AppTab.HOME -> home
        AppTab.DOWNLOADS -> home + downloads
        AppTab.SETTINGS -> home + settings
    }

    AppNavigationSuite(
        selected = navigator.state.tab.ordinal,
        items = listOf(
            AppNavItem(stringResource(R.string.tab_home), AppIcon.Home, AppIcon.HomeFilled),
            AppNavItem(
                stringResource(R.string.tab_downloads), AppIcon.Download, AppIcon.DownloadFilled, activeDownloads,
            ),
            AppNavItem(stringResource(R.string.tab_settings), AppIcon.Settings, AppIcon.SettingsFilled),
        ),
        onSelect = { navigator.select(AppTab.entries[it]) },
        visible = !fullScreen,
    ) {
        NavDisplay(entries = shown, modifier = Modifier.fillMaxSize(), onBack = navigator::back)
    }
}

@Composable
private fun tabEntries(
    state: NavState,
    tab: AppTab,
    screen: @Composable (Destination) -> Unit,
): List<NavEntry<Destination>> = rememberDecoratedNavEntries(
    backStack = state.stack(tab),
    entryDecorators = listOf(
        rememberSaveableStateHolderNavEntryDecorator(),
        rememberViewModelStoreNavEntryDecorator(),
    ),
    // The tab is part of the key: Login can be open in two tabs at once.
    entryProvider = { destination ->
        NavEntry(key = destination, contentKey = "$tab/$destination") { screen(it) }
    },
)
