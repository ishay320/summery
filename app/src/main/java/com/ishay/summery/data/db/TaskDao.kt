package com.ishay.summery.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.ishay.summery.domain.TaskStatus
import com.ishay.summery.domain.TaskSyncState
import kotlinx.coroutines.flow.Flow

/**
 * Sync literals in SQL: syncState 0 CLEAN, 1 DIRTY, 2 DELETED. Reads hide tombstones (syncState 2).
 * "source = 'local'" rows are never DIRTY; a remote-owned row becomes DIRTY on every write.
 */
@Dao
interface TaskDao {
    @Transaction
    @Query(
        "SELECT * FROM tasks WHERE syncState <> 2 ORDER BY CASE status WHEN 'OPEN' THEN 0 ELSE 1 END, " +
            "completedAt DESC, createdAt ASC, id ASC",
    )
    fun observeAll(): Flow<List<TaskWithSubtasks>>

    @Transaction
    @Query("SELECT * FROM tasks WHERE id = :id AND syncState <> 2")
    suspend fun get(id: Long): TaskWithSubtasks?

    @Transaction
    @Query("SELECT * FROM tasks WHERE status = 'OPEN' AND syncState <> 2 ORDER BY createdAt ASC, id ASC")
    suspend fun getOpen(): List<TaskWithSubtasks>

    /** Every row of [source] in remote list [listId], tombstones included. */
    @Transaction
    @Query("SELECT * FROM tasks WHERE source = :source AND listId = :listId ORDER BY id ASC")
    suspend fun ofList(source: String, listId: String): List<TaskWithSubtasks>

    /** Raw row, tombstones included. */
    @Query("SELECT * FROM tasks WHERE id = :id")
    suspend fun findEntity(id: Long): TaskEntity?

    @Insert
    suspend fun insert(entity: TaskEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: TaskEntity)

    /** Returns the number of rows updated (0 when the task does not exist). */
    @Update
    suspend fun update(entity: TaskEntity): Int

    @Query(
        "UPDATE tasks SET status = :status, completedAt = :completedAt, updatedAt = :now, " +
            "syncState = CASE WHEN source = 'local' THEN 0 ELSE 1 END " +
            "WHERE id IN (:ids) AND status <> :status AND syncState <> 2",
    )
    suspend fun setStatus(ids: List<Long>, status: TaskStatus, completedAt: Long?, now: Long)

    @Query("UPDATE tasks SET sourceRecordingId = NULL WHERE sourceRecordingId = :recordingId")
    suspend fun clearSourceRecording(recordingId: Long)

    /** Removes rows for real, regardless of sync state (purge of confirmed remote deletes). */
    @Query("DELETE FROM tasks WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    /** Local rows and never-pushed remote rows; rows with a remote copy stay for the sync to delete. */
    @Query("DELETE FROM tasks WHERE id IN (:ids) AND (source = 'local' OR externalId IS NULL)")
    suspend fun hardDelete(ids: List<Long>)

    @Query("UPDATE tasks SET syncState = 2 WHERE id IN (:ids) AND source <> 'local' AND externalId IS NOT NULL")
    suspend fun markDeleted(ids: List<Long>)

    @Query("DELETE FROM tasks WHERE status = 'DONE' AND (source = 'local' OR externalId IS NULL)")
    suspend fun hardDeleteDone()

    @Query("UPDATE tasks SET syncState = 2 WHERE status = 'DONE' AND source <> 'local' AND externalId IS NOT NULL")
    suspend fun markDeletedDone()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSubtasks(entities: List<SubtaskEntity>)

    @Query("SELECT * FROM subtasks WHERE taskId = :taskId")
    suspend fun subtasksOf(taskId: Long): List<SubtaskEntity>

    @Query("DELETE FROM subtasks WHERE taskId = :taskId")
    suspend fun deleteSubtasksOf(taskId: Long)

    @Query("DELETE FROM subtasks WHERE id IN (:ids)")
    suspend fun deleteSubtasks(ids: List<Long>)

    @Query("UPDATE subtasks SET done = :done WHERE id = :id AND taskId IN (SELECT id FROM tasks WHERE syncState <> 2)")
    suspend fun setSubtaskDone(id: Long, done: Boolean)

    @Query(
        "UPDATE tasks SET updatedAt = :now, syncState = CASE WHEN source = 'local' THEN 0 ELSE 1 END " +
            "WHERE id = (SELECT taskId FROM subtasks WHERE id = :subtaskId) AND syncState <> 2",
    )
    suspend fun touchParentOfSubtask(subtaskId: Long, now: Long)

    /** Stores the remote identity; the state becomes CLEAN only if [clean]. A tombstone stays DELETED so its just-created remote copy is still deleted. */
    @Query(
        "UPDATE tasks SET externalId = :externalId, remoteUpdatedAt = :remoteUpdatedAt, " +
            "syncState = CASE WHEN syncState = 2 THEN 2 WHEN :clean THEN 0 ELSE 1 END WHERE id = :id",
    )
    suspend fun setPushed(id: Long, externalId: String, remoteUpdatedAt: Long, clean: Boolean)

    @Query("UPDATE subtasks SET externalId = :externalId WHERE id = :id")
    suspend fun setSubtaskExternalId(id: Long, externalId: String)

    /** Unknown ids are ignored; only a row with no remote copy moves. */
    @Query("UPDATE tasks SET source = :source, listId = :listId, syncState = :syncState WHERE id = :id AND externalId IS NULL")
    suspend fun moveTo(id: Long, source: String, listId: String?, syncState: TaskSyncState)

    @Query("SELECT COUNT(*) FROM tasks WHERE source <> 'local' AND syncState <> 0")
    fun observePendingCount(): Flow<Int>

    @Query("DELETE FROM tasks WHERE source = :source")
    suspend fun deleteBySource(source: String)

    @Query("DELETE FROM tasks WHERE source = :source AND syncState = 2")
    suspend fun deleteTombstones(source: String)

    @Query("UPDATE subtasks SET externalId = NULL WHERE taskId IN (SELECT id FROM tasks WHERE source = :source)")
    suspend fun clearSubtaskExternalIds(source: String)

    @Query(
        "UPDATE tasks SET source = 'local', externalId = NULL, remoteUpdatedAt = NULL, listId = NULL, syncState = 0 " +
            "WHERE source = :source",
    )
    suspend fun convertToLocal(source: String)

    @Query("DELETE FROM subtasks WHERE taskId IN (SELECT id FROM tasks WHERE source = :source AND listId = :listId)")
    suspend fun deleteSubtasksOfList(source: String, listId: String)

    @Query("DELETE FROM tasks WHERE source = :source AND listId = :listId")
    suspend fun deleteByList(source: String, listId: String)
}

/**
 * Makes the stored subtasks of [taskId] exactly [entities]: stored rows not listed (by id) are deleted,
 * entities with id 0 are inserted, listed ids are replaced.
 */
internal suspend fun TaskDao.writeSubtasks(taskId: Long, entities: List<SubtaskEntity>) {
    val kept = entities.mapTo(HashSet()) { it.id }
    val removed = subtasksOf(taskId).map { it.id }.filter { it !in kept }
    if (removed.isNotEmpty()) deleteSubtasks(removed)
    upsertSubtasks(entities)
}
