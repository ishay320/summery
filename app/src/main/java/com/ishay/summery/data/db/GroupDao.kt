package com.ishay.summery.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.ishay.summery.domain.StageStatus
import kotlinx.coroutines.flow.Flow

/** Group id -> number of parts. */
data class GroupPartCountRow(
    val groupId: Long,
    val partCount: Int,
)

@Dao
interface GroupDao {
    @Insert
    suspend fun insertPart(entity: GroupPartEntity)

    /** Parts of a group in playback order. */
    @Query(
        "SELECT r.* FROM recordings r INNER JOIN group_parts g ON g.recordingId = r.id " +
            "WHERE g.groupId = :groupId ORDER BY g.position",
    )
    fun observeParts(groupId: Long): Flow<List<RecordingEntity>>

    @Query(
        "SELECT r.* FROM recordings r INNER JOIN group_parts g ON g.recordingId = r.id " +
            "WHERE g.groupId = :groupId ORDER BY g.position",
    )
    suspend fun parts(groupId: Long): List<RecordingEntity>

    @Query("SELECT groupId, COUNT(*) AS partCount FROM group_parts GROUP BY groupId")
    fun observePartCounts(): Flow<List<GroupPartCountRow>>

    @Query("SELECT recordingId FROM group_parts WHERE groupId = :groupId ORDER BY position")
    suspend fun partIds(groupId: Long): List<Long>

    @Query("SELECT COUNT(*) FROM group_parts WHERE groupId = :groupId")
    suspend fun countParts(groupId: Long): Int

    /** Groups that currently contain any of [recordingIds]. */
    @Query("SELECT DISTINCT groupId FROM group_parts WHERE recordingId IN (:recordingIds)")
    suspend fun groupIdsOf(recordingIds: List<Long>): List<Long>

    @Query("DELETE FROM group_parts WHERE recordingId IN (:recordingIds)")
    suspend fun deleteMemberships(recordingIds: List<Long>)

    @Query("DELETE FROM group_parts WHERE groupId = :groupId AND recordingId = :partId")
    suspend fun deleteMembership(groupId: Long, partId: Long)

    /** Copies the visible (non-suppressed) tag assignments of [recordingIds] onto the group. */
    @Query(
        "INSERT OR IGNORE INTO recording_tags (recordingId, tagId, source, suppressed) " +
            "SELECT :groupId, tagId, source, 0 FROM recording_tags WHERE recordingId IN (:recordingIds) AND suppressed = 0",
    )
    suspend fun copyPartTags(groupId: Long, recordingIds: List<Long>)

    @Query(
        "UPDATE recordings SET durationMs = :durationMs, transcriptStatus = :transcriptStatus, speakersStatus = :speakersStatus " +
            "WHERE id = :id",
    )
    suspend fun setGroupStatus(id: Long, durationMs: Long, transcriptStatus: StageStatus, speakersStatus: StageStatus)
}
