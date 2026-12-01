package com.ishay.summery.data.db

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation
import com.ishay.summery.domain.TaskStatus
import com.ishay.summery.domain.TaskSyncState

/**
 * [syncState] is stored as INTEGER (0 CLEAN, 1 DIRTY, 2 DELETED, see Converters); TaskDao SQL uses the same literals.
 */
@Entity(
    tableName = "tasks",
    indices = [Index(value = ["source"], name = "index_tasks_source")],
)
data class TaskEntity(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val title: String,
    val notes: String?,
    val status: TaskStatus,
    val createdAt: Long,
    val updatedAt: Long,
    val completedAt: Long?,
    val dueAt: Long?,
    val externalId: String?,
    /** No FK: set to null when the recording is deleted. */
    val sourceRecordingId: Long?,
    /** TaskSources id: "local" or a connected remote source. */
    @ColumnInfo(defaultValue = "'local'") val source: String,
    /** Remote list the task lives in; null for LOCAL tasks. */
    val listId: String?,
    @ColumnInfo(defaultValue = "0") val syncState: TaskSyncState,
    /** Remote `updated` timestamp seen at the last sync; null = never synced. */
    val remoteUpdatedAt: Long?,
)

@Entity(
    tableName = "subtasks",
    foreignKeys = [
        ForeignKey(
            entity = TaskEntity::class,
            parentColumns = ["id"],
            childColumns = ["taskId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("taskId")],
)
data class SubtaskEntity(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val taskId: Long,
    val title: String,
    val done: Boolean,
    val position: Int,
    val externalId: String?,
)

data class TaskWithSubtasks(
    @Embedded val task: TaskEntity,
    @Relation(parentColumn = "id", entityColumn = "taskId")
    val subtasks: List<SubtaskEntity>,
)
