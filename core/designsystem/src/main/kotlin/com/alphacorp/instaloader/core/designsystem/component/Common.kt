package com.alphacorp.instaloader.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import com.alphacorp.instaloader.core.designsystem.theme.Spacing

/** A labelled thing the user can do. */
@Immutable
data class UiAction(val label: String, val onClick: () -> Unit)

/** One entry of an overflow menu. */
@Immutable
data class MenuAction(
    val label: String,
    val enabled: Boolean = true,
    val destructive: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * Shared layout of every list row. The horizontal screen margin is part of the row so that the
 * press highlight reaches the edges; screens must not add their own.
 */
@Composable
internal fun RowLayout(
    minHeight: Dp,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = minHeight)
            .padding(horizontal = screenMargin(), vertical = Spacing.sm),
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading?.invoke()
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.Center,
            content = content,
        )
        trailing?.invoke()
    }
}

/** Row headline: one line, cut with an ellipsis. */
@Composable
internal fun Headline(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier,
        style = MaterialTheme.typography.titleMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** Second line of a row. It may wrap, and is never cut at large font sizes. */
@Composable
internal fun Supporting(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    maxLines: Int = Int.MAX_VALUE,
) {
    Text(
        text = text,
        modifier = modifier,
        color = color,
        style = MaterialTheme.typography.bodyMedium.tabular(),
        maxLines = if (LocalDensity.current.fontScale > LARGE_FONT_SCALE) Int.MAX_VALUE else maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

/** Equal-width digits, so counts do not jitter. Ignored by fonts without the feature. */
internal fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = "tnum")

/** Alpha of disabled content, as in the Material 3 components. */
internal fun Color.whenEnabled(enabled: Boolean): Color =
    if (enabled) this else copy(alpha = DISABLED_ALPHA)

/** Text for a screen reader: separators that would be read aloud become pauses. */
internal fun spoken(vararg parts: String?): String =
    parts.filterNot { it.isNullOrBlank() }.joinToString(", ") { it!!.replace(" · ", ", ") }

private const val LARGE_FONT_SCALE = 1.3f
private const val DISABLED_ALPHA = 0.38f
