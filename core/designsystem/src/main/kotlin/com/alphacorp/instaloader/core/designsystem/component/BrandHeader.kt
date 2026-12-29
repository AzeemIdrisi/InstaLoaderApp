package com.alphacorp.instaloader.core.designsystem.component

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.alphacorp.instaloader.core.designsystem.R
import com.alphacorp.instaloader.core.designsystem.theme.LocalBrandColors
import com.alphacorp.instaloader.core.designsystem.theme.Sizes
import com.alphacorp.instaloader.core.designsystem.theme.Spacing

/** How far the first card reaches up into the header. */
private val CardOverlap = 28.dp

private const val MAX_KINDS_FONT_SCALE = 1.3f

/**
 * The strip behind the status bar, in the header's colour. It stays while the header scrolls away,
 * so the clock and icons always have a plain background, and sets their colour to match.
 */
@Composable
fun BrandStatusBar() {
    val header = LocalBrandColors.current.header
    val lightSurface = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    val view = LocalView.current
    DisposableEffect(header, lightSurface, view) {
        val window = (view.context as? Activity)?.window
        val bars = window?.let { WindowCompat.getInsetsController(it, view) }
        bars?.isAppearanceLightStatusBars = header.luminance() > 0.5f
        onDispose { bars?.isAppearanceLightStatusBars = lightSurface }
    }
    Spacer(
        Modifier
            .fillMaxWidth()
            .background(header)
            .windowInsetsTopHeight(WindowInsets.statusBars),
    )
}

/**
 * The first screen's header: mark, name, what the app does, and the [kinds] of things it can
 * download. Follow it with a [HeaderCard], which overlaps its rounded lower edge.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BrandHeader(
    tagline: String,
    kinds: List<String>,
    modifier: Modifier = Modifier,
    action: @Composable () -> Unit = {},
) {
    val colors = LocalBrandColors.current
    val base = MaterialTheme.shapes.extraLarge.copy(topStart = CornerSize(0), topEnd = CornerSize(0))
    CompositionLocalProvider(LocalContentColor provides colors.onHeader) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .clip(base)
                .background(colors.header),
            contentAlignment = Alignment.TopCenter,
        ) {
            Icon(
                painter = painterResource(R.drawable.ds_logo),
                contentDescription = null,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = 48.dp, y = 56.dp)
                    .size(176.dp),
                tint = colors.onHeader.copy(alpha = 0.08f),
            )
            Column(
                modifier = Modifier
                    .widthIn(max = Sizes.contentMaxWidth)
                    .fillMaxWidth()
                    .padding(horizontal = screenMargin())
                    .padding(top = Spacing.md, bottom = CardOverlap + Spacing.lg),
                verticalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .semantics(mergeDescendants = true) { heading() },
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = colors.onHeader.copy(alpha = 0.18f),
                            contentColor = colors.onHeader,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ds_logo),
                                contentDescription = null,
                                modifier = Modifier.padding(Spacing.sm).size(28.dp),
                            )
                        }
                        Column {
                            Text(
                                text = stringResource(R.string.ds_brand),
                                // One word: at large font sizes it shrinks instead of breaking.
                                autoSize = TextAutoSize.StepBased(
                                    minFontSize = 12.sp,
                                    maxFontSize = MaterialTheme.typography.titleLarge.fontSize,
                                ),
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                style = MaterialTheme.typography.titleLarge,
                            )
                            Text(text = tagline, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    action()
                }
                // At large font sizes they would push the input off a small screen.
                if (LocalDensity.current.fontScale <= MAX_KINDS_FONT_SCALE) FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                ) {
                    kinds.forEach { kind ->
                        Text(
                            text = kind,
                            modifier = Modifier
                                .clip(CircleShape)
                                // Darkens rather than lightens, which keeps the label readable.
                                .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.16f))
                                .padding(horizontal = Spacing.sm, vertical = 6.dp),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
        }
    }
}

/** Raised card that sits across the lower edge of a [BrandHeader]. Rows inside bring their own margin. */
@Composable
fun HeaderCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = modifier
            .layout { measurable, constraints ->
                val overlap = CardOverlap.roundToPx()
                val card = measurable.measure(constraints)
                layout(card.width, (card.height - overlap).coerceAtLeast(0)) { card.place(0, -overlap) }
            }
            .fillMaxWidth()
            .padding(horizontal = screenMargin()),
        shape = MaterialTheme.shapes.extraLarge,
        // White on a light screen; a dark screen shows height with a lighter tone, not a shadow.
        color = if (scheme.surface.luminance() > 0.5f) scheme.surfaceContainerLowest else scheme.surfaceContainerHigh,
        contentColor = scheme.onSurface,
        shadowElevation = 3.dp,
    ) {
        Column(content = content)
    }
}
