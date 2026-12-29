package com.alphacorp.instaloader.core.designsystem.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.alphacorp.instaloader.core.designsystem.R
import com.alphacorp.instaloader.core.designsystem.icon.AppIcon
import com.alphacorp.instaloader.core.designsystem.icon.imageVector
import com.alphacorp.instaloader.core.designsystem.theme.Sizes
import com.alphacorp.instaloader.core.designsystem.theme.Spacing

/** What stands in front of a recognised target. */
@Immutable
sealed interface TargetLeading {
    /** Profile picture; a person icon shows while it loads or when [url] is null. */
    data class Avatar(val url: String?) : TargetLeading
    data class TypeIcon(val icon: AppIcon) : TargetLeading
}

/**
 * What the app understood from the input. While [loading] without a [supporting] text it says
 * "Checking link…"; otherwise the known text stays and is replaced when details arrive.
 */
@Composable
fun TargetRow(
    leading: TargetLeading,
    headline: String,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    loading: Boolean = false,
) {
    val second = supporting ?: if (loading) stringResource(R.string.ds_checking_link) else null
    RowLayout(
        minHeight = Sizes.rowTwoLine,
        modifier = modifier.semantics(mergeDescendants = true) {},
        leading = {
            when (leading) {
                is TargetLeading.Avatar -> MediaThumb(
                    model = leading.url,
                    shape = ThumbShape.CIRCLE,
                    placeholder = AppIcon.Person,
                    size = Sizes.avatar,
                )
                is TargetLeading.TypeIcon -> Box(
                    modifier = Modifier.size(Sizes.avatar),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = leading.icon.imageVector,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
    ) {
        Headline(headline)
        if (second != null) Supporting(second)
    }
}

/** Summary of the chosen options. The whole row is one button; [actionLabel] is plain text. */
@Composable
fun ChoicesRow(
    summary: String,
    actionLabel: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    RowLayout(
        minHeight = Sizes.rowOneLine,
        modifier = modifier.clickable(onClickLabel = actionLabel, role = Role.Button, onClick = onClick),
        trailing = {
            Text(
                text = actionLabel,
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelLarge,
            )
        },
    ) {
        Text(text = summary, style = MaterialTheme.typography.bodyLarge)
    }
}

enum class MessageTone { NEUTRAL, WARNING, ERROR }

/**
 * One thing the user should know before going on. It has no button: the screen's primary button
 * carries the fix. Add the screen margin yourself. Announced politely when it changes.
 */
@Composable
fun MessageBlock(
    icon: AppIcon,
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    tone: MessageTone = MessageTone.NEUTRAL,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Row(
            modifier = Modifier.padding(Spacing.md),
            horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Icon(
                imageVector = icon.imageVector,
                contentDescription = null,
                tint = when (tone) {
                    MessageTone.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant
                    MessageTone.WARNING -> MaterialTheme.colorScheme.onSurface
                    MessageTone.ERROR -> MaterialTheme.colorScheme.error
                },
            )
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
                Text(text = title, style = MaterialTheme.typography.titleMedium)
                Supporting(body)
            }
        }
    }
}

/** Icon and one sentence without a container, for notices and one-line states. */
@Composable
fun NoticeRow(
    icon: AppIcon,
    text: String,
    modifier: Modifier = Modifier,
    tone: StatusTone = StatusTone.NEUTRAL,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = screenMargin(), vertical = Spacing.xs),
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        Icon(icon.imageVector, contentDescription = null, tint = tone.color())
        Text(text = text, style = MaterialTheme.typography.bodyMedium)
    }
}

/**
 * The running download. A null [fraction] shows an endless bar; set [showProgress] to false for
 * states that are not moving, such as waiting for a connection. [note] is a plain last line, for
 * example "2 more waiting". Add the screen margin yourself.
 */
@Composable
fun NowCard(
    name: String,
    statusLine: String,
    fraction: Float?,
    onCancel: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    note: String? = null,
    showProgress: Boolean = true,
    cancelEnabled: Boolean = true,
) {
    val cancelDescription = stringResource(R.string.ds_cancel_download)
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier.padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Headline(name)
                    Supporting(statusLine)
                }
                TextAction(
                    label = stringResource(R.string.ds_cancel),
                    onClick = onCancel,
                    modifier = Modifier.semantics { contentDescription = cancelDescription },
                    enabled = cancelEnabled,
                )
            }
            if (showProgress) InlineProgress(fraction)
            if (note != null) Supporting(note)
        }
    }
}
