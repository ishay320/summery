package com.ishay.summery.ui.tasks

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ishay.summery.domain.AppSettings
import com.ishay.summery.domain.SettingsRepository
import com.ishay.summery.domain.Task
import com.ishay.summery.domain.TaskRepository
import com.ishay.summery.domain.TaskSourceState
import com.ishay.summery.domain.TaskSources
import com.ishay.summery.domain.TaskStatus
import com.ishay.summery.domain.TaskSyncManager
import com.ishay.summery.domain.TaskTarget
import com.ishay.summery.domain.VoiceCommandController
import com.ishay.summery.domain.VoiceCommandState
import com.ishay.summery.domain.taskTargets
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class TaskLists(val open: List<Task>, val done: List<Task>)

@HiltViewModel
class TasksViewModel @Inject constructor(
    private val tasks: TaskRepository,
    private val voice: VoiceCommandController,
    private val settings: SettingsRepository,
    private val syncManager: TaskSyncManager,
) : ViewModel() {

    /** Null until the first emission. */
    val taskLists: StateFlow<TaskLists?> = tasks.observeAll()
        .map { all ->
            TaskLists(
                open = all.filter { it.status == TaskStatus.OPEN },
                done = all.filter { it.status == TaskStatus.DONE },
            )
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val voiceState: StateFlow<VoiceCommandState> = voice.state

    /** Null until the first emission. */
    val appSettings: StateFlow<AppSettings?> = settings.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val syncStates: StateFlow<Map<String, TaskSourceState>> = syncManager.states

    fun sourceLabel(id: String): String = syncManager.source(id)?.label ?: id

    fun syncNow() = syncManager.syncNow()

    /** Starts a sync when the screen opens, only if a remote list is available. */
    fun syncOnOpen() {
        viewModelScope.launch {
            if (settings.current().taskTargets().any { it.source != TaskSources.LOCAL }) syncManager.syncNow()
        }
    }

    /** Builds an unsaved task for the edit sheet, owned by [target]. */
    fun newDraft(title: String, target: TaskTarget, onDraft: (Task) -> Unit) {
        val now = System.currentTimeMillis()
        onDraft(Task(title = title, createdAt = now, updatedAt = now, source = target.source, listId = target.listId))
    }

    fun add(title: String, target: TaskTarget) {
        val text = title.trim()
        if (text.isEmpty()) return
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            tasks.insert(Task(title = text, createdAt = now, updatedAt = now, source = target.source, listId = target.listId))
        }
    }

    fun save(task: Task) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            if (task.id == 0L) {
                tasks.insert(task.copy(updatedAt = now))
            } else {
                tasks.update(task.copy(updatedAt = now))
            }
        }
    }

    /** Saves the edited [task], then moves it to [target] (see [TaskRepository.moveTo]). */
    fun saveAndMove(task: Task, target: TaskTarget) {
        viewModelScope.launch {
            tasks.update(task.copy(updatedAt = System.currentTimeMillis()))
            tasks.moveTo(task.id, target)
        }
    }

    fun setSubtaskDone(subtaskId: Long, done: Boolean) {
        viewModelScope.launch { tasks.setSubtaskDone(subtaskId, done) }
    }

    fun toggleDone(id: Long) {
        viewModelScope.launch {
            val task = tasks.get(id) ?: return@launch
            tasks.setDone(listOf(id), done = task.status != TaskStatus.DONE)
        }
    }

    fun delete(id: Long) {
        viewModelScope.launch { tasks.delete(listOf(id)) }
    }

    fun clearDone() {
        viewModelScope.launch { tasks.deleteDone() }
    }

    fun startListening() = voice.startListening()

    fun stopAndProcess() = voice.stopAndProcess()

    fun cancelVoice() = voice.cancel()

    fun dismissVoice() = voice.dismiss()

    fun undoLast() = voice.undoLast()
}
