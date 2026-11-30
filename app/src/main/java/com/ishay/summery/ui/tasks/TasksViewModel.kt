package com.ishay.summery.ui.tasks

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ishay.summery.domain.Task
import com.ishay.summery.domain.TaskRepository
import com.ishay.summery.domain.TaskStatus
import com.ishay.summery.domain.VoiceCommandController
import com.ishay.summery.domain.VoiceCommandState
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

    fun add(title: String) {
        val text = title.trim()
        if (text.isEmpty()) return
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            tasks.insert(Task(title = text, createdAt = now, updatedAt = now))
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
