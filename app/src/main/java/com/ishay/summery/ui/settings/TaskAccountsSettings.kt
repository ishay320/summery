package com.ishay.summery.ui.settings

import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.ishay.summery.R
import com.ishay.summery.domain.AppSettings
import com.ishay.summery.domain.ConnectStep
import com.ishay.summery.domain.RemoteTaskList
import com.ishay.summery.domain.SettingsRepository
import com.ishay.summery.domain.TaskSource
import com.ishay.summery.domain.TaskSourceConfig
import com.ishay.summery.domain.TaskSourceState
import com.ishay.summery.domain.TaskSyncManager
import com.ishay.summery.domain.TaskSources
import com.ishay.summery.domain.isReady
import com.ishay.summery.domain.newTaskTarget
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val DEFAULT_LIST_TITLE = "My Tasks"

/** Connect step waiting for the user in a system dialog. Compared by identity: every step is a new sender. */
class TaskConnectRequest(val sourceId: String, val intentSender: IntentSender)

data class TaskListPicker(
    val sourceId: String,
    val lists: List<RemoteTaskList>,
    /** Ids of the lists to mirror; never empty. */
    val checkedIds: Set<String>,
    /** One of [checkedIds]; where new tasks go. */
    val defaultId: String?,
    /** Lists mirrored before the dialog opened; unchecking one deletes its tasks from this phone. */
    val mirroredIds: Set<String>,
)

data class TaskAccountsUi(
    val busySourceId: String? = null,
    val pendingConnect: TaskConnectRequest? = null,
    val picker: TaskListPicker? = null,
    val disconnectId: String? = null,
    val error: String? = null,
)

@HiltViewModel
class TaskAccountsViewModel @Inject constructor(
    private val taskSyncManager: TaskSyncManager,
    private val settingsRepository: SettingsRepository,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    val settings: StateFlow<AppSettings?> =
        settingsRepository.settings.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val sources: List<TaskSource> = taskSyncManager.sources
    val states: StateFlow<Map<String, TaskSourceState>> = taskSyncManager.states

    private val _ui = MutableStateFlow(TaskAccountsUi())
    val ui: StateFlow<TaskAccountsUi> = _ui.asStateFlow()

    fun sourceLabel(id: String): String = sources.firstOrNull { it.id == id }?.label ?: id

    fun connect(sourceId: String) {
        val source = taskSyncManager.source(sourceId) ?: return
        runFor(sourceId) { handleConnectStep(sourceId, source.connect()) }
    }

    fun onConnectResult(data: Intent?) {
        val pending = _ui.value.pendingConnect ?: return
        val source = taskSyncManager.source(pending.sourceId) ?: return
        _ui.update { it.copy(pendingConnect = null) }
        runFor(pending.sourceId) { handleConnectStep(pending.sourceId, source.completeConnect(data)) }
    }

    fun chooseList(sourceId: String) = runFor(sourceId) { loadPicker(sourceId) }

    fun toggleListChecked(listId: String) = _ui.update { ui ->
        val picker = ui.picker ?: return@update ui
        val checked = if (listId in picker.checkedIds) picker.checkedIds - listId else picker.checkedIds + listId
        if (checked.isEmpty()) return@update ui
        val defaultId = picker.defaultId?.takeIf { it in checked } ?: picker.lists.first { it.id in checked }.id
        ui.copy(picker = picker.copy(checkedIds = checked, defaultId = defaultId))
    }

    fun selectPickerDefault(listId: String) = _ui.update { it.copy(picker = it.picker?.copy(defaultId = listId)) }

    fun dismissPicker() = _ui.update { it.copy(picker = null) }

    fun confirmPicker() {
        val picker = _ui.value.picker ?: return
        val defaultId = picker.defaultId ?: return
        val lists = picker.lists.filter { it.id in picker.checkedIds }
        if (lists.isEmpty()) return
        val source = taskSyncManager.source(picker.sourceId) ?: return
        _ui.update { it.copy(picker = null) }
        runFor(picker.sourceId) {
            source.setLists(lists, defaultId)
            taskSyncManager.syncNow()
        }
    }

    fun setDefaultList(sourceId: String, listId: String) {
        val source = taskSyncManager.source(sourceId) ?: return
        runFor(sourceId) {
            val lists = settingsRepository.current().tasks.sources[sourceId]?.lists.orEmpty()
            if (lists.isNotEmpty()) source.setLists(lists, listId)
        }
    }

    fun syncNow() = taskSyncManager.syncNow()

    fun askDisconnect(sourceId: String) = _ui.update { it.copy(disconnectId = sourceId) }

    fun dismissDisconnect() = _ui.update { it.copy(disconnectId = null) }

    fun disconnect(removeTasks: Boolean) {
        val id = _ui.value.disconnectId ?: return
        val source = taskSyncManager.source(id) ?: return
        _ui.update { it.copy(disconnectId = null) }
        runFor(id) { source.disconnect(removeTasks) }
    }

    fun setDefaultSource(sourceId: String) {
        settingsWriteScope.launch {
            settingsRepository.update { it.copy(tasks = it.tasks.copy(defaultSource = sourceId)) }
        }
    }

    private suspend fun handleConnectStep(sourceId: String, step: ConnectStep) {
        when (step) {
            ConnectStep.Connected -> loadPicker(sourceId)
            is ConnectStep.UserAction -> _ui.update { it.copy(pendingConnect = TaskConnectRequest(sourceId, step.intentSender)) }
            is ConnectStep.Failed -> _ui.update { it.copy(error = step.message) }
        }
    }

    private suspend fun loadPicker(sourceId: String) {
        val source = taskSyncManager.source(sourceId) ?: return
        val config = settingsRepository.current().tasks.sources[sourceId]
        val lists = source.lists()
        val mirroredIds = config?.lists?.map { it.id }?.toSet().orEmpty()
        val preset = lists.filter { it.id in mirroredIds }
            .ifEmpty { listOfNotNull(lists.firstOrNull { it.title == DEFAULT_LIST_TITLE } ?: lists.firstOrNull()) }
        val checkedIds = preset.map { it.id }.toSet()
        val defaultId = config?.defaultListId?.takeIf { it in checkedIds } ?: preset.firstOrNull()?.id
        _ui.update {
            it.copy(picker = TaskListPicker(sourceId, lists, checkedIds, defaultId, mirroredIds))
        }
    }

    private fun runFor(sourceId: String, block: suspend () -> Unit) {
        viewModelScope.launch {
            _ui.update { it.copy(busySourceId = sourceId, error = null) }
            try {
                block()
            } catch (e: Exception) {
                val message = e.message?.takeIf { it.isNotBlank() } ?: context.getString(R.string.tacc_error_generic)
                _ui.update { it.copy(error = message) }
            } finally {
                _ui.update { it.copy(busySourceId = null) }
            }
        }
    }
}

