package com.ishay.summery.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.ishay.summery.domain.StageStatus
import com.ishay.summery.domain.SummaryStamp
import kotlinx.coroutines.flow.Flow

@Dao
interface RecordingDao {
    @Query("SELECT * FROM recordings ORDER BY createdAt DESC, id DESC")
    fun observeAll(): Flow<List<RecordingEntity>>

    @Query("SELECT * FROM recordings WHERE id NOT IN (SELECT recordingId FROM group_parts) ORDER BY createdAt DESC, id DESC")
    fun observeLibrary(): Flow<List<RecordingEntity>>

    @Query("SELECT * FROM recordings WHERE id = :id")
    fun observe(id: Long): Flow<RecordingEntity?>

    @Query("SELECT * FROM recordings WHERE id = :id")
    suspend fun get(id: Long): RecordingEntity?

    @Insert
    suspend fun insert(entity: RecordingEntity): Long

    @Update
    suspend fun update(entity: RecordingEntity)

    @Query(
        "UPDATE recordings SET transcriptStatus = :status, transcriptProgress = :progress, error = :error WHERE id = :id",
    )
    suspend fun setTranscriptStatus(id: Long, status: StageStatus, progress: Float, error: String?)

    @Query("UPDATE recordings SET summaryStatus = :status, error = :error WHERE id = :id")
    suspend fun setSummaryStatus(id: Long, status: StageStatus, error: String?)

    @Query("UPDATE recordings SET speakersStatus = :status, error = :error WHERE id = :id")
    suspend fun setSpeakersStatus(id: Long, status: StageStatus, error: String?)
    @Query("UPDATE recordings SET numSpeakers = :numSpeakers WHERE id = :id")
    suspend fun setNumSpeakers(id: Long, numSpeakers: Int)

    @Query("UPDATE recordings SET title = :title WHERE id = :id")
    suspend fun rename(id: Long, title: String)

    @Query("DELETE FROM recordings WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT title FROM recordings WHERE id = :id")
    suspend fun titleOf(id: Long): String?

    @Query("SELECT subtitle FROM recordings WHERE id = :id")
    suspend fun subtitleOf(id: Long): String?

    @Query("UPDATE recordings SET subtitle = :subtitle WHERE id = :id")
    suspend fun setSubtitle(id: Long, subtitle: String?)

    @Query("SELECT EXISTS(SELECT 1 FROM recordings WHERE id = :id)")
    suspend fun exists(id: Long): Boolean

    @Query(
        "SELECT * FROM recordings WHERE id IN " +
            "(SELECT rowid FROM recordings_fts WHERE recordings_fts MATCH :match) " +
            "AND id NOT IN (SELECT recordingId FROM group_parts) " +
            "ORDER BY createdAt DESC, id DESC",
    )
    fun search(match: String): Flow<List<RecordingEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFts(entity: RecordingFtsEntity)

    @Query("DELETE FROM recordings_fts WHERE rowid = :id")
    suspend fun deleteFts(id: Long)
}

@Dao
interface TranscriptDao {
    @Query("SELECT * FROM transcripts WHERE recordingId = :id")
    fun observeTranscript(id: Long): Flow<TranscriptEntity?>

    @Query("SELECT * FROM transcripts WHERE recordingId = :id")
    suspend fun getTranscript(id: Long): TranscriptEntity?

    @Query("SELECT * FROM segments WHERE recordingId = :id ORDER BY startMs")
    fun observeSegments(id: Long): Flow<List<SegmentEntity>>

    @Query("SELECT * FROM segments WHERE recordingId = :id ORDER BY startMs")
    suspend fun getSegments(id: Long): List<SegmentEntity>

    @Query("SELECT text FROM segments WHERE recordingId = :id ORDER BY startMs")
    suspend fun segmentTexts(id: Long): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTranscript(entity: TranscriptEntity)

    /** Insert-if-absent; pair with [updateSegment] so an existing speaker survives (no REPLACE). */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSegment(entity: SegmentEntity): Long

