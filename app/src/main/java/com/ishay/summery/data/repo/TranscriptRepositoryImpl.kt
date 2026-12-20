package com.ishay.summery.data.repo

import androidx.room.withTransaction
import com.ishay.summery.data.db.AppDatabase
import com.ishay.summery.data.db.SearchIndexer
import com.ishay.summery.data.db.SegmentSpeakerRow
import com.ishay.summery.data.db.SpeakerNameEntity
import com.ishay.summery.data.db.TranscriptEntity
import com.ishay.summery.data.db.toDomain
import com.ishay.summery.data.db.toEntity
import com.ishay.summery.data.db.wordStartsColumn
import com.ishay.summery.domain.Segment
import com.ishay.summery.domain.Transcript
import com.ishay.summery.domain.TranscriptRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TranscriptRepositoryImpl @Inject constructor(
    private val db: AppDatabase,
    private val indexer: SearchIndexer,
) : TranscriptRepository {
    private val dao = db.transcriptDao()
    private val recordings = db.recordingDao()
    private val speakers = db.speakerDao()

    override fun observe(recordingId: Long): Flow<Transcript?> =
        combine(dao.observeTranscript(recordingId), dao.observeSegments(recordingId)) { t, segs ->
            t?.let { Transcript(recordingId, it.modelId, it.language, segs.map { s -> s.toDomain() }) }
        }

    override suspend fun get(recordingId: Long): Transcript? = db.withTransaction {
        dao.getTranscript(recordingId)?.let {
            Transcript(recordingId, it.modelId, it.language, dao.getSegments(recordingId).map { s -> s.toDomain() })
        }
    }

    override suspend fun appendSegments(
        recordingId: Long,
        modelId: String,
        language: String,
        segments: List<Segment>,
    ) = db.withTransaction {
        // Recording may have been deleted while transcription was running.
        if (!recordings.exists(recordingId)) return@withTransaction
        dao.upsertTranscript(TranscriptEntity(recordingId, modelId, language))
        // Update-then-insert (not REPLACE) so an existing speaker survives re-checkpointing.
        for (s in segments) {
            if (dao.updateSegment(recordingId, s.startMs, s.endMs, s.text, s.speaker, s.wordStartsColumn()) == 0) {
                dao.insertSegment(s.toEntity(recordingId))
            }
        }
    }

    override suspend fun clear(recordingId: Long) = db.withTransaction {
        dao.deleteSegments(recordingId)
        dao.deleteSpeakerNames(recordingId)
        dao.deleteTranscript(recordingId)
        // The links describe the speakers that were just deleted.
        speakers.deleteLinksOf(recordingId)
        indexer.reindex(recordingId)
    }

    override suspend fun updateSegmentText(recordingId: Long, startMs: Long, text: String) = db.withTransaction {
        dao.updateSegmentText(recordingId, startMs, text)
        indexer.reindex(recordingId)
    }

    override suspend fun setSpeakers(recordingId: Long, speakerByStartMs: Map<Long, Int>) = db.withTransaction {
        dao.clearSegmentSpeakers(recordingId)
        for ((startMs, speaker) in speakerByStartMs) dao.setSegmentSpeaker(recordingId, startMs, speaker)
    }

    override suspend fun setSegmentSpeaker(recordingId: Long, startMs: Long, speaker: Int) = db.withTransaction {
        dao.setSegmentSpeaker(recordingId, startMs, speaker)
    }

    override suspend fun replaceSegments(recordingId: Long, segments: List<Segment>) = db.withTransaction {
        // Recording may have been deleted while the cut was running.
        if (!recordings.exists(recordingId)) return@withTransaction
        dao.deleteSegments(recordingId)
        for (s in segments) dao.insertSegment(s.toEntity(recordingId))
        indexer.reindex(recordingId)
    }

    override suspend fun mergeSpeakers(recordingId: Long, from: Int, into: Int) = db.withTransaction {
        val result = SpeakerCompaction.merge(speakerPairs(recordingId), namesOf(recordingId), from, into)
        // The merged speaker's link would describe a voice that now belongs to [into]; [into] keeps its own.
        if (from != into) speakers.deleteLink(recordingId, from)
        apply(recordingId, result)
    }

    override suspend fun compactSpeakers(recordingId: Long) = db.withTransaction {
        apply(recordingId, SpeakerCompaction.compact(speakerPairs(recordingId), namesOf(recordingId)))
    }

    private suspend fun speakerPairs(recordingId: Long): List<Pair<Long, Int?>> =
        dao.segmentSpeakers(recordingId).map { it.startMs to it.speaker }

    private suspend fun namesOf(recordingId: Long): Map<Int, String> =
        dao.getSpeakerNames(recordingId).associate { it.speaker to it.name }

    private suspend fun apply(recordingId: Long, result: SpeakerCompaction.Result) {
        val rows: List<SegmentSpeakerRow> = dao.segmentSpeakers(recordingId)
        for (row in rows) {
            if (row.speaker == null) continue
            val target = result.speakerByStartMs[row.startMs] ?: continue
            if (target != row.speaker) dao.setSegmentSpeaker(recordingId, row.startMs, target)
        }
        dao.deleteSpeakerNames(recordingId)
        for ((speaker, name) in result.names) dao.upsertSpeakerName(SpeakerNameEntity(recordingId, speaker, name))
        relinkSpeakers(recordingId, rows, result)
        indexer.reindex(recordingId)
    }

    /** Links follow their speakers to the new indices; links of speakers left without segments are dropped. */
    private suspend fun relinkSpeakers(recordingId: Long, rows: List<SegmentSpeakerRow>, result: SpeakerCompaction.Result) {
        val newIndex = HashMap<Int, Int>()
        for (row in rows) {
            val speaker = row.speaker ?: continue
            result.speakerByStartMs[row.startMs]?.let { newIndex[speaker] = it }
        }
        val links = speakers.linksOf(recordingId)
        speakers.deleteLinksOf(recordingId)
        for (link in links) {
            val speaker = newIndex[link.speaker] ?: continue
            speakers.insertLink(link.copy(speaker = speaker))
        }
    }

    /** Drops custom names only: the speaker links stay, because the diarizer re-links them right after. */
    override suspend fun clearSpeakers(recordingId: Long) = db.withTransaction {
        dao.clearSegmentSpeakers(recordingId)
        dao.deleteSpeakerNames(recordingId)
        indexer.reindex(recordingId)
    }

    override fun observeSpeakerNames(recordingId: Long): Flow<Map<Int, String>> =
        dao.observeSpeakerNames(recordingId).map { rows -> rows.associate { it.speaker to it.name } }

    override suspend fun getSpeakerNames(recordingId: Long): Map<Int, String> =
        dao.getSpeakerNames(recordingId).associate { it.speaker to it.name }

    override suspend fun renameSpeaker(recordingId: Long, speaker: Int, name: String) = db.withTransaction {
        if (!recordings.exists(recordingId)) return@withTransaction
        setSpeakerName(recordingId, speaker, name.trim())
        indexer.reindex(recordingId)
    }

    private suspend fun setSpeakerName(recordingId: Long, speaker: Int, trimmed: String) {
        if (trimmed.isEmpty()) {
            dao.deleteSpeakerName(recordingId, speaker)
        } else {
            dao.upsertSpeakerName(SpeakerNameEntity(recordingId, speaker, trimmed))
        }
    }
}
