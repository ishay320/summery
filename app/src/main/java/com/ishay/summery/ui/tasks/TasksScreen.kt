package com.ishay.summery.ui.tasks

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ishay.summery.R
import com.ishay.summery.domain.AppSettings
import com.ishay.summery.domain.Task
import com.ishay.summery.domain.TaskSources
import com.ishay.summery.domain.TaskStatus
import com.ishay.summery.domain.TaskTarget
import com.ishay.summery.domain.newTaskTarget
import com.ishay.summery.domain.taskTargets
import kotlinx.coroutines.launch

enum class TasksQuickAction { TEXT, VOICE }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TasksScreen(
    onOpenSettings: () -> Unit,
    quickAction: TasksQuickAction? = null,
    onQuickActionHandled: () -> Unit = {},
    viewModel: TasksViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHost = remember { SnackbarHostState() }
    val lists by viewModel.taskLists.collectAsStateWithLifecycle()
    val voice by viewModel.voiceState.collectAsStateWithLifecycle()
    val appSettings by viewModel.appSettings.collectAsStateWithLifecycle()
    val syncStates by viewModel.syncStates.collectAsStateWithLifecycle()

    val settings = appSettings
    val targets = settings?.taskTargets().orEmpty()
    val remoteTargets = targets.filter { it.source != TaskSources.LOCAL }
    val hasRemote = remoteTargets.isNotEmpty()
    val multiSource = remoteTargets.map { it.source }.distinct().size > 1

    var showQuickAdd by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Task?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var doneExpanded by rememberSaveable { mutableStateOf(false) }
    var filterSource by rememberSaveable { mutableStateOf<String?>(null) }
    var filterList by rememberSaveable { mutableStateOf<String?>(null) }
    var dismissedError by rememberSaveable { mutableStateOf<String?>(null) }
    val activeFilter = filterSource?.let { TaskTarget(it, filterList) }?.takeIf { it in targets }
    val creationTarget = activeFilter ?: settings?.newTaskTarget() ?: TaskTarget(TaskSources.LOCAL, null)
    val syncing = syncStates.values.any { it.syncing }
    val syncError = syncStates.entries.firstNotNullOfOrNull { (id, state) -> state.error?.let { id to it } }

    val voiceHint = stringResource(R.string.taskui_voice_hint)
    LaunchedEffect(quickAction) {
        val action = quickAction ?: return@LaunchedEffect
        when (action) {
            TasksQuickAction.TEXT -> showQuickAdd = true
            TasksQuickAction.VOICE -> snackbarHost.showSnackbar(voiceHint)
        }
        onQuickActionHandled()
    }
    LaunchedEffect(Unit) { viewModel.syncOnOpen() }

    val micDeniedMessage = stringResource(R.string.taskui_mic_denied)
    val appSettingsLabel = stringResource(R.string.taskui_app_settings)
    val onPermissionDenied: () -> Unit = {
        scope.launch {
            val result = snackbarHost.showSnackbar(micDeniedMessage, actionLabel = appSettingsLabel)
            if (result == SnackbarResult.ActionPerformed) {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
                )
            }
        }
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text(stringResource(R.string.taskui_title)) },
                    actions = {
                        if (hasRemote) {
                            if (syncing) {
                                Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                }
                            } else {
                                IconButton(onClick = viewModel::syncNow) {
                                    Icon(Icons.Filled.Sync, contentDescription = stringResource(R.string.tasksync_sync))
                                }
                            }
                        }
                        if (lists?.done?.isNotEmpty() == true) {
                            IconButton(onClick = { confirmClear = true }) {
                                Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.taskui_clear_done))
                            }
                        }
                        IconButton(onClick = onOpenSettings) {
                            Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.taskui_settings))
                        }
                    },
                )
                if (hasRemote) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = activeFilter == null,
                            onClick = {
                                filterSource = null
                                filterList = null
                            },
                            label = { Text(stringResource(R.string.tasksync_filter_all)) },
                        )
                        targets.forEach { target ->
                            FilterChip(
                                selected = activeFilter == target,
                                onClick = {
                                    filterSource = target.source
                                    filterList = target.listId
                                },
                                label = { Text(targetName(target, settings, viewModel::sourceLabel)) },
                            )
                        }
                    }
                }
                syncError?.takeIf { it.second != dismissedError }?.let { (id, error) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.errorContainer)
                            .padding(start = 16.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(R.string.tasksync_sync_error, viewModel.sourceLabel(id), error),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { dismissedError = error }) {
                            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.tasksync_dismiss))
                        }
                    }
                }
            }
        },
        floatingActionButton = {
            SmallFloatingActionButton(onClick = { showQuickAdd = true }) {
                Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.taskui_quick_add_title))
            }
        },
        bottomBar = {
            PushToTalkButton(
                state = voice,
                onStart = viewModel::startListening,
                onStop = viewModel::stopAndProcess,
                onCancel = viewModel::cancelVoice,
                onDismiss = viewModel::dismissVoice,
                onUndo = viewModel::undoLast,
                onPermissionDenied = onPermissionDenied,
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            )
        },
        snackbarHost = { SnackbarHost(snackbarHost) },
    ) { innerPadding ->
        val data = lists ?: return@Scaffold
        val shown = TaskLists(data.open.inTarget(activeFilter), data.done.inTarget(activeFilter))
        if (data.open.isEmpty() && data.done.isEmpty()) {
            EmptyState(Modifier.padding(innerPadding))
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().padding(innerPadding),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (shown.open.isEmpty()) {
                    item(key = "all_done") {
                        Text(
                            stringResource(R.string.taskui_all_done),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 12.dp),
                        )
                    }
                }
                items(shown.open, key = { it.id }) { task ->
                    TaskRow(
                        task = task,
                        badge = taskBadge(task, settings, multiSource, viewModel::sourceLabel),
                        onToggle = { viewModel.toggleDone(task.id) },
                        onEdit = { editing = task },
                        onDelete = { viewModel.delete(task.id) },
                        onSubtaskToggle = { id, done -> viewModel.setSubtaskDone(id, done) },
                    )
                }
                if (shown.done.isNotEmpty()) {
                    item(key = "done_header") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { doneExpanded = !doneExpanded }
                                .padding(horizontal = 4.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                stringResource(R.string.taskui_done_section, shown.done.size),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            Icon(
                                if (doneExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                contentDescription = stringResource(
                                    if (doneExpanded) R.string.taskui_done_collapse else R.string.taskui_done_expand,
                                ),
                            )
                        }
                    }
                    if (doneExpanded) {
                        items(shown.done, key = { it.id }) { task ->
                            TaskRow(
                                task = task,
                                badge = taskBadge(task, settings, multiSource, viewModel::sourceLabel),
                                onToggle = { viewModel.toggleDone(task.id) },
                                onEdit = { editing = task },
                                onDelete = { viewModel.delete(task.id) },
                                onSubtaskToggle = { id, done -> viewModel.setSubtaskDone(id, done) },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showQuickAdd) {
        QuickAddSheet(
            onAdd = { viewModel.add(it, creationTarget) },
            onMoreDetails = { title -> viewModel.newDraft(title, creationTarget) { editing = it } },
            onDismiss = { showQuickAdd = false },
        )
    }

    editing?.let { task ->
        TaskEditSheet(
            task = task,
            targets = targets,
            settings = settings,
            sourceLabel = viewModel::sourceLabel,
            onSave = { updated ->
                viewModel.save(updated)
                editing = null
            },
            onMove = { updated, target ->
                viewModel.saveAndMove(updated, target)
                editing = null
            },
            onDelete = {
                viewModel.delete(task.id)
                editing = null
            },
            onDismiss = { editing = null },
        )
    }

    if (confirmClear) {
        val count = lists?.done?.size ?: 0
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.taskui_clear_done_title)) },
            text = { Text(stringResource(R.string.taskui_clear_done_body, count)) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.clearDone()
                    confirmClear = false
                }) { Text(stringResource(R.string.taskui_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.taskui_cancel)) }
            },
        )
    }
}

