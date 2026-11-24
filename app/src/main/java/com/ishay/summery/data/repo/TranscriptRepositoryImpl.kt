package com.ishay.summery.data.repo

import androidx.room.withTransaction
import com.ishay.summery.data.db.AppDatabase
import com.ishay.summery.data.db.SearchIndexer
import com.ishay.summery.data.db.TranscriptEntity
import com.ishay.summery.data.db.toDomain
import com.ishay.summery.data.db.toEntity
import com.ishay.summery.domain.Segment
import com.ishay.summery.domain.Transcript
import com.ishay.summery.domain.TranscriptRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TranscriptRepositoryImpl @Inject constructor(
    private val db: AppDatabase,
    private val indexer: SearchIndexer,
) : TranscriptRepository {
    private val dao = db.transcriptDao()
    private val recordings = db.recordingDao()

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
        if (segments.isNotEmpty()) dao.upsertSegments(segments.map { it.toEntity(recordingId) })
    }

    override suspend fun clear(recordingId: Long) = db.withTransaction {
        dao.deleteSegments(recordingId)
        dao.deleteTranscript(recordingId)
        indexer.reindex(recordingId)
    }

    override suspend fun updateSegmentText(recordingId: Long, startMs: Long, text: String) = db.withTransaction {
        dao.updateSegmentText(recordingId, startMs, text)
        indexer.reindex(recordingId)
    }
}
