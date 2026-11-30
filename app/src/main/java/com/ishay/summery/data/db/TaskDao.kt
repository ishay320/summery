package com.ishay.summery.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.ishay.summery.domain.TaskStatus
import kotlinx.coroutines.flow.Flow

@Dao
interface TaskDao {
    @Transaction
    @Query(
        "SELECT * FROM tasks ORDER BY CASE status WHEN 'OPEN' THEN 0 ELSE 1 END, " +
            "completedAt DESC, createdAt ASC, id ASC",
    )
    fun observeAll(): Flow<List<TaskWithSubtasks>>

    @Transaction
    @Query("SELECT * FROM tasks WHERE id = :id")
    suspend fun get(id: Long): TaskWithSubtasks?

    @Transaction
    @Query("SELECT * FROM tasks WHERE status = 'OPEN' ORDER BY createdAt ASC, id ASC")
    suspend fun getOpen(): List<TaskWithSubtasks>

    @Insert
    suspend fun insert(entity: TaskEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<TaskEntity>)

    /** Returns the number of rows updated (0 when the task does not exist). */
    @Update
    suspend fun update(entity: TaskEntity): Int

    @Query(
        "UPDATE tasks SET status = :status, completedAt = :completedAt, updatedAt = :now " +
            "WHERE id IN (:ids) AND status <> :status",
    )
    suspend fun setStatus(ids: List<Long>, status: TaskStatus, completedAt: Long?, now: Long)

    @Query("UPDATE tasks SET sourceRecordingId = NULL WHERE sourceRecordingId = :recordingId")
    suspend fun clearSourceRecording(recordingId: Long)

    @Query("DELETE FROM tasks WHERE id IN (:ids)")
    suspend fun delete(ids: List<Long>)

    @Query("DELETE FROM tasks WHERE status = 'DONE'")
    suspend fun deleteDone()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSubtasks(entities: List<SubtaskEntity>)

    @Query("SELECT id FROM subtasks WHERE taskId = :taskId")
    suspend fun subtaskIds(taskId: Long): List<Long>

    @Query("DELETE FROM subtasks WHERE taskId = :taskId")
    suspend fun deleteSubtasksOf(taskId: Long)

    @Query("DELETE FROM subtasks WHERE id IN (:ids)")
    suspend fun deleteSubtasks(ids: List<Long>)

    @Query("UPDATE subtasks SET done = :done WHERE id = :id")
    suspend fun setSubtaskDone(id: Long, done: Boolean)

    @Query("UPDATE tasks SET updatedAt = :now WHERE id = (SELECT taskId FROM subtasks WHERE id = :subtaskId)")
    suspend fun touchParentOfSubtask(subtaskId: Long, now: Long)
}