@Composable
fun TaskAccountsScreen(onBack: () -> Unit) {
    val vm: TaskAccountsViewModel = hiltViewModel()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val states by vm.states.collectAsStateWithLifecycle()
    val ui by vm.ui.collectAsStateWithLifecycle()

    val connectLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        vm.onConnectResult(result.data)
    }
    LaunchedEffect(ui.pendingConnect) {
        ui.pendingConnect?.let { connectLauncher.launch(IntentSenderRequest.Builder(it.intentSender).build()) }
    }

    SettingsScaffold(title = stringResource(R.string.tacc_title), onBack = onBack) {
        val s = settings
        if (s == null) {
            LoadingBox()
            return@SettingsScaffold
        }
        ScrollColumn {
            ListItem(
                headlineContent = { Text(stringResource(R.string.tacc_local_title)) },
                supportingContent = { Text(stringResource(R.string.tacc_local_summary)) },
            )
            HorizontalDivider()
            HelperText(stringResource(R.string.tacc_help))

            ui.error?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }

            vm.sources.forEach { source ->
                val state = states[source.id] ?: TaskSourceState()
                TaskSourceCard(
                    label = source.label,
                    state = state,
                    config = s.tasks.sources[source.id],
                    busy = ui.busySourceId == source.id,
                    onConnect = { vm.connect(source.id) },
                    onChooseList = { vm.chooseList(source.id) },
                    onSyncNow = vm::syncNow,
                    onDisconnect = { vm.askDisconnect(source.id) },
                    onDefaultList = { listId -> vm.setDefaultList(source.id, listId) },
                )
            }

            SectionHeader(stringResource(R.string.tacc_default_group))
            HelperText(stringResource(R.string.tacc_default_help))
            val effective = s.newTaskTarget().source
            val options = listOf(TaskSources.LOCAL) + vm.sources.map { it.id }.filter { s.tasks.sources[it]?.isReady() == true }
            options.forEach { id ->
                val label = if (id == TaskSources.LOCAL) stringResource(R.string.tacc_local_label) else vm.sourceLabel(id)
                ListItem(
                    headlineContent = { Text(label) },
                    leadingContent = { RadioButton(selected = id == effective, onClick = null) },
                    modifier = Modifier.selectable(
                        selected = id == effective,
                        role = Role.RadioButton,
                        onClick = { vm.setDefaultSource(id) },
                    ),
                )
            }
        }
    }

    ui.picker?.let { picker ->
        TaskListPickerDialog(
            picker = picker,
            onToggle = vm::toggleListChecked,
            onDefault = vm::selectPickerDefault,
            onConfirm = vm::confirmPicker,
            onDismiss = vm::dismissPicker,
        )
    }

    ui.disconnectId?.let { id ->
        AlertDialog(
            onDismissRequest = vm::dismissDisconnect,
            title = { Text(stringResource(R.string.tacc_disconnect_title, vm.sourceLabel(id))) },
            text = { Text(stringResource(R.string.tacc_disconnect_text)) },
            confirmButton = {
                TextButton(onClick = { vm.disconnect(removeTasks = true) }) {
                    Text(stringResource(R.string.tacc_disconnect_remove))
                }
            },
            dismissButton = {
                TextButton(onClick = { vm.disconnect(removeTasks = false) }) {
                    Text(stringResource(R.string.tacc_disconnect_keep))
                }
            },
        )
    }
}