    /** Returns rows changed. A null [speaker] keeps the stored one. */
    @Query(
        "UPDATE segments SET endMs = :endMs, text = :text, speaker = COALESCE(:speaker, speaker), wordStarts = :wordStarts " +
            "WHERE recordingId = :id AND startMs = :startMs",
    )
    suspend fun updateSegment(id: Long, startMs: Long, endMs: Long, text: String, speaker: Int?, wordStarts: String?): Int

    @Query("UPDATE segments SET speaker = :speaker WHERE recordingId = :id AND startMs = :startMs")
    suspend fun setSegmentSpeaker(id: Long, startMs: Long, speaker: Int)

    @Query("SELECT startMs, speaker FROM segments WHERE recordingId = :id ORDER BY startMs")
    suspend fun segmentSpeakers(id: Long): List<SegmentSpeakerRow>

    @Query("UPDATE segments SET speaker = NULL WHERE recordingId = :id")
    suspend fun clearSegmentSpeakers(id: Long)

    @Query("SELECT * FROM speaker_names WHERE recordingId = :id")
    fun observeSpeakerNames(id: Long): Flow<List<SpeakerNameEntity>>

    @Query("SELECT * FROM speaker_names WHERE recordingId = :id")
    suspend fun getSpeakerNames(id: Long): List<SpeakerNameEntity>

    @Query("SELECT name FROM speaker_names WHERE recordingId = :id ORDER BY speaker")
    suspend fun speakerNameTexts(id: Long): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSpeakerName(entity: SpeakerNameEntity)

    @Query("DELETE FROM speaker_names WHERE recordingId = :id AND speaker = :speaker")
    suspend fun deleteSpeakerName(id: Long, speaker: Int)

    @Query("DELETE FROM speaker_names WHERE recordingId = :id AND speaker = :speaker AND name = :name")
    suspend fun deleteSpeakerNameIfNamed(id: Long, speaker: Int, name: String)

    @Query("DELETE FROM speaker_names WHERE recordingId = :id")
    suspend fun deleteSpeakerNames(id: Long)

    /** Edited text no longer matches the word offsets, so they are dropped. */
    @Query("UPDATE segments SET text = :text, wordStarts = NULL WHERE recordingId = :id AND startMs = :startMs")
    suspend fun updateSegmentText(id: Long, startMs: Long, text: String)

    @Query("DELETE FROM segments WHERE recordingId = :id")
    suspend fun deleteSegments(id: Long)

    @Query("DELETE FROM transcripts WHERE recordingId = :id")
    suspend fun deleteTranscript(id: Long)
}

/** Saved people with stats. [seconds] = gallery speech seconds (what built the profile); [voices] = gallery size; [recordings] = distinct linked recordings. */
private const val PERSON_STATS =
    "SELECT p.id AS id, p.name AS name, " +
        "COALESCE((SELECT SUM(v.seconds) FROM speaker_voices v WHERE v.personId = p.id), 0.0) AS seconds, " +
        "(SELECT COUNT(DISTINCT l.recordingId) FROM speaker_links l WHERE l.personId = p.id) AS recordings, " +
        "(SELECT COUNT(*) FROM speaker_voices v WHERE v.personId = p.id) AS voices " +
        "FROM speaker_people p"

@Dao
interface SpeakerDao {
    @Insert
    suspend fun insertPerson(entity: SpeakerPersonEntity): Long

    @Insert
    suspend fun insertVoice(entity: SpeakerVoiceEntity)

    @Insert
    suspend fun insertLink(entity: SpeakerLinkEntity)

    @Query("SELECT * FROM speaker_people ORDER BY id")
    suspend fun people(): List<SpeakerPersonEntity>

    @Query("SELECT * FROM speaker_people WHERE id = :id")
    suspend fun person(id: Long): SpeakerPersonEntity?

    @Query("SELECT * FROM speaker_people WHERE name = :name COLLATE NOCASE ORDER BY id LIMIT 1")
    suspend fun personNamed(name: String): SpeakerPersonEntity?

    @Query("UPDATE speaker_people SET name = :name WHERE id = :personId")
    suspend fun setPersonName(personId: Long, name: String)

    @Query("DELETE FROM speaker_people WHERE id = :personId")
    suspend fun deletePerson(personId: Long)

