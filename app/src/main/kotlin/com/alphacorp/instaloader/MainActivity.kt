package com.alphacorp.instaloader

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.alphacorp.instaloader.core.designsystem.theme.AppTheme
import com.alphacorp.instaloader.core.model.ThemeMode
import com.alphacorp.instaloader.downloadservice.DownloadIntents
import com.alphacorp.instaloader.navigation.AppShell
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // After a rotation the intent is still the old one and has been handled already.
        if (savedInstanceState == null) handle(intent)
        setContent {
            // Null for the few milliseconds the settings need, so the wrong theme never flashes.
            val settings by viewModel.settings.collectAsStateWithLifecycle()
            val badge by viewModel.activeCount.collectAsStateWithLifecycle()
            val current = settings ?: return@setContent
            val dark = when (current.theme) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            // Runs before the effects of the screens below, so Home can match its own header.
            DisposableEffect(dark) {
                val style = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose {}
            }
            AppTheme(themeMode = current.theme, dynamicColor = current.dynamicColor) {
                AppShell(viewModel = viewModel, activeDownloads = badge)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        // Reopened from Recents, a finished task gets the intent it was first started with again.
        if (intent != null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        when (intent?.action) {
            Intent.ACTION_SEND ->
                // Not getStringExtra: some apps share styled text, which that would drop.
                intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.let { viewModel.request(AppRequest.Shared(it)) }
            DownloadIntents.ACTION_OPEN_JOB -> {
                val id = intent.getLongExtra(DownloadIntents.EXTRA_JOB_ID, NO_JOB)
                viewModel.request(if (id == NO_JOB) AppRequest.Queue else AppRequest.Job(id))
            }
            DownloadIntents.ACTION_OPEN_QUEUE -> viewModel.request(AppRequest.Queue)
        }
    }

    private companion object {
        const val NO_JOB = -1L
    }
}
