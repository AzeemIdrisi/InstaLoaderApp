package com.alphacorp.instaloader.core.designsystem.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.alphacorp.instaloader.core.designsystem.icon.AppIcon
import com.alphacorp.instaloader.core.designsystem.icon.imageVector
import com.alphacorp.instaloader.core.designsystem.theme.Sizes
import com.alphacorp.instaloader.core.designsystem.theme.Spacing

/** Title of a group of rows, with an optional text action at the end. */
@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    action: UiAction? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = Sizes.minTouch)
            .padding(start = screenMargin(), end = if (action == null) screenMargin() else Spacing.xxs)
            .padding(top = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            modifier = Modifier
                .weight(1f)
                .semantics { heading() },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.titleSmall,
        )
        if (action != null) TextAction(action.label, action.onClick)
    }
}

/**
 * A row that opens a page or a dialog, or runs an action. [value] is the current setting;
 * [valueIsError] marks one that needs attention. [destructive] colours the title, for "Log out".
 */
@Composable
fun SettingsRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    value: String? = null,
    leadingIcon: AppIcon? = null,
    enabled: Boolean = true,
    valueIsError: Boolean = false,
    destructive: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
) {
    RowLayout(
        minHeight = if (value == null) Sizes.rowOneLine else Sizes.rowTwoLine,
        modifier = modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        leading = leadingIcon?.let { icon ->
            {
                Icon(
                    imageVector = icon.imageVector,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.whenEnabled(enabled),
                )
            }
        },
        trailing = trailing,
    ) {
        RowTexts(
            title = title,
            supporting = value,
            enabled = enabled,
            titleColor = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            supportingColor = if (valueIsError) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }
}

/** A setting that is on or off. Tapping anywhere on the row toggles it. */
@Composable
fun SwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    enabled: Boolean = true,
) {
    RowLayout(
        minHeight = if (supporting == null) Sizes.rowOneLine else Sizes.rowTwoLine,
        modifier = modifier.toggleable(
            value = checked,
            enabled = enabled,
            role = Role.Switch,
            onValueChange = onCheckedChange,
        ),
        trailing = { Switch(checked = checked, onCheckedChange = null, enabled = enabled) },
    ) {
        RowTexts(title, supporting, enabled)
    }
}

/** One item of a multiple-choice list. Tapping anywhere on the row toggles it. */
@Composable
fun CheckRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    trailingLabel: String? = null,
    enabled: Boolean = true,
) {
    RowLayout(
        minHeight = if (supporting == null) Sizes.rowOneLine else Sizes.rowTwoLine,
        modifier = modifier.toggleable(
            value = checked,
            enabled = enabled,
            role = Role.Checkbox,
            onValueChange = onCheckedChange,
        ),
        leading = { Checkbox(checked = checked, onCheckedChange = null, enabled = enabled) },
        trailing = trailingLabel?.let { { Supporting(it) } },
    ) {
        RowTexts(title, supporting, enabled)
    }
}

/**
 * One item of a single-choice list. Tapping anywhere on the row selects it. Wrap the group in
 * `Modifier.selectableGroup()`. [below] holds extra content such as an update button.
 */
@Composable
fun RadioRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    trailingLabel: String? = null,
    enabled: Boolean = true,
    below: (@Composable () -> Unit)? = null,
) {
    RowLayout(
        minHeight = if (supporting == null) Sizes.rowOneLine else Sizes.rowTwoLine,
        modifier = modifier.selectable(
            selected = selected,
            enabled = enabled,
            role = Role.RadioButton,
            onClick = onClick,
        ),
        leading = { RadioButton(selected = selected, onClick = null, enabled = enabled) },
        trailing = trailingLabel?.let { { Supporting(it) } },
    ) {
        RowTexts(title, supporting, enabled)
        below?.invoke()
    }
}

@Composable
private fun RowTexts(
    title: String,
    supporting: String?,
    enabled: Boolean,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    supportingColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Text(
        text = title,
        color = titleColor.whenEnabled(enabled),
        style = MaterialTheme.typography.bodyLarge,
    )
    // Stays at full strength when disabled: it usually says why.
    if (supporting != null) Supporting(supporting, color = supportingColor)
}