@Composable
private fun TaskSourceCard(
    label: String,
    state: TaskSourceState,
    config: TaskSourceConfig?,
    busy: Boolean,
    onConnect: () -> Unit,
    onChooseList: () -> Unit,
    onSyncNow: () -> Unit,
    onDisconnect: () -> Unit,
    onDefaultList: (String) -> Unit,
) {
    val defaultTitle = config?.lists?.firstOrNull { it.id == config.defaultListId }?.title
    val titles = state.listTitles.map { if (it == defaultTitle) stringResource(R.string.tacc_list_default_mark, it) else it }
    val status = when {
        state.syncing -> stringResource(R.string.tacc_status_syncing)
        !state.connected -> stringResource(R.string.tacc_status_off)
        titles.isEmpty() -> stringResource(R.string.tacc_status_no_list)
        else -> stringResource(R.string.tacc_status_connected, titles.joinToString(", "))
    }

    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            }
            Text(status, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
            state.lastSyncAt?.let { at ->
                val relative = DateUtils.getRelativeTimeSpanString(
                    at,
                    System.currentTimeMillis(),
                    DateUtils.MINUTE_IN_MILLIS,
                ).toString()
                Text(
                    stringResource(R.string.tacc_last_sync, relative),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            state.error?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }

            if (!state.connected) {
                Button(onClick = onConnect, enabled = !busy, modifier = Modifier.padding(top = 8.dp)) {
                    Text(stringResource(R.string.tacc_connect))
                }
            } else {
                if (config != null && config.lists.isNotEmpty()) {
                    DefaultListDropdown(
                        lists = config.lists,
                        defaultId = config.defaultListId,
                        enabled = !busy,
                        onSelect = onDefaultList,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    TextButton(onClick = onChooseList, enabled = !busy) { Text(stringResource(R.string.tacc_choose_list)) }
                    TextButton(onClick = onSyncNow, enabled = !busy && !state.syncing) {
                        Text(stringResource(R.string.tacc_sync_now))
                    }
                }
                TextButton(onClick = onDisconnect, enabled = !busy) {
                    Text(stringResource(R.string.tacc_disconnect), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
private fun DefaultListDropdown(
    lists: List<RemoteTaskList>,
    defaultId: String?,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.tacc_default_list_label),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        Box {
            TextButton(onClick = { expanded = true }, enabled = enabled) {
                Text(lists.firstOrNull { it.id == defaultId }?.title.orEmpty())
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                lists.forEach { list ->
                    DropdownMenuItem(
                        text = { Text(list.title) },
                        onClick = {
                            expanded = false
                            onSelect(list.id)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun TaskListPickerDialog(
    picker: TaskListPicker,
    onToggle: (String) -> Unit,
    onDefault: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val removesMirrored = picker.mirroredIds.any { it !in picker.checkedIds }
    val checkedLists = picker.lists.filter { it.id in picker.checkedIds }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tacc_pick_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (removesMirrored) {
                    Text(
                        stringResource(R.string.tacc_pick_removed_warning),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
                if (picker.lists.isEmpty()) {
                    Text(stringResource(R.string.tacc_pick_empty), style = MaterialTheme.typography.bodyMedium)
                }
                picker.lists.forEach { list ->
                    val checked = list.id in picker.checkedIds
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .toggleable(value = checked, role = Role.Checkbox, onValueChange = { onToggle(list.id) })
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = checked, onCheckedChange = null)
                        Text(list.title, modifier = Modifier.padding(start = 8.dp))
                    }
                }
                if (checkedLists.isNotEmpty()) {
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    Text(
                        stringResource(R.string.tacc_default_group),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
                    checkedLists.forEach { list ->
                        val selected = list.id == picker.defaultId
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectable(selected = selected, role = Role.RadioButton, onClick = { onDefault(list.id) })
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = selected, onClick = null)
                            Text(list.title, modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = checkedLists.isNotEmpty() && picker.defaultId != null) {
                Text(stringResource(R.string.tacc_pick_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.tacc_cancel)) }
        },
    )
}
