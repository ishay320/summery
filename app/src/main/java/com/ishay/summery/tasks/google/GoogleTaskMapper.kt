package com.ishay.summery.tasks.google

import com.ishay.summery.domain.Subtask
import com.ishay.summery.domain.Task
import com.ishay.summery.domain.TaskSources
import com.ishay.summery.domain.TaskStatus
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId

/** Pure mapping between local tasks and Google Tasks. Google stores only the date of `due`. */
internal object GoogleTaskMapper {
    private val DEFAULT_DUE_TIME: LocalTime = LocalTime.of(9, 0)

    fun toWrite(task: Task, zone: ZoneId): GTaskWrite = GTaskWrite(
        title = task.title,
        notes = task.notes,
        completed = task.status == TaskStatus.DONE,
        dueDate = task.dueAt?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate().toString() },
    )

    fun subtaskWrite(subtask: Subtask): GTaskWrite = GTaskWrite(
        title = subtask.title,
        notes = null,
        completed = subtask.done,
        dueDate = null,
    )

    /** [subtasks] are the remote descendants of [top] in display order, see [descendants]. */
    fun toLocal(top: GTask, subtasks: List<GTask>, listId: String, existing: Task?, zone: ZoneId, nowMs: Long): Task {
        val done = top.completed
        return Task(
            id = existing?.id ?: 0L,
            title = top.title,
            notes = top.notes?.takeIf { it.isNotEmpty() },
            status = if (done) TaskStatus.DONE else TaskStatus.OPEN,
            createdAt = existing?.createdAt ?: nowMs,
            updatedAt = remoteVersion(top, subtasks),
            completedAt = if (done) top.completedAt?.let { toEpochMs(it) } ?: nowMs else null,
            dueAt = toLocalDue(top.due, existing?.dueAt, zone),
            subtasks = subtasks.map { Subtask(title = it.title, done = it.completed, externalId = it.id) },
            sourceRecordingId = existing?.sourceRecordingId,
            source = TaskSources.GOOGLE,
            listId = listId,
            externalId = top.id,
        )
    }

    /** Latest `updated` among the task and its descendants: any change in the remote task shows up here. */
    fun remoteVersion(top: GTask, subtasks: List<GTask>): Long =
        subtasks.fold(toEpochMs(top.updated)) { acc, sub -> maxOf(acc, toEpochMs(sub.updated)) }

    /** Live remote children per parent id, each list sorted by `position`. */
    fun childIndex(live: List<GTask>): Map<String, List<GTask>> =
        live.mapNotNull { task -> task.parent?.let { it to task } }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, children) -> children.sortedBy { it.position } }

    /** Depth-first: each child followed by its own subtree, so deeper levels flatten under the top ancestor. */
    fun descendants(rootId: String, index: Map<String, List<GTask>>): List<GTask> {
        val out = mutableListOf<GTask>()
        fun visit(parentId: String) {
            index[parentId].orEmpty().forEach { child ->
                out += child
                visit(child.id)
            }
        }
        visit(rootId)
        return out
    }

    fun toEpochMs(rfc3339: String): Long = OffsetDateTime.parse(rfc3339).toInstant().toEpochMilli()

    private fun toLocalDue(remoteDue: String?, existingDueAt: Long?, zone: ZoneId): Long? {
        if (remoteDue == null) return null
        val date = LocalDate.parse(remoteDue.take(10))
        if (existingDueAt != null && Instant.ofEpochMilli(existingDueAt).atZone(zone).toLocalDate() == date) {
            return existingDueAt
        }
        return date.atTime(DEFAULT_DUE_TIME).atZone(zone).toInstant().toEpochMilli()
    }
}
