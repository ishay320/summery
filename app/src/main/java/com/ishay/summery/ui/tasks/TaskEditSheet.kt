package com.ishay.summery.ui.tasks

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Event
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.ishay.summery.R
import com.ishay.summery.domain.Subtask
import com.ishay.summery.domain.Task
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private val DEFAULT_TIME: LocalTime = LocalTime.of(9, 0)

/**
 * Creates a task (id == 0) or edits an existing one. [onSave] receives the full task; status and timestamps
 * are taken from [task] and the ViewModel stamps updatedAt.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaskEditSheet(
    task: Task,
    onSave: (Task) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val zone = ZoneId.systemDefault()
    val isNew = task.id == 0L

    var title by remember(task) { mutableStateOf(task.title) }
    var notes by remember(task) { mutableStateOf(task.notes.orEmpty()) }
    var dueAt by remember(task) { mutableStateOf(task.dueAt) }
    val subtasks = remember(task) { mutableStateListOf<Subtask>().apply { addAll(task.subtasks) } }
    var newSubtask by remember { mutableStateOf("") }
    var showDatePicker by remember { mutableStateOf(false) }
    var showTimePicker by remember { mutableStateOf(false) }

    val dueDateTime = dueAt?.let { Instant.ofEpochMilli(it).atZone(zone) }
    val dueDate = dueDateTime?.toLocalDate()
    val dueTime = dueDateTime?.toLocalTime()

    if (showDatePicker) {
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = (dueDate ?: LocalDate.now(zone))
                .atStartOfDay(ZoneOffset.UTC)
                .toInstant()
                .toEpochMilli(),
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    // DatePicker reports the chosen day as UTC midnight, so read the date in UTC.
                    pickerState.selectedDateMillis?.let { millis ->
                        val date = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
                        dueAt = date.atTime(dueTime ?: DEFAULT_TIME).atZone(zone).toInstant().toEpochMilli()
                    }
                    showDatePicker = false
                }) { Text(stringResource(R.string.taskui_ok)) }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) { Text(stringResource(R.string.taskui_cancel)) }
            },
        ) {
            DatePicker(state = pickerState)
        }
    }

    if (showTimePicker) {
        val timeState = rememberTimePickerState(
            initialHour = (dueTime ?: DEFAULT_TIME).hour,
            initialMinute = (dueTime ?: DEFAULT_TIME).minute,
            is24Hour = DateFormat.is24HourFormat(context),
        )
        AlertDialog(
            onDismissRequest = { showTimePicker = false },
            title = { Text(stringResource(R.string.taskui_time_title)) },
            text = { TimePicker(state = timeState) },
            confirmButton = {
                TextButton(onClick = {
                    val date = dueDate ?: LocalDate.now(zone)
                    dueAt = date.atTime(LocalTime.of(timeState.hour, timeState.minute))
                        .atZone(zone)
                        .toInstant()
                        .toEpochMilli()
                    showTimePicker = false
                }) { Text(stringResource(R.string.taskui_ok)) }
            },
            dismissButton = {
                TextButton(onClick = { showTimePicker = false }) { Text(stringResource(R.string.taskui_cancel)) }
            },
        )
    }

    val addSubtask = {
        val text = newSubtask.trim()
        if (text.isNotEmpty()) {
            subtasks.add(Subtask(title = text))
            newSubtask = ""
        }
    }
    val save = {
        onSave(
            task.copy(
                title = title.trim(),
                notes = notes.trim().takeIf { it.isNotEmpty() },
                dueAt = dueAt,
                subtasks = subtasks.toList(),
            ),
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                stringResource(if (isNew) R.string.taskui_new_task else R.string.taskui_edit_title),
                style = MaterialTheme.typography.titleLarge,
            )
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.taskui_edit_label)) },
                singleLine = true,
            )
            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.taskui_field_details)) },
                minLines = 3,
            )
            Text(
                stringResource(R.string.taskui_field_due),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AssistChip(
                    onClick = { showDatePicker = true },
                    label = { Text(dueDate?.let { formatDate(it) } ?: stringResource(R.string.taskui_field_date)) },
                    leadingIcon = {
                        Icon(Icons.Filled.Event, contentDescription = null, modifier = Modifier.size(AssistChipDefaults.IconSize))
                    },
                )
                AssistChip(
                    onClick = { showTimePicker = true },
                    label = { Text(dueTime?.let { formatTime(it) } ?: stringResource(R.string.taskui_field_time)) },
                    leadingIcon = {
                        Icon(Icons.Filled.AccessTime, contentDescription = null, modifier = Modifier.size(AssistChipDefaults.IconSize))
                    },
                )
                if (dueAt != null) {
                    IconButton(onClick = { dueAt = null }) {
                        Icon(Icons.Filled.Clear, contentDescription = stringResource(R.string.taskui_clear_target))
                    }
                }
            }
            Text(
                stringResource(R.string.taskui_subtasks),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            subtasks.forEachIndexed { index, subtask ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = subtask.done,
                        onCheckedChange = { subtasks[index] = subtask.copy(done = it) },
                    )
                    Text(
                        subtask.title,
                        style = MaterialTheme.typography.bodyLarge,
                        textDecoration = if (subtask.done) TextDecoration.LineThrough else null,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { subtasks.removeAt(index) }) {
                        Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.taskui_subtask_delete))
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = newSubtask,
                    onValueChange = { newSubtask = it },
                    modifier = Modifier.weight(1f),
                    label = { Text(stringResource(R.string.taskui_subtask_label)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { addSubtask() }),
                )
                IconButton(onClick = addSubtask, enabled = newSubtask.isNotBlank()) {
                    Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.taskui_subtask_add))
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (!isNew) {
                    TextButton(onClick = onDelete) {
                        Text(stringResource(R.string.taskui_delete_task), color = MaterialTheme.colorScheme.error)
                    }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.taskui_cancel)) }
                TextButton(onClick = save, enabled = title.isNotBlank()) { Text(stringResource(R.string.taskui_save)) }
            }
        }
    }
}

internal fun formatDueAt(epochMs: Long): String =
    Instant.ofEpochMilli(epochMs)
        .atZone(ZoneId.systemDefault())
        .toLocalDateTime()
        .format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT))

private fun formatDate(date: LocalDate): String =
    date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))

private fun formatTime(time: LocalTime): String =
    time.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
