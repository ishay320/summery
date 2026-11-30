package com.ishay.summery.ui.detail

import android.content.Context
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ishay.summery.R
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

/** Summary -> tasks: input (extra info), loading, review/edit drafts, then stores them. [onSaved] gets the number stored. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SummaryToTasksSheet(
    recordingId: Long,
    onDismiss: () -> Unit,
    onSaved: (Int) -> Unit,
) {
    val viewModel: SummaryToTasksViewModel = hiltViewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val currentOnSaved by rememberUpdatedState(onSaved)
    LaunchedEffect(viewModel) { viewModel.saved.collect { currentOnSaved(it) } }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.s2t_sheet_title), style = MaterialTheme.typography.titleLarge)
            when (val current = state) {
                is SummaryToTasksState.Input -> InputStep(
                    extraInfo = current.extraInfo,
                    onChange = viewModel::updateExtraInfo,
                    onCreate = { viewModel.extract(recordingId) },
                )

                SummaryToTasksState.Loading -> ProgressStep(R.string.s2t_loading)
                SummaryToTasksState.Saving -> ProgressStep(R.string.s2t_saving)
                SummaryToTasksState.Empty -> MessageStep(
                    message = stringResource(R.string.s2t_empty),
                    isError = false,
                    primary = stringResource(R.string.s2t_try_again),
                    onPrimary = viewModel::backToInput,
                )

                is SummaryToTasksState.Error -> MessageStep(
                    message = current.message?.takeIf { it.isNotBlank() }
                        ?: stringResource(R.string.s2t_unknown_error),
                    isError = true,
                    primary = stringResource(R.string.s2t_retry),
                    onPrimary = { viewModel.extract(recordingId) },
                    secondary = stringResource(R.string.s2t_change_info),
                    onSecondary = viewModel::backToInput,
                )

                is SummaryToTasksState.Review -> ReviewStep(
                    drafts = current.drafts,
                    viewModel = viewModel,
                    recordingId = recordingId,
                )
            }
        }
    }
}

@Composable
private fun InputStep(extraInfo: String, onChange: (String) -> Unit, onCreate: () -> Unit) {
    OutlinedTextField(
        value = extraInfo,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.s2t_extra_label)) },
        supportingText = { Text(stringResource(R.string.s2t_extra_examples)) },
        minLines = 3,
    )
    Button(onClick = onCreate, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.s2t_create))
    }
}

@Composable
private fun ProgressStep(labelRes: Int) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
        Text(stringResource(labelRes), style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun MessageStep(
    message: String,
    isError: Boolean,
    primary: String,
    onPrimary: () -> Unit,
    secondary: String? = null,
    onSecondary: () -> Unit = {},
) {
    Text(
        text = message,
        style = MaterialTheme.typography.bodyMedium,
        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.fillMaxWidth(),
    )
    Button(onClick = onPrimary, modifier = Modifier.fillMaxWidth()) { Text(primary) }
    if (secondary != null) {
        TextButton(onClick = onSecondary, modifier = Modifier.fillMaxWidth()) { Text(secondary) }
    }
}

private data class DuePick(val key: Long, val date: LocalDate)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReviewStep(drafts: List<DraftItem>, viewModel: SummaryToTasksViewModel, recordingId: Long) {
    val context = LocalContext.current
    val zone = ZoneId.systemDefault()
    val savable = drafts.count { it.savable }
    var datePickFor by remember { mutableStateOf<Long?>(null) }
    var timePickFor by remember { mutableStateOf<DuePick?>(null) }

    Text(
        stringResource(R.string.s2t_review_hint),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    for (item in drafts) {
        DraftCard(item, viewModel, onPickDue = { datePickFor = item.key })
    }

    datePickFor?.let { key ->
        val initialDue = drafts.firstOrNull { it.key == key }?.draft?.dueAt
        val initialDate = initialDue?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() } ?: LocalDate.now(zone)
        val dateState = rememberDatePickerState(initialSelectedDateMillis = initialDate.toUtcMillis())
        DatePickerDialog(
            onDismissRequest = { datePickFor = null },
            confirmButton = {
                TextButton(onClick = {
                    val millis = dateState.selectedDateMillis
                    datePickFor = null
                    if (millis != null) {
                        timePickFor = DuePick(key, Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate())
                    }
                }) { Text(stringResource(R.string.s2t_ok)) }
            },
            dismissButton = {
                TextButton(onClick = { datePickFor = null }) { Text(stringResource(R.string.s2t_cancel)) }
            },
        ) {
            DatePicker(state = dateState)
        }
    }

    timePickFor?.let { pick ->
        val initialDue = drafts.firstOrNull { it.key == pick.key }?.draft?.dueAt
        val initialTime = initialDue?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalTime() } ?: LocalTime.of(9, 0)
        val timeState = rememberTimePickerState(
            initialHour = initialTime.hour,
            initialMinute = initialTime.minute,
            is24Hour = DateFormat.is24HourFormat(context),
        )
        AlertDialog(
            onDismissRequest = { timePickFor = null },
            confirmButton = {
                TextButton(onClick = {
                    val due = LocalDateTime.of(pick.date, LocalTime.of(timeState.hour, timeState.minute))
                        .atZone(zone)
                        .toInstant()
                        .toEpochMilli()
                    timePickFor = null
                    viewModel.editDraft(pick.key) { it.copy(dueAt = due) }
                }) { Text(stringResource(R.string.s2t_ok)) }
            },
            dismissButton = {
                TextButton(onClick = { timePickFor = null }) { Text(stringResource(R.string.s2t_cancel)) }
            },
            text = { TimePicker(state = timeState) },
        )
    }

    Button(
        onClick = { viewModel.addSelected(recordingId) },
        enabled = savable > 0,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(context.resources.getQuantityString(R.plurals.s2t_add_n, savable, savable))
    }
    TextButton(onClick = viewModel::backToInput, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.s2t_change_info))
    }
}

@Composable
private fun DraftCard(item: DraftItem, viewModel: SummaryToTasksViewModel, onPickDue: () -> Unit) {
    val context = LocalContext.current
    val draft = item.draft
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = item.selected, onCheckedChange = { viewModel.toggleSelected(item.key) })
                OutlinedTextField(
                    value = draft.title,
                    onValueChange = { title -> viewModel.editDraft(item.key) { it.copy(title = title) } },
                    modifier = Modifier.weight(1f),
                    label = { Text(stringResource(R.string.s2t_task_title)) },
                    singleLine = true,
                )
                IconButton(onClick = { viewModel.removeDraft(item.key) }) {
                    Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.s2t_remove_task))
                }
            }
            OutlinedTextField(
                value = draft.notes.orEmpty(),
                onValueChange = { notes -> viewModel.editDraft(item.key) { it.copy(notes = notes) } },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.s2t_notes)) },
                minLines = 2,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onPickDue) {
                    Text(draft.dueAt?.let { formatDue(context, it) } ?: stringResource(R.string.s2t_set_due))
                }
                if (draft.dueAt != null) {
                    TextButton(onClick = { viewModel.editDraft(item.key) { it.copy(dueAt = null) } }) {
                        Text(stringResource(R.string.s2t_clear_due))
                    }
                }
            }
            Text(
                stringResource(R.string.s2t_subtasks),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            draft.subtasks.forEachIndexed { index, subtask ->
                SubtaskRow(
                    text = subtask,
                    onChange = { text ->
                        viewModel.editDraft(item.key) { d ->
                            d.copy(subtasks = d.subtasks.mapIndexed { i, s -> if (i == index) text else s })
                        }
                    },
                    onRemove = {
                        viewModel.editDraft(item.key) { d -> d.copy(subtasks = d.subtasks.filterIndexed { i, _ -> i != index }) }
                    },
                )
            }
            TextButton(onClick = { viewModel.editDraft(item.key) { it.copy(subtasks = it.subtasks + "") } }) {
                Text(stringResource(R.string.s2t_add_subtask))
            }
        }
    }
}

@Composable
private fun SubtaskRow(text: String, onChange: (String) -> Unit, onRemove: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = text,
            onValueChange = onChange,
            modifier = Modifier.weight(1f),
            label = { Text(stringResource(R.string.s2t_subtask)) },
            singleLine = true,
        )
        IconButton(onClick = onRemove) {
            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.s2t_remove))
        }
    }
}

private fun formatDue(context: Context, millis: Long): String = DateUtils.formatDateTime(
    context,
    millis,
    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH,
)

/** DatePickerState works in UTC midnight millis. */
private fun LocalDate.toUtcMillis(): Long = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
