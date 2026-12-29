package com.alphacorp.instaloader.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import com.alphacorp.instaloader.core.designsystem.R
import com.alphacorp.instaloader.core.designsystem.theme.Spacing

/**
 * Edits one text or number. Nothing is stored until Save. [validate] returns the message to show
 * for a bad value, or null; Save stays off while there is one. [helper] is shown when the value is
 * fine and may depend on it, for a live example.
 */
@Composable
fun ValueDialog(
    title: String,
    value: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    body: String? = null,
    helper: ((String) -> String?)? = null,
    keyboardType: KeyboardType = KeyboardType.Text,
    validate: (String) -> String? = { null },
) {
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(value, TextRange(value.length)))
    }
    val problem = validate(field.text)
    val support = problem ?: helper?.invoke(field.text)
    val save = { if (problem == null) onSave(field.text) }

    val focus = remember { FocusRequester() }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        confirmButton = {
            TextAction(stringResource(R.string.ds_save), onClick = save, enabled = problem == null)
        },
        dismissButton = { TextAction(stringResource(R.string.ds_cancel), onDismiss) },
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                if (body != null) Text(body)
                OutlinedTextField(
                    value = field,
                    onValueChange = { field = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focus)
                        .semantics {
                            contentDescription = title
                            if (problem != null) error(problem)
                        },
                    supportingText = support?.let { text -> { Text(text) } },
                    isError = problem != null,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        keyboardType = keyboardType,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { save() }),
                    singleLine = true,
                )
                // Inside the dialog's own composition, where the field is already attached.
                LaunchedEffect(Unit) { focus.requestFocus() }
            }
        },
    )
}

/** Asks before something that cannot be undone. [onConfirm] must also close the dialog. */
@Composable
fun ConfirmDialog(
    title: String,
    body: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    destructive: Boolean = false,
    dismissLabel: String = stringResource(R.string.ds_cancel),
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        confirmButton = { TextAction(confirmLabel, onConfirm, destructive = destructive) },
        dismissButton = { TextAction(dismissLabel, onDismiss) },
        title = { Text(title) },
        text = { Text(body, Modifier.verticalScroll(rememberScrollState())) },
    )
}