    @Query("$PERSON_STATS ORDER BY LOWER(p.name), p.id")
    fun observePeople(): Flow<List<SpeakerPersonRow>>

    @Query("$PERSON_STATS WHERE p.name = :name COLLATE NOCASE ORDER BY p.id LIMIT 1")
    suspend fun personRowNamed(name: String): SpeakerPersonRow?

    @Query("$PERSON_STATS WHERE p.id IN (:personIds)")
    suspend fun personRowsIn(personIds: List<Long>): List<SpeakerPersonRow>

    @Query("SELECT * FROM speaker_voices WHERE personId IN (:personIds) ORDER BY id")
    suspend fun voicesOfPeople(personIds: List<Long>): List<SpeakerVoiceEntity>

    /** Per saved person and recording: summed speech seconds, newest recording first. */
    @Query(
        "SELECT l.personId AS personId, l.recordingId AS recordingId, r.title AS title, r.createdAt AS createdAt, " +
            "SUM(l.seconds) AS seconds FROM speaker_links l INNER JOIN recordings r ON r.id = l.recordingId " +
            "WHERE l.personId IN (:personIds) GROUP BY l.personId, l.recordingId ORDER BY r.createdAt DESC, l.recordingId DESC",
    )
    suspend fun appearancesOfPeople(personIds: List<Long>): List<SpeakerAppearanceRow>

    @Query("SELECT * FROM speaker_voices ORDER BY id")
    suspend fun allVoices(): List<SpeakerVoiceEntity>

    @Query("SELECT * FROM speaker_voices WHERE personId = :personId ORDER BY id")
    suspend fun voicesOf(personId: Long): List<SpeakerVoiceEntity>

    @Query("SELECT * FROM speaker_voices WHERE sourceRecordingId = :recordingId ORDER BY id")
    suspend fun voicesFrom(recordingId: Long): List<SpeakerVoiceEntity>

    @Query("DELETE FROM speaker_voices WHERE personId = :personId")
    suspend fun deleteVoicesOf(personId: Long)

    @Query("SELECT * FROM speaker_voices WHERE id = :voiceId")
    suspend fun voice(voiceId: Long): SpeakerVoiceEntity?

    @Query("DELETE FROM speaker_voices WHERE id = :voiceId")
    suspend fun deleteVoice(voiceId: Long)

    @Query("SELECT id, title, createdAt, audioPath, durationMs FROM recordings WHERE id IN (:recordingIds)")
    suspend fun voiceRecordings(recordingIds: List<Long>): List<VoiceRecordingRow>

    @Query("SELECT * FROM segments WHERE recordingId = :recordingId AND speaker = :speaker ORDER BY endMs - startMs DESC, startMs LIMIT 1")
    suspend fun longestSegment(recordingId: Long, speaker: Int): SegmentEntity?

    @Query("SELECT * FROM segments WHERE recordingId = :recordingId ORDER BY startMs")
    suspend fun segmentsOf(recordingId: Long): List<SegmentEntity>

    @Query("SELECT * FROM segments WHERE recordingId = :recordingId ORDER BY startMs")
    fun observeSegmentsOf(recordingId: Long): Flow<List<SegmentEntity>>

    @Query("SELECT speaker FROM segments WHERE recordingId = :recordingId AND startMs <= :atMs AND endMs > :atMs LIMIT 1")
    suspend fun speakerAt(recordingId: Long, atMs: Long): Int?

    @Query("SELECT * FROM speaker_links WHERE recordingId = :recordingId")
    suspend fun linksOf(recordingId: Long): List<SpeakerLinkEntity>

    @Query("SELECT * FROM speaker_links WHERE recordingId = :recordingId AND speaker = :speaker")
    suspend fun linkOf(recordingId: Long, speaker: Int): SpeakerLinkEntity?

    @Query("SELECT * FROM speaker_links WHERE personId = :personId")
    suspend fun linksOfPerson(personId: Long): List<SpeakerLinkEntity>

    @Query("DELETE FROM speaker_links WHERE recordingId = :recordingId")
    suspend fun deleteLinksOf(recordingId: Long)

    @Query("DELETE FROM speaker_links WHERE recordingId = :recordingId AND speaker = :speaker")
    suspend fun deleteLink(recordingId: Long, speaker: Int)

