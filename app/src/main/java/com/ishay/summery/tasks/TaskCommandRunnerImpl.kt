package com.ishay.summery.tasks

import android.content.Context
import com.ishay.summery.R
import com.ishay.summery.domain.LlmCompletion
import com.ishay.summery.domain.SettingsRepository
import com.ishay.summery.domain.Subtask
import com.ishay.summery.domain.Task
import com.ishay.summery.domain.TaskCommand
import com.ishay.summery.domain.TaskCommandOutcome
import com.ishay.summery.domain.TaskCommandRunner
import com.ishay.summery.domain.TaskRepository
import com.ishay.summery.domain.TaskStatus
import com.ishay.summery.domain.TaskTarget
import com.ishay.summery.domain.newTaskTarget
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Singleton
class TaskCommandRunnerImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val llm: LlmCompletion,
    private val tasks: TaskRepository,
    private val settings: SettingsRepository,
) : TaskCommandRunner {
    private val mutex = Mutex()
    /** Inverse of the last run that changed something. Guarded by [mutex]. */
    private var lastBatch: Batch? = null

    override suspend fun run(text: String): TaskCommandOutcome = mutex.withLock {
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val open = tasks.getOpen()
        val prompt = TaskPrompt.build(text, open, now, zone)
        val reply = llm.complete(prompt.system, prompt.user)
        val commands = TaskCommandParser.parse(
            reply = reply,
            shownIds = open.mapTo(HashSet()) { it.id },
            zone = zone,
            unclearMessage = context.getString(R.string.task_err_unclear),
            mergeMessage = context.getString(R.string.task_err_merge_targets),
        )
        val batch = Batch()
        val target = settings.current().newTaskTarget()
        commands.forEach { applyCommand(it, now, target, batch) }
        if (batch.changed) lastBatch = batch
        TaskCommandOutcome(
            summary = summary(batch, commands.filterIsInstance<TaskCommand.Clarify>().map { it.message }),
            changed = batch.changed,
            canUndo = batch.changed,
        )
    }

    override suspend fun undoLast() {
        mutex.withLock {
            lastBatch?.let { revert(it) }
            lastBatch = null
        }
    }

    /** Ids are claimed once per run so a later command never acts on a task an earlier one already changed. */
    private suspend fun applyCommand(cmd: TaskCommand, now: Long, target: TaskTarget, b: Batch) {
        when (cmd) {
            is TaskCommand.Create -> b.createdIds += tasks.insert(
                newTask(cmd.title, cmd.notes, cmd.dueAt, cmd.subtasks, now, target),
            )
            is TaskCommand.Complete -> {
                val ids = claim(cmd.ids, b).filter { it.status == TaskStatus.OPEN }.map { it.id }
                if (ids.isNotEmpty()) {
                    tasks.setDone(ids, true)
                    b.completedIds += ids
                }
            }
            is TaskCommand.Delete -> {
                val found = claim(cmd.ids, b)
                if (found.isNotEmpty()) {
                    tasks.delete(found.map { it.id })
                    b.deleted += found
                }
            }
            is TaskCommand.Merge -> {
                val found = claim(cmd.ids, b)
                if (found.size >= 2) {
                    val id = tasks.merge(
                        found.map { it.id },
                        newTask(cmd.title, cmd.notes, cmd.dueAt, cmd.subtasks, now, target),
                    )
                    b.mergedIds += id
                    b.merged += found
                }
            }
            is TaskCommand.Clarify -> Unit
        }
    }

    private fun newTask(title: String, notes: String?, dueAt: Long?, subtasks: List<String>, now: Long, target: TaskTarget) = Task(
        title = title,
        notes = notes,
        createdAt = now,
        updatedAt = now,
        dueAt = dueAt,
        subtasks = subtasks.map { Subtask(title = it) },
        source = target.source,
        listId = target.listId,
    )

    private suspend fun claim(ids: List<Long>, b: Batch): List<Task> {
        val fresh = ids.distinct().filter { it !in b.touched }
        b.touched += fresh
        return fresh.mapNotNull { tasks.get(it) }
    }

    private suspend fun revert(b: Batch) {
        val gone = b.createdIds + b.mergedIds
        if (gone.isNotEmpty()) tasks.delete(gone)
        val back = b.deleted + b.merged
        if (back.isNotEmpty()) tasks.restore(back)
        if (b.completedIds.isNotEmpty()) tasks.setDone(b.completedIds, false)
    }

    private fun summary(b: Batch, messages: List<String>): String {
        val counts = buildList {
            if (b.createdIds.isNotEmpty()) add(context.getString(R.string.task_sum_created, b.createdIds.size))
            if (b.completedIds.isNotEmpty()) add(context.getString(R.string.task_sum_completed, b.completedIds.size))
            if (b.deleted.isNotEmpty()) add(context.getString(R.string.task_sum_deleted, b.deleted.size))
            if (b.merged.isNotEmpty()) add(context.getString(R.string.task_sum_merged, b.merged.size))
        }
        val lines = buildList {
            if (counts.isNotEmpty()) add(counts.joinToString(", ") + ".")
            addAll(messages)
        }
        return lines.joinToString(" ").ifEmpty { context.getString(R.string.task_sum_nothing) }
    }

    private class Batch {
        val touched = HashSet<Long>()
        val createdIds = ArrayList<Long>()
        val completedIds = ArrayList<Long>()
        /** Originals removed by delete; restored on undo. */
        val deleted = ArrayList<Task>()
        /** Originals removed by merge; restored on undo. */
        val merged = ArrayList<Task>()
        /** Results of merge; deleted on undo. */
        val mergedIds = ArrayList<Long>()

        val changed: Boolean
            get() = createdIds.isNotEmpty() || completedIds.isNotEmpty() || deleted.isNotEmpty() || mergedIds.isNotEmpty()
    }
}
