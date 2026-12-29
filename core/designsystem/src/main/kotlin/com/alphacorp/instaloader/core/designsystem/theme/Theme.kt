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
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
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
 * The app theme: the app's own blue, in the contrast level the system asks for, or wallpaper
 * colours on Android 12 and later when [dynamicColor] is on.
 */
@Composable
fun AppTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val dark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val colorScheme = appColorScheme(dark, dynamicColor)

    CompositionLocalProvider(
        LocalReducedMotion provides rememberReducedMotion(),
        LocalBrandColors provides brandColors(colorScheme, dark),
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            motionScheme = MotionScheme.expressive(),
            shapes = AppShapes,
            typography = AppTypography,
            content = content,
        )
    }
}

/** Fills of the two places that carry the brand: the Home header and the main button. */
@Immutable
data class BrandColors(val header: Color, val onHeader: Color, val button: Color, val onButton: Color)

val LocalBrandColors = staticCompositionLocalOf {
    BrandColors(header = BrandBlue, onHeader = Color.White, button = BrandBlue, onButton = Color.White)
}

internal fun brandColors(scheme: ColorScheme, dark: Boolean): BrandColors = when {
    scheme === LightStandardColorScheme || scheme === DarkStandardColorScheme ->
        BrandColors(header = BrandBlue, onHeader = Color.White, button = BrandBlue, onButton = Color.White)
    // A dark theme's primary is pale: right for a button, glaring as a large header.
    dark -> BrandColors(scheme.primaryContainer, scheme.onPrimaryContainer, scheme.primary, scheme.onPrimary)
    else -> BrandColors(scheme.primary, scheme.onPrimary, scheme.primary, scheme.onPrimary)
}

@Composable
private fun appColorScheme(dark: Boolean, dynamicColor: Boolean): ColorScheme {
    val context = LocalContext.current
    return if (dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        // Dynamic schemes already follow the system contrast setting.
        if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        blueColorScheme(dark, rememberSystemContrast())
    }
}

/** The colours a choice in Settings leads to: header, then the two container tones. */
@Composable
fun themeSwatch(dynamicColor: Boolean): List<Color> {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val scheme = appColorScheme(dark, dynamicColor)
    return listOf(brandColors(scheme, dark).header, scheme.secondaryContainer, scheme.tertiary)
}

internal fun blueColorScheme(dark: Boolean, contrast: Float): ColorScheme = when {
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
