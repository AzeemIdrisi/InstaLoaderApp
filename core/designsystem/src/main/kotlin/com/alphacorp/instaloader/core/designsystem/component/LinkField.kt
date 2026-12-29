package com.alphacorp.instaloader.core.designsystem.component

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import com.alphacorp.instaloader.core.designsystem.R
import com.alphacorp.instaloader.core.designsystem.icon.AppIcon
import com.alphacorp.instaloader.core.designsystem.icon.imageVector

/**
 * The Home input. Single line so the keyboard shows Go, and a plain text keyboard because the
 * address layout hides @ and # on many phones. Never takes focus by itself.
 */
@Composable
fun LinkField(
    value: String,
    onValueChange: (String) -> Unit,
    onGo: () -> Unit,
    onClear: () -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    error: String? = null,
) {
    // Without a visible label the filled field would otherwise have no name for TalkBack.
    val name = stringResource(R.string.ds_link_field_label)
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier
            .fillMaxWidth()
            .semantics {
                contentDescription = name
                if (error != null) error(error)
            },
        textStyle = MaterialTheme.typography.bodyLarge,
        placeholder = { Text(placeholder, maxLines = 1) },
        leadingIcon = { Icon(AppIcon.Link.imageVector, contentDescription = null) },
        trailingIcon = if (value.isEmpty()) {
            null
        } else {
            { AppIconButton(AppIcon.Close, stringResource(R.string.ds_clear), onClear) }
        },
        supportingText = error?.let { message -> { Text(message) } },
        isError = error != null,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Text,
            imeAction = ImeAction.Go,
        ),
        keyboardActions = KeyboardActions(onGo = { onGo() }),
        singleLine = true,
        shape = MaterialTheme.shapes.large,
    )
}
