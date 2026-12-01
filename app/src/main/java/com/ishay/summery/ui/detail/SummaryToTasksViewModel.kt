package com.ishay.summery.ui.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ishay.summery.domain.SettingsRepository
import com.ishay.summery.domain.Subtask
import com.ishay.summery.domain.SummaryTaskExtractor
import com.ishay.summery.domain.Task
import com.ishay.summery.domain.TaskDraft
import com.ishay.summery.domain.TaskRepository
import com.ishay.summery.domain.newTaskTarget
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface SummaryToTasksState {
    data class Input(val extraInfo: String = "") : SummaryToTasksState
    data object Loading : SummaryToTasksState
    data class Review(val drafts: List<DraftItem>) : SummaryToTasksState
    data object Empty : SummaryToTasksState
    data class Error(val message: String?) : SummaryToTasksState
    data object Saving : SummaryToTasksState
}

/** A proposed task in the review step. [key] is stable across edits; [selected] = will be added. */
data class DraftItem(val key: Long, val draft: TaskDraft, val selected: Boolean = true) {
    val savable: Boolean get() = selected && draft.title.isNotBlank()
}

/** Scoped to the Detail destination (hiltViewModel() inside the sheet). Keeps the flow across sheet re-opens. */
@HiltViewModel
class SummaryToTasksViewModel @Inject constructor(
    private val extractor: SummaryTaskExtractor,
    private val tasks: TaskRepository,
    private val settings: SettingsRepository,
) : ViewModel() {

    private val _state = MutableStateFlow<SummaryToTasksState>(SummaryToTasksState.Input())
    val state: StateFlow<SummaryToTasksState> = _state.asStateFlow()

    private val _saved = Channel<Int>(Channel.BUFFERED)
    /** Emits the number of tasks stored by [addSelected]. */
    val saved: Flow<Int> = _saved.receiveAsFlow()

    private var extraInfo = ""
    private var nextKey = 0L
    private var extractJob: Job? = null

    fun updateExtraInfo(text: String) {
        if (_state.value !is SummaryToTasksState.Input) return
        extraInfo = text
        _state.value = SummaryToTasksState.Input(text)
    }

    fun backToInput() {
        _state.value = SummaryToTasksState.Input(extraInfo)
    }

    fun extract(recordingId: Long) {
        val info = extraInfo.trim().takeIf { it.isNotEmpty() }
        _state.value = SummaryToTasksState.Loading
        extractJob?.cancel()
        extractJob = viewModelScope.launch {
            _state.value = try {
                val drafts = extractor.extract(recordingId, info)
                if (drafts.isEmpty()) {
                    SummaryToTasksState.Empty
                } else {
                    SummaryToTasksState.Review(drafts.map { DraftItem(nextKey++, it) })
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SummaryToTasksState.Error(e.message)
            }
        }
    }

    fun editDraft(key: Long, transform: (TaskDraft) -> TaskDraft) {
        updateReview { items -> items.map { if (it.key == key) it.copy(draft = transform(it.draft)) else it } }
    }

    fun toggleSelected(key: Long) {
        updateReview { items -> items.map { if (it.key == key) it.copy(selected = !it.selected) else it } }
    }

    fun removeDraft(key: Long) {
        updateReview { items -> items.filterNot { it.key == key } }
    }

    fun addSelected(recordingId: Long) {
        val review = _state.value as? SummaryToTasksState.Review ?: return
        val toSave = review.drafts.filter { it.savable }
        if (toSave.isEmpty()) return
        _state.value = SummaryToTasksState.Saving
        viewModelScope.launch {
            _state.value = try {
                val now = System.currentTimeMillis()
                val target = settings.current().newTaskTarget()
                for (item in toSave) {
                    val draft = item.draft
                    tasks.insert(
                        Task(
                            title = draft.title.trim(),
                            notes = draft.notes?.trim()?.takeIf { it.isNotEmpty() },
                            createdAt = now,
                            updatedAt = now,
                            dueAt = draft.dueAt,
                            subtasks = draft.subtasks
                                .map { it.trim() }
                                .filter { it.isNotEmpty() }
                                .map { Subtask(title = it) },
                            sourceRecordingId = recordingId,
                            source = target.source,
                            listId = target.listId,
                        ),
                    )
                }
                extraInfo = ""
                _saved.send(toSave.size)
                SummaryToTasksState.Input()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SummaryToTasksState.Error(e.message)
            }
        }
    }

    private fun updateReview(transform: (List<DraftItem>) -> List<DraftItem>) {
        val current = _state.value as? SummaryToTasksState.Review ?: return
        _state.value = current.copy(drafts = transform(current.drafts))
    }
}
