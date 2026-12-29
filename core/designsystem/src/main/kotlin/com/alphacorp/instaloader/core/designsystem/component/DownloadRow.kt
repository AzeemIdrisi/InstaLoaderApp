package com.alphacorp.instaloader.core.designsystem.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import com.alphacorp.instaloader.core.designsystem.icon.AppIcon
import com.alphacorp.instaloader.core.designsystem.theme.Sizes
import com.alphacorp.instaloader.core.designsystem.theme.Spacing

/** What a [DownloadRow] shows. Build it with the job's name, status line and status visual. */
@Immutable
data class DownloadRowModel(
    val headline: String,
    val statusLine: String,
    /** Anything Coil accepts; null shows [placeholder]. */
    val thumb: Any? = null,
    val shape: ThumbShape = ThumbShape.ROUNDED,
    val placeholder: AppIcon = AppIcon.Image,
    val statusIcon: AppIcon? = null,
    val tone: StatusTone = StatusTone.NEUTRAL,
    /** True only while the job runs; a null [fraction] then means the total is unknown. */
    val showProgress: Boolean = false,
    val fraction: Float? = null,
    /** Read aloud instead of [statusLine] when that holds units such as "34 MB". */
    val spokenStatus: String? = null,
)

/**
 * One download in Recent, Queue or History. [action] is the single recovery step, shown on its
 * own line; [dismiss] is the close button of a queued row, whose label is spoken only; [menu]
 * fills the overflow button.
 *
 * A screen reader gets one stop per row. The visible buttons are hidden from it and offered as
 * custom actions instead, so nothing is announced twice.
 */
@Composable
fun DownloadRow(
    model: DownloadRowModel,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onClickLabel: String? = null,
    action: UiAction? = null,
    dismiss: UiAction? = null,
    menu: List<MenuAction> = emptyList(),
) {
    val description = spoken(model.headline, model.spokenStatus ?: model.statusLine)
    val accessibilityActions = buildList {
        action?.let { add(it.asAccessibilityAction()) }
        dismiss?.let { add(it.asAccessibilityAction()) }
        menu.filter { it.enabled }.forEach { item ->
            add(CustomAccessibilityAction(item.label) { item.onClick(); true })
        }
    }

    RowLayout(
        minHeight = Sizes.rowTwoLine,
        modifier = modifier
            .clearAndSetSemantics {
                contentDescription = description
                role = Role.Button
                this.onClick(label = onClickLabel) { onClick(); true }
                customActions = accessibilityActions
            }
            .clickable(onClick = onClick),
        leading = {
            MediaThumb(model = model.thumb, shape = model.shape, placeholder = model.placeholder)
        },
        trailing = if (dismiss == null && menu.isEmpty()) {
            null
        } else {
            {
                Row {
                    if (dismiss != null) AppIconButton(AppIcon.Close, dismiss.label, dismiss.onClick)
                    OverflowMenu(menu)
                }
            }
        },
    ) {
        Headline(model.headline)
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.xxs),
            verticalAlignment = Alignment.Top,
        ) {
            if (model.statusIcon != null) StatusIcon(model.statusIcon, model.tone)
            Supporting(
                text = model.statusLine,
                modifier = Modifier.weight(1f),
                color = if (model.tone == StatusTone.ERROR) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 2,
            )
        }
        if (model.showProgress) {
            InlineProgress(model.fraction, Modifier.padding(top = Spacing.xs))
        }
        if (action != null) {
            TextAction(action.label, action.onClick, Modifier.align(Alignment.End))
        }
    }
}

private fun UiAction.asAccessibilityAction() =
    CustomAccessibilityAction(label) { onClick(); true }
