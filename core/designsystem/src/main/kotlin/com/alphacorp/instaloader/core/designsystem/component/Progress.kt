package com.alphacorp.instaloader.core.designsystem.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.alphacorp.instaloader.core.designsystem.theme.AppMotion

/**
 * Full-width progress bar; a null [fraction] means the end is unknown. With animations turned off
 * an endless bar would freeze and look stuck, so [reducedMotionText] is shown instead, or nothing
 * when a status text is already next to it.
 */
@Composable
fun InlineProgress(
    fraction: Float?,
    modifier: Modifier = Modifier,
    reducedMotionText: String? = null,
) {
    if (fraction != null) {
        val shown by animateFloatAsState(
            targetValue = fraction.coerceIn(0f, 1f),
            animationSpec = AppMotion.progress(),
            label = "progress",
        )
        LinearProgressIndicator(progress = { shown }, modifier = modifier.fillMaxWidth())
    } else if (!AppMotion.reduced) {
        LinearProgressIndicator(modifier = modifier.fillMaxWidth())
    } else if (reducedMotionText != null) {
        Supporting(reducedMotionText, modifier)
    }
}
