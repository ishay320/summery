package com.ishay.summery.data.repo

import androidx.room.withTransaction
import com.ishay.summery.data.db.AppDatabase
import com.ishay.summery.data.db.toDomain
import com.ishay.summery.data.db.toEntity
import com.ishay.summery.data.db.writeSubtasks
import com.ishay.summery.data.db.writeSyncState
import com.ishay.summery.domain.Task
import com.ishay.summery.domain.TaskRepository
import com.ishay.summery.domain.TaskSources
import com.ishay.summery.domain.TaskStatus
import com.ishay.summery.domain.TaskSyncState
import com.ishay.summery.domain.TaskTarget
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TaskRepositoryImpl @Inject constructor(
    private val db: AppDatabase,
) : TaskRepository {
    private val dao = db.taskDao()

    override fun observeAll(): Flow<List<Task>> = dao.observeAll().map { list -> list.map { it.toDomain() } }

    override suspend fun get(id: Long): Task? = dao.get(id)?.toDomain()

    override suspend fun getOpen(): List<Task> = dao.getOpen().map { it.toDomain() }

    override suspend fun insert(task: Task): Long = db.withTransaction { insertTask(task) }

    override suspend fun restore(tasks: List<Task>) = db.withTransaction {
        for (task in tasks) {
            dao.upsert(task.toEntity(writeSyncState(task.source), remoteUpdatedAt = dao.findEntity(task.id)?.remoteUpdatedAt))
            dao.deleteSubtasksOf(task.id)
            dao.upsertSubtasks(task.subtasks.mapIndexed { i, s -> s.toEntity(task.id, i, storedId = s.id) })
        }
    }

    override suspend fun update(task: Task) = db.withTransaction {
        val row = dao.findEntity(task.id) ?: return@withTransaction
        if (row.syncState == TaskSyncState.DELETED) return@withTransaction
        dao.update(
            task.copy(source = row.source, listId = row.listId, externalId = row.externalId)
                .toEntity(writeSyncState(row.source), row.remoteUpdatedAt),
        )
        val stored = dao.subtasksOf(task.id).associateBy { it.id }
        dao.writeSubtasks(
            task.id,
            task.subtasks.mapIndexed { i, s ->
                val kept = stored[s.id]
                s.toEntity(task.id, i, storedId = kept?.id ?: 0L, externalId = kept?.externalId)
            },
        )
    }

    override suspend fun setDone(ids: List<Long>, done: Boolean) {
        if (ids.isEmpty()) return
        val now = System.currentTimeMillis()
        dao.setStatus(
            ids = ids,
            status = if (done) TaskStatus.DONE else TaskStatus.OPEN,
            completedAt = if (done) now else null,
            now = now,
        )
    }

    override suspend fun setSubtaskDone(subtaskId: Long, done: Boolean) = db.withTransaction {
        dao.touchParentOfSubtask(subtaskId, System.currentTimeMillis())
        dao.setSubtaskDone(subtaskId, done)
    }

    override suspend fun delete(ids: List<Long>) = db.withTransaction {
        dao.hardDelete(ids)
        dao.markDeleted(ids)
    }

    override suspend fun merge(ids: List<Long>, merged: Task): Long = db.withTransaction {
        delete(ids)
        insertTask(merged)
    }

    override suspend fun deleteDone() = db.withTransaction {
        dao.hardDeleteDone()
        dao.markDeletedDone()
    }

    override suspend fun moveTo(id: Long, target: TaskTarget) = db.withTransaction {
        val row = dao.findEntity(id) ?: return@withTransaction
        if (row.externalId != null) return@withTransaction
        val listId = if (target.source == TaskSources.LOCAL) null else target.listId ?: return@withTransaction
        dao.moveTo(id, target.source, listId, writeSyncState(target.source))
    }

    private suspend fun insertTask(task: Task): Long {
        val id = dao.insert(task.copy(id = 0).toEntity(writeSyncState(task.source), remoteUpdatedAt = null))
        dao.upsertSubtasks(task.subtasks.mapIndexed { i, s -> s.toEntity(id, i, storedId = 0) })
        return id
    }
}
