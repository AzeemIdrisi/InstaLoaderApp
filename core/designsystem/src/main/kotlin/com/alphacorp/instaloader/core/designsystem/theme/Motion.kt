package com.alphacorp.instaloader.core.designsystem.theme

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize

/** True when the user turned animations off (animator duration scale 0). Set by [AppTheme]. */
val LocalReducedMotion = staticCompositionLocalOf { false }

/**
 * The only animation specs the app uses, one per animation the design allows. Everything reads
 * the theme's motion scheme here, so a change in the Material motion API touches this file only.
 * With animations turned off in system settings every spec becomes instant.
 */
object AppMotion {

    val reduced: Boolean
        @Composable @ReadOnlyComposable
        get() = LocalReducedMotion.current

    /** Primary button label crossfade, and other alpha changes on content that stays in place. */
    @Composable
    fun fade(): FiniteAnimationSpec<Float> =
        if (reduced) snap() else MaterialTheme.motionScheme.fastEffectsSpec()

    /** Target row and choices row growing or shrinking under the field. */
    @Composable
    fun resize(): FiniteAnimationSpec<IntSize> =
        if (reduced) snap() else MaterialTheme.motionScheme.fastSpatialSpec()

    /** List rows moving to a new position. Pass to `Modifier.animateItem(placementSpec = …)`. */
    @Composable
    fun placement(): FiniteAnimationSpec<IntOffset> =
        if (reduced) snap() else MaterialTheme.motionScheme.fastSpatialSpec()

    /** Determinate progress moving to a new value. */
    @Composable
    fun progress(): FiniteAnimationSpec<Float> =
        if (reduced) snap() else MaterialTheme.motionScheme.defaultEffectsSpec()
}

@Composable
internal fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current.applicationContext
    var reduced by remember(context) { mutableStateOf(readAnimatorScale(context) == 0f) }
    DisposableEffect(context) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                reduced = readAnimatorScale(context) == 0f
            }
        }
        context.contentResolver.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
            false,
            observer,
        )
        onDispose { context.contentResolver.unregisterContentObserver(observer) }
    }
    return reduced
}

private fun readAnimatorScale(context: Context): Float =
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