@Composable
private fun EmptyState(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(R.string.taskui_empty_title),
            style = MaterialTheme.typography.titleLarge,
        )
        Text(
            stringResource(R.string.taskui_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TaskRow(
    task: Task,
    badge: String?,
    onToggle: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onSubtaskToggle: (Long, Boolean) -> Unit,
) {
    val done = task.status == TaskStatus.DONE
    val dueAt = task.dueAt
    val overdue = !done && dueAt != null && dueAt < System.currentTimeMillis()
    val subtasksDone = task.subtasks.count { it.done }
    var expanded by rememberSaveable(task.id) { mutableStateOf(false) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = done, onCheckedChange = { onToggle() })
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clickable(onClick = onEdit)
                        .padding(vertical = 8.dp),
                ) {
                    Text(
                        task.title,
                        style = MaterialTheme.typography.bodyLarge,
                        textDecoration = if (done) TextDecoration.LineThrough else null,
                        color = if (done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    )
                    task.notes?.takeIf { it.isNotBlank() }?.let { notes ->
                        Text(
                            notes,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (dueAt != null || task.sourceRecordingId != null || badge != null) {
                        Row(
                            modifier = Modifier.padding(top = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (dueAt != null) {
                                AssistChip(
                                    onClick = onEdit,
                                    label = {
                                        Text(
                                            stringResource(
                                                if (overdue) R.string.taskui_due_overdue else R.string.taskui_due,
                                                formatDueAt(dueAt),
                                            ),
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Filled.Schedule,
                                            contentDescription = null,
                                            modifier = Modifier.size(AssistChipDefaults.IconSize),
                                        )
                                    },
                                    colors = if (overdue) {
                                        AssistChipDefaults.assistChipColors(
                                            labelColor = MaterialTheme.colorScheme.error,
                                            leadingIconContentColor = MaterialTheme.colorScheme.error,
                                        )
                                    } else {
                                        AssistChipDefaults.assistChipColors()
                                    },
                                )
                            }
                            badge?.let { label ->
                                AssistChip(
                                    onClick = onEdit,
                                    label = { Text(label) },
                                )
                            }
                            if (task.sourceRecordingId != null) {
                                Icon(
                                    Icons.Filled.Mic,
                                    contentDescription = stringResource(R.string.taskui_from_recording),
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    if (task.subtasks.isNotEmpty()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                stringResource(R.string.taskui_subtasks_progress, subtasksDone, task.subtasks.size),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            LinearProgressIndicator(
                                progress = { subtasksDone.toFloat() / task.subtasks.size },
                                modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                            )
                            IconButton(onClick = { expanded = !expanded }) {
                                Icon(
                                    if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                    contentDescription = stringResource(
                                        if (expanded) R.string.taskui_subtasks_collapse else R.string.taskui_subtasks_expand,
                                    ),
                                )
                            }
                        }
                    }
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.taskui_delete_task))
                }
            }
            if (expanded && task.subtasks.isNotEmpty()) {
                Column(modifier = Modifier.padding(start = 48.dp, bottom = 4.dp)) {
                    task.subtasks.forEach { subtask ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = subtask.done,
                                onCheckedChange = { onSubtaskToggle(subtask.id, it) },
                            )
                            Text(
                                subtask.title,
                                style = MaterialTheme.typography.bodyMedium,
                                textDecoration = if (subtask.done) TextDecoration.LineThrough else null,
                                color = if (subtask.done) {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun List<Task>.inTarget(target: TaskTarget?): List<Task> =
    if (target == null) this else filter { it.source == target.source && it.listId == target.listId }

/** Name of a remote list as the user chose it in settings; falls back to the list id when the list is unknown. */
internal fun AppSettings.listTitle(target: TaskTarget): String =
    tasks.sources[target.source]?.lists?.firstOrNull { it.id == target.listId }?.title ?: target.listId.orEmpty()

/** "Local", or "<source label> / <list title>" for a remote list. */
@Composable
internal fun targetName(target: TaskTarget, settings: AppSettings?, sourceLabel: (String) -> String): String =
    if (target.source == TaskSources.LOCAL) {
        stringResource(R.string.tasksync_source_local)
    } else {
        stringResource(
            R.string.tasksync_target_name,
            sourceLabel(target.source),
            settings?.listTitle(target) ?: target.listId.orEmpty(),
        )
    }

/** Row badge of a task: null for local tasks; the list title, prefixed by the source label when several sources are connected. */
@Composable
private fun taskBadge(task: Task, settings: AppSettings?, multiSource: Boolean, sourceLabel: (String) -> String): String? {
    if (task.source == TaskSources.LOCAL) return null
    val target = TaskTarget(task.source, task.listId)
    return if (multiSource) {
        targetName(target, settings, sourceLabel)
    } else {
        settings?.listTitle(target) ?: target.listId.orEmpty()
    }
}
