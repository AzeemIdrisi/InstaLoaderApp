package com.alphacorp.instaloader.core.designsystem.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.ui.unit.dp

/** The only spacing steps screens may use. */
object Spacing {
    /** Icon to text inside a control, progress bar to its caption. */
    val xxs = 4.dp
    /** Between related lines, between buttons in a row. */
    val xs = 8.dp
    /** List row vertical padding, gap between leading media and text. */
    val sm = 12.dp
    /** Screen margin on compact width, card padding, gap between blocks. */
    val md = 16.dp
    /** Screen margin on wider windows, gap between sections. */
    val lg = 24.dp
    /** Gap above a section header after a long list. */
    val xl = 32.dp
    /** Empty-state top offset. */
    val xxl = 48.dp
}

/** Fixed sizes. Heights are minimums so text can grow with the font scale. */
object Sizes {
    val minTouch = 48.dp
    val primaryButton = 56.dp
    val rowOneLine = 56.dp
    val rowTwoLine = 72.dp
    val rowThreeLine = 88.dp
    val thumb = 56.dp
    val avatar = 40.dp
    val icon = 24.dp
    /** Icon inside a button, next to its label. */
    val iconInButton = 20.dp
    /** Icon at the top of an empty state. */
    val iconLarge = 48.dp
    /** Small circular progress indicator inside a row or button. */
    val spinner = 24.dp
    val spinnerStroke = 2.dp
    val contentMaxWidth = 600.dp
    /** Width at which the bottom bar gives way to a rail and margins widen. */
    val mediumWidth = 600.dp
    /** Below this height (phone in landscape) the rail is used even on a narrow window. */
    val compactHeight = 480.dp
}

/** Material 3 shape scale, used as is. No other radii exist in the app. */
val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/**
 * Material 3 defaults on the system font. App-authored text uses only headlineSmall, titleLarge,
 * titleMedium, titleSmall, bodyLarge, bodyMedium and labelLarge; Material components keep
 * whatever roles they use internally.
 */
val AppTypography = Typography()
