package com.ishay.summery.data.repo

import androidx.room.withTransaction
import com.ishay.summery.data.db.AppDatabase
import com.ishay.summery.data.db.toDomain
import com.ishay.summery.data.db.toEntity
import com.ishay.summery.domain.Task
import com.ishay.summery.domain.TaskRepository
import com.ishay.summery.domain.TaskStatus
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

    override suspend fun insert(task: Task): Long = db.withTransaction {
        val id = dao.insert(task.toEntity())
        dao.upsertSubtasks(task.subtasks.mapIndexed { i, s -> s.toEntity(id, i, storedId = 0) })
        id
    }

    override suspend fun restore(tasks: List<Task>) = db.withTransaction {
        dao.upsertAll(tasks.map { it.toEntity() })
        for (task in tasks) {
            dao.deleteSubtasksOf(task.id)
            dao.upsertSubtasks(task.subtasks.mapIndexed { i, s -> s.toEntity(task.id, i, storedId = s.id) })
        }
    }

    override suspend fun update(task: Task) = db.withTransaction {
        if (dao.update(task.toEntity()) == 0) return@withTransaction
        val existing = dao.subtaskIds(task.id).toSet()
        val removed = existing - task.subtasks.map { it.id }.toSet()
        if (removed.isNotEmpty()) dao.deleteSubtasks(removed.toList())
        dao.upsertSubtasks(
            task.subtasks.mapIndexed { i, s ->
                s.toEntity(task.id, i, storedId = if (s.id in existing) s.id else 0)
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

    override suspend fun delete(ids: List<Long>) = dao.delete(ids)

    override suspend fun merge(ids: List<Long>, merged: Task): Long = db.withTransaction {
        dao.delete(ids)
        val id = dao.insert(merged.toEntity())
        dao.upsertSubtasks(merged.subtasks.mapIndexed { i, s -> s.toEntity(id, i, storedId = 0) })
        id
    }

    override suspend fun deleteDone() = dao.deleteDone()
}
