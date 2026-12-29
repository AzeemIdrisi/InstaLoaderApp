@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.alphacorp.instaloader.feature.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import com.alphacorp.instaloader.core.designsystem.component.CheckRow
import com.alphacorp.instaloader.core.designsystem.component.PrimaryButton
import com.alphacorp.instaloader.core.designsystem.component.SectionHeader
import com.alphacorp.instaloader.core.designsystem.component.SettingsRow
import com.alphacorp.instaloader.core.designsystem.component.TextAction
import com.alphacorp.instaloader.core.designsystem.component.ValueDialog
import com.alphacorp.instaloader.core.designsystem.component.screenMargin
import com.alphacorp.instaloader.core.designsystem.theme.Spacing
import com.alphacorp.instaloader.core.model.DownloadChoices
import com.alphacorp.instaloader.core.model.EngineCapabilities
import com.alphacorp.instaloader.core.model.EngineId
import com.alphacorp.instaloader.core.model.ProfileSection
import java.text.DateFormat
import java.util.Date
import java.util.TimeZone
import kotlinx.coroutines.launch

/** What to take from a profile or hashtag. Every change applies at once; Done only closes. */
@Composable
internal fun ChoicesSheet(
    choices: DownloadChoices,
    capabilities: EngineCapabilities,
    engine: EngineId,
    loggedIn: Boolean,
    hashtag: Boolean,
    videosOff: Boolean,
    onChange: (DownloadChoices) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var askCustom by rememberSaveable { mutableStateOf(false) }
    var askDate by rememberSaveable { mutableStateOf(false) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text(
                text = stringResource(R.string.home_sheet_title),
                modifier = Modifier
                    .padding(horizontal = screenMargin())
                    .padding(bottom = Spacing.xs)
                    .semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
            )
            if (!hashtag) {
                ProfileSection.entries.forEach { section ->
                    val block = sectionBlock(section, capabilities, loggedIn)
                    val checked = block == null && section in choices.sections
                    CheckRow(
                        title = stringResource(sectionName(section)),
                        checked = checked,
                        onCheckedChange = { on ->
                            val next = if (on) choices.sections + section else choices.sections - section
                            // Something must stay picked, so the last tick cannot be removed.
                            if (next.isNotEmpty()) onChange(choices.copy(sections = next))
                        },
                        supporting = if (section == ProfileSection.REELS && checked && videosOff) {
                            stringResource(R.string.home_reels_videos_off)
                        } else {
                            null
                        },
                        trailingLabel = when (block) {
                            SectionBlock.NEEDS_LOGIN -> stringResource(R.string.home_section_needs_login)
                            SectionBlock.NOT_AVAILABLE ->
                                stringResource(R.string.home_section_unavailable, engine.displayName)
                            null -> null
                        },
                        enabled = block == null,
                    )
                }
            }

            SectionHeader(stringResource(R.string.home_how_many), Modifier.padding(top = Spacing.xs))
            FlowRow(
                modifier = Modifier.padding(horizontal = screenMargin()),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                LIMITS.forEach { limit ->
                    FilterChip(
                        selected = choices.limit == limit,
                        onClick = { onChange(choices.copy(limit = limit)) },
                        label = { Text(stringResource(R.string.home_newest, limit)) },
                    )
                }
                val custom = choices.limit?.takeIf { it !in LIMITS }
                FilterChip(
                    selected = custom != null,
                    onClick = { askCustom = true },
                    label = {
                        Text(
                            if (custom != null) stringResource(R.string.home_newest, custom)
                            else stringResource(R.string.home_custom),
                        )
                    },
                )
                if (!hashtag) {
                    FilterChip(
                        selected = choices.limit == null,
                        onClick = { onChange(choices.copy(limit = null)) },
                        label = { Text(stringResource(R.string.home_everything)) },
                    )
                }
            }
            Text(
                text = stringResource(
                    when {
                        choices.limit == null -> R.string.home_everything_note
                        hashtag -> R.string.home_limit_note_hashtag
                        else -> R.string.home_limit_note
                    },
                ),
                modifier = Modifier.padding(horizontal = screenMargin(), vertical = Spacing.xs),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )

            val since = choices.sinceEpochDay
            SettingsRow(
                title = stringResource(R.string.home_since),
                onClick = { askDate = true },
                value = if (since != null) formatDay(since) else stringResource(R.string.home_any_date),
            )
            if (since != null) {
                TextAction(
                    label = stringResource(R.string.home_clear_date),
                    onClick = { onChange(choices.copy(sinceEpochDay = null)) },
                    modifier = Modifier.padding(horizontal = Spacing.xxs),
                )
            }
            PrimaryButton(
                label = stringResource(R.string.home_done),
                onClick = { scope.launch { sheet.hide() }.invokeOnCompletion { onDismiss() } },
                modifier = Modifier.padding(horizontal = screenMargin(), vertical = Spacing.md),
            )
        }
    }

    if (askCustom) {
        val rangeError = stringResource(R.string.home_custom_error, MAX_LIMIT)
        ValueDialog(
            title = stringResource(R.string.home_custom_title),
            value = choices.limit?.toString().orEmpty(),
            onSave = {
                onChange(choices.copy(limit = it.trim().toInt()))
                askCustom = false
            },
            onDismiss = { askCustom = false },
            keyboardType = KeyboardType.Number,
            validate = { if (it.trim().toIntOrNull() in 1..MAX_LIMIT) null else rangeError },
        )
    }
    if (askDate) {
        SinceDialog(
            current = choices.sinceEpochDay,
            onPick = {
                onChange(choices.copy(sinceEpochDay = it))
                askDate = false
            },
            onDismiss = { askDate = false },
        )
    }
}

