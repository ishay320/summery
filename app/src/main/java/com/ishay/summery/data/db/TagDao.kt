package com.ishay.summery.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** A visible assignment joined with its tag. */
data class RecordingTagRow(
    val recordingId: Long,
    val tagId: Long,
    val name: String,
    val color: Int,
    val description: String,
)

/** Visible (not suppressed) assignments with their tag; callers append the WHERE/ORDER BY tail. */
private const val VISIBLE_TAGS =
    "SELECT rt.recordingId AS recordingId, t.id AS tagId, t.name AS name, t.color AS color, t.description AS description " +
        "FROM recording_tags rt INNER JOIN tags t ON t.id = rt.tagId WHERE rt.suppressed = 0"

@Dao
interface TagDao {
    @Query("SELECT * FROM tags ORDER BY LOWER(name)")
    fun observeAll(): Flow<List<TagEntity>>

    @Query("SELECT * FROM tags ORDER BY LOWER(name)")
    suspend fun listAll(): List<TagEntity>

    @Query("SELECT * FROM tags WHERE LOWER(name) = LOWER(:name) LIMIT 1")
    suspend fun findByName(name: String): TagEntity?

    @Query("SELECT * FROM tags WHERE id = :id")
    suspend fun get(id: Long): TagEntity?

    @Insert
    suspend fun insert(entity: TagEntity): Long

    @Update
    suspend fun update(entity: TagEntity)

    @Query("DELETE FROM tags WHERE id = :id")
    suspend fun delete(id: Long)

    @Query(VISIBLE_TAGS + " ORDER BY LOWER(t.name)")
    fun observeAssignments(): Flow<List<RecordingTagRow>>

    @Query(VISIBLE_TAGS + " AND rt.recordingId = :recordingId ORDER BY LOWER(t.name)")
    fun observeForRecording(recordingId: Long): Flow<List<RecordingTagRow>>

    @Query(VISIBLE_TAGS + " AND rt.recordingId = :recordingId ORDER BY LOWER(t.name)")
    suspend fun listForRecording(recordingId: Long): List<RecordingTagRow>

    @Query("SELECT * FROM recording_tags WHERE recordingId = :recordingId AND tagId = :tagId")
    suspend fun assignment(recordingId: Long, tagId: Long): RecordingTagEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: RecordingTagEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(entity: RecordingTagEntity): Long

    @Query("DELETE FROM recording_tags WHERE recordingId = :recordingId AND tagId = :tagId")
    suspend fun deleteAssignment(recordingId: Long, tagId: Long)

    @Query("DELETE FROM recording_tags WHERE recordingId = :recordingId AND source = 'LLM' AND suppressed = 0")
    suspend fun deleteLlm(recordingId: Long)

    @Query("SELECT recordingId FROM recording_tags WHERE tagId = :tagId AND suppressed = 0")
    suspend fun recordingIdsWithTag(tagId: Long): List<Long>

    @Query(
        "SELECT t.name FROM recording_tags rt INNER JOIN tags t ON t.id = rt.tagId " +
            "WHERE rt.recordingId = :recordingId AND rt.suppressed = 0 ORDER BY LOWER(t.name)",
    )
    suspend fun tagNamesOf(recordingId: Long): List<String>
}
