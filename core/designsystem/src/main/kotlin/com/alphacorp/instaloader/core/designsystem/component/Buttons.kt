package com.alphacorp.instaloader.core.designsystem.component

import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import com.alphacorp.instaloader.core.designsystem.R
import com.alphacorp.instaloader.core.designsystem.icon.AppIcon
import com.alphacorp.instaloader.core.designsystem.icon.imageVector
import com.alphacorp.instaloader.core.designsystem.theme.AppMotion
import com.alphacorp.instaloader.core.designsystem.theme.LocalBrandColors
import com.alphacorp.instaloader.core.designsystem.theme.Sizes
import com.alphacorp.instaloader.core.designsystem.theme.Spacing

/**
 * The one filled button of a screen. Its label may change while the user is reaching for it, so
 * taps are ignored for a moment after every label change.
 */
@Composable
fun PrimaryButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: AppIcon? = null,
    enabled: Boolean = true,
    loading: Boolean = false,
) {
    val guard = remember { LabelChangeGuard(label) }
    SideEffect { guard.onLabel(label) }
    val fade = AppMotion.fade()
    val loadingText = stringResource(R.string.ds_loading)

    Button(
        onClick = { if (guard.allowsTap()) onClick() },
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = Sizes.primaryButton)
            .semantics { if (loading) stateDescription = loadingText },
        enabled = enabled && !loading,
        colors = ButtonDefaults.buttonColors(
            containerColor = LocalBrandColors.current.button,
            contentColor = LocalBrandColors.current.onButton,
        ),
    ) {
        AnimatedContent(
            targetState = ButtonFace(label, icon, loading),
            transitionSpec = { ContentTransform(fadeIn(fade), fadeOut(fade), sizeTransform = null) },
            contentAlignment = Alignment.Center,
            label = "primary button label",
        ) { face ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                when {
                    face.loading -> CircularProgressIndicator(
                        modifier = Modifier.size(Sizes.iconInButton),
                        color = LocalContentColor.current,
                        strokeWidth = Sizes.spinnerStroke,
                    )
                    face.icon != null -> Icon(
                        imageVector = face.icon.imageVector,
                        contentDescription = null,
                        modifier = Modifier.size(Sizes.iconInButton),
                    )
                }
                Text(text = face.label, textAlign = TextAlign.Center)
            }
        }
    }
}

private data class ButtonFace(val label: String, val icon: AppIcon?, val loading: Boolean)

private class LabelChangeGuard(private var label: String) {
    private var changedAt = 0L

    fun onLabel(new: String) {
        if (new == label) return
        label = new
        changedAt = SystemClock.uptimeMillis()
    }

    fun allowsTap(): Boolean = SystemClock.uptimeMillis() - changedAt >= GUARD_MILLIS

    private companion object {
        const val GUARD_MILLIS = 300L
    }
}

/** Tonal button for a useful but not primary action. As wide as its label unless told otherwise. */
@Composable
fun SecondaryButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: AppIcon? = null,
    enabled: Boolean = true,
) {
    FilledTonalButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = Sizes.minTouch),
        enabled = enabled,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Icon(icon.imageVector, contentDescription = null, modifier = Modifier.size(Sizes.iconInButton))
            }
            Text(text = label, textAlign = TextAlign.Center)
        }
    }
}

/** Text-only button for inline and dialog actions. */
@Composable
fun TextAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    destructive: Boolean = false,
) {
    TextButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = Sizes.minTouch),
        enabled = enabled,
        colors = if (destructive) {
            ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
        } else {
            ButtonDefaults.textButtonColors()
        },
    ) {
        Text(text = label, textAlign = TextAlign.Center)
    }
}

/** Icon-only button. [contentDescription] is what a screen reader says, so it is required. */
@Composable
fun AppIconButton(
    icon: AppIcon,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    IconButton(onClick = onClick, modifier = modifier, enabled = enabled) {
        Icon(icon.imageVector, contentDescription = contentDescription)
    }
}

/** Three-dot button with its menu. Draws nothing when [items] is empty. */
@Composable
fun OverflowMenu(
    items: List<MenuAction>,
    modifier: Modifier = Modifier,
    contentDescription: String = stringResource(R.string.ds_more_options),
) {
    if (items.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        AppIconButton(AppIcon.MoreVert, contentDescription, onClick = { open = true })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            items.forEach { item ->
                DropdownMenuItem(
                    text = { Text(item.label) },
                    onClick = {
                        open = false
                        item.onClick()
                    },
                    enabled = item.enabled,
                    colors = if (item.destructive) {
                        MenuDefaults.itemColors(textColor = MaterialTheme.colorScheme.error)
                    } else {
                        MenuDefaults.itemColors()
                    },
                )
            }
        }
    }
}
