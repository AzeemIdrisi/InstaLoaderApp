package com.alphacorp.instaloader.core.designsystem.theme

import android.app.UiModeManager
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.alphacorp.instaloader.core.model.ThemeMode

/**
 * The app theme. Wallpaper colours are used on Android 12 and later when [dynamicColor] is on;
 * otherwise the blue fallback schemes, in the contrast level the system asks for.
 */
@Composable
fun AppTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val dark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val context = LocalContext.current
    val colorScheme = if (dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        // Dynamic schemes already follow the system contrast setting.
        if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        fallbackColorScheme(dark, rememberSystemContrast())
    }

    CompositionLocalProvider(LocalReducedMotion provides rememberReducedMotion()) {
        MaterialTheme(
            colorScheme = colorScheme,
            motionScheme = MotionScheme.expressive(),
            shapes = AppShapes,
            typography = AppTypography,
            content = content,
        )
    }
}

internal fun fallbackColorScheme(dark: Boolean, contrast: Float): ColorScheme = when {
    contrast >= HIGH_CONTRAST -> if (dark) DarkHighColorScheme else LightHighColorScheme
    contrast >= MEDIUM_CONTRAST -> if (dark) DarkMediumColorScheme else LightMediumColorScheme
    else -> if (dark) DarkStandardColorScheme else LightStandardColorScheme
}

// The system reports 0 (standard), 0.5 (medium) or 1 (high); the cut-offs sit between them.
private const val MEDIUM_CONTRAST = 0.25f
private const val HIGH_CONTRAST = 0.75f

/** System contrast from 0 (standard) to 1 (high). Always 0 before Android 14. */
@Composable
private fun rememberSystemContrast(): Float =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        rememberSystemContrastApi34()
    } else {
        0f
    }

@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
@Composable
private fun rememberSystemContrastApi34(): Float {
    val context = LocalContext.current.applicationContext
    val uiModeManager = remember(context) {
        context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
    } ?: return 0f
    var contrast by remember(uiModeManager) { mutableFloatStateOf(uiModeManager.contrast) }
    DisposableEffect(uiModeManager) {
        val listener = UiModeManager.ContrastChangeListener { contrast = it }
        uiModeManager.addContrastChangeListener(ContextCompat.getMainExecutor(context), listener)
        // The setting may have changed between the first read and the listener being added.
        contrast = uiModeManager.contrast
        onDispose { uiModeManager.removeContrastChangeListener(listener) }
    }
    return contrast
}