    @Query("UPDATE speaker_links SET personId = :personId WHERE recordingId = :recordingId AND speaker = :speaker")
    suspend fun setLinkPerson(recordingId: Long, speaker: Int, personId: Long?)

    @Query("UPDATE speaker_links SET personId = :into WHERE personId = :from")
    suspend fun moveLinks(from: Long, into: Long)

    @Query("SELECT * FROM speaker_links")
    fun observeLinks(): Flow<List<SpeakerLinkEntity>>

    @Query("SELECT * FROM speaker_voices")
    fun observeVoices(): Flow<List<SpeakerVoiceEntity>>

    @Query("SELECT * FROM speaker_people")
    fun observePersonEntities(): Flow<List<SpeakerPersonEntity>>

    @Query("SELECT * FROM group_parts ORDER BY groupId, position")
    fun observeGroupParts(): Flow<List<GroupPartEntity>>
}

@Dao
interface SummaryDao {
    @Query("SELECT * FROM summaries WHERE recordingId = :id")
    fun observe(id: Long): Flow<SummaryEntity?>

    @Query("SELECT * FROM summaries WHERE recordingId = :id")
    suspend fun get(id: Long): SummaryEntity?

    @Query("SELECT markdown FROM summaries WHERE recordingId = :id")
    suspend fun markdownOf(id: Long): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: SummaryEntity)

    @Query("DELETE FROM summaries WHERE recordingId = :id")
    suspend fun delete(id: Long)

    @Query("SELECT recordingId, createdAt, LENGTH(markdown) AS chars FROM summaries")
    fun observeStamps(): Flow<List<SummaryStamp>>
}

@Dao
interface SummaryNoteDao {
    @Query("SELECT * FROM summary_notes WHERE recordingId = :recordingId ORDER BY createdAt, id")
    fun observe(recordingId: Long): Flow<List<SummaryNoteEntity>>

    @Query("SELECT * FROM summary_notes WHERE recordingId = :recordingId ORDER BY createdAt, id")
    suspend fun list(recordingId: Long): List<SummaryNoteEntity>

    @Insert
    suspend fun insert(entity: SummaryNoteEntity): Long

    @Query("DELETE FROM summary_notes WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface SummaryVersionDao {
    @Query("SELECT * FROM summary_versions WHERE recordingId = :recordingId ORDER BY createdAt DESC, id DESC")
    fun observe(recordingId: Long): Flow<List<SummaryVersionEntity>>

    @Query("SELECT * FROM summary_versions WHERE id = :id")
    suspend fun get(id: Long): SummaryVersionEntity?

    @Insert
    suspend fun insert(entity: SummaryVersionEntity): Long
}

@Dao
interface UsageDao {
    @Insert
    suspend fun insert(entity: UsageEntity): Long

    @Query(
        "SELECT COUNT(*) AS calls, " +
            "COALESCE(SUM(inputTokens), 0) AS inputTokens, " +
            "COALESCE(SUM(outputTokens), 0) AS outputTokens, " +
            "COALESCE(SUM(costUsd), 0.0) AS costUsd, " +
            "COALESCE(SUM(CASE WHEN costUsd IS NULL THEN 1 ELSE 0 END), 0) AS unpricedCalls " +
            "FROM usage",
    )
    fun observeTotals(): Flow<UsageTotalsRow>

    @Query(
        "SELECT COUNT(*) AS calls, " +
            "COALESCE(SUM(inputTokens), 0) AS inputTokens, " +
            "COALESCE(SUM(outputTokens), 0) AS outputTokens, " +
            "COALESCE(SUM(costUsd), 0.0) AS costUsd, " +
            "COALESCE(SUM(CASE WHEN costUsd IS NULL THEN 1 ELSE 0 END), 0) AS unpricedCalls " +
            "FROM usage WHERE recordingId = :recordingId",
    )
    fun observeTotalsForRecording(recordingId: Long): Flow<UsageTotalsRow>

    @Query("SELECT * FROM usage ORDER BY createdAt DESC, id DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<UsageEntity>>

    @Query("DELETE FROM usage")
    suspend fun clear()
}