@Composable
private fun SinceDialog(current: Long?, onPick: (Long) -> Unit, onDismiss: () -> Unit) {
    val today = remember { System.currentTimeMillis() }
    val picker = rememberDatePickerState(
        initialSelectedDateMillis = (current?.times(DAY_MS)) ?: today,
        selectableDates = remember {
            object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= today
            }
        },
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextAction(
                label = stringResource(R.string.home_ok),
                onClick = { picker.selectedDateMillis?.let { onPick(Math.floorDiv(it, DAY_MS)) } },
                enabled = picker.selectedDateMillis != null,
            )
        },
        dismissButton = { TextAction(stringResource(R.string.home_cancel), onDismiss) },
    ) {
        DatePicker(picker, Modifier.verticalScroll(rememberScrollState()))
    }
}

/** "Posts, Reels · Newest 50" */
@Composable
internal fun choicesSummary(choices: DownloadChoices, hashtag: Boolean): String {
    val names = ProfileSection.entries.filter { it in choices.sections }.map { stringResource(sectionName(it)) }
    val limit = choices.limit
    val since = choices.sinceEpochDay
    return listOfNotNull(
        names.joinToString().takeUnless { hashtag },
        if (limit != null) stringResource(R.string.home_newest, limit) else stringResource(R.string.home_everything),
        since?.let { stringResource(R.string.home_since_date, formatDay(it)) },
    ).joinToString(" · ")
}

internal fun sectionName(section: ProfileSection): Int = when (section) {
    ProfileSection.POSTS -> R.string.home_section_posts
    ProfileSection.REELS -> R.string.home_section_reels
    ProfileSection.STORIES -> R.string.home_section_stories
    ProfileSection.HIGHLIGHTS -> R.string.home_section_highlights
    ProfileSection.TAGGED -> R.string.home_section_tagged
}

/** The stored day is a UTC day, so it must be formatted in UTC to show the same date. */
private fun formatDay(epochDay: Long): String =
    DateFormat.getDateInstance(DateFormat.MEDIUM)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }
        .format(Date(epochDay * DAY_MS))

private val LIMITS = listOf(10, 50, 200)
private const val MAX_LIMIT = 9999
private const val DAY_MS = 86_400_000L
