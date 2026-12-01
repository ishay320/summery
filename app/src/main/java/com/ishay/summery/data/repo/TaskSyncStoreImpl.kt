package com.ishay.summery.data.repo

import androidx.room.withTransaction
import com.ishay.summery.data.db.AppDatabase
import com.ishay.summery.data.db.toEntity
import com.ishay.summery.data.db.toSyncTask
import com.ishay.summery.data.db.writeSubtasks
import com.ishay.summery.domain.SyncTask
import com.ishay.summery.domain.Task
import com.ishay.summery.domain.TaskSyncState
import com.ishay.summery.domain.TaskSyncStore
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TaskSyncStoreImpl @Inject constructor(
    private val db: AppDatabase,
) : TaskSyncStore {
    private val dao = db.taskDao()

    override suspend fun all(source: String, listId: String): List<SyncTask> = dao.ofList(source, listId).map { it.toSyncTask() }

    override suspend fun saveFromRemote(source: String, task: Task, remoteUpdatedAt: Long): Long = db.withTransaction {
        val existing = if (task.id == 0L) null else dao.findEntity(task.id)
        val clean = task.copy(source = source, sourceRecordingId = task.sourceRecordingId ?: existing?.sourceRecordingId)
        val id = if (task.id == 0L) {
            dao.insert(clean.toEntity(TaskSyncState.CLEAN, remoteUpdatedAt))
        } else {
            check(dao.update(clean.toEntity(TaskSyncState.CLEAN, remoteUpdatedAt)) > 0) { "Task ${task.id} not found" }
            task.id
        }
        val storedByExternal = dao.subtasksOf(id).mapNotNull { row -> row.externalId?.let { it to row.id } }.toMap()
        dao.writeSubtasks(
            id,
            task.subtasks.mapIndexed { i, s ->
                s.toEntity(id, i, storedId = s.externalId?.let { storedByExternal[it] } ?: 0L)
            },
        )
        id
    }

    override suspend fun markPushed(
        taskId: Long,
        externalId: String,
        remoteUpdatedAt: Long,
        subtaskExternalIds: Map<Long, String>,
        pushedUpdatedAt: Long,
    ) = db.withTransaction {
        val row = dao.findEntity(taskId) ?: return@withTransaction
        val subtasks = dao.subtasksOf(taskId)
        val sameSubtasks = subtasks.all { it.id in subtaskExternalIds || it.externalId != null } &&
            subtaskExternalIds.keys.all { id -> subtasks.any { it.id == id } }
        dao.setPushed(taskId, externalId, remoteUpdatedAt, clean = row.updatedAt == pushedUpdatedAt && sameSubtasks)
        for ((subtaskId, subtaskExternalId) in subtaskExternalIds) {
            dao.setSubtaskExternalId(subtaskId, subtaskExternalId)
        }
    }

    override suspend fun purge(taskIds: List<Long>) = dao.deleteByIds(taskIds)

    override suspend fun detach(source: String, deleteTasks: Boolean) = db.withTransaction {
        if (deleteTasks) {
            dao.deleteBySource(source)
        } else {
            dao.deleteTombstones(source)
            dao.clearSubtaskExternalIds(source)
            dao.convertToLocal(source)
        }
    }

    override suspend fun detachList(source: String, listId: String) = db.withTransaction {
        dao.deleteSubtasksOfList(source, listId)
        dao.deleteByList(source, listId)
    }

    override fun observePendingCount(): Flow<Int> = dao.observePendingCount()
}
