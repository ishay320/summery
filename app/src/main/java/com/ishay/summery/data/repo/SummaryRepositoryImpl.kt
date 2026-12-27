package com.ishay.summery.data.repo

import androidx.room.withTransaction
import com.ishay.summery.data.db.AppDatabase
import com.ishay.summery.data.db.SearchIndexer
import com.ishay.summery.data.db.toDomain
import com.ishay.summery.data.db.toEntity
import com.ishay.summery.data.db.toSummaryEntity
import com.ishay.summery.data.db.toVersionEntity
import com.ishay.summery.domain.Summary
import com.ishay.summery.domain.SummaryRepository
import com.ishay.summery.domain.SummaryStamp
import com.ishay.summery.domain.SummaryVersion
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SummaryRepositoryImpl @Inject constructor(
    private val db: AppDatabase,
    private val indexer: SearchIndexer,
) : SummaryRepository {
    private val dao = db.summaryDao()
    private val versions = db.summaryVersionDao()
    private val recordings = db.recordingDao()

    override fun observe(recordingId: Long): Flow<Summary?> = dao.observe(recordingId).map { it?.toDomain() }

    override fun observeStamps(): Flow<List<SummaryStamp>> = dao.observeStamps()

    override suspend fun get(recordingId: Long): Summary? = dao.get(recordingId)?.toDomain()

    override fun observeVersions(recordingId: Long): Flow<List<SummaryVersion>> =
        versions.observe(recordingId).map { list -> list.map { it.toDomain() } }

    override suspend fun save(summary: Summary, notesCount: Int) = db.withTransaction {
        // Recording may have been deleted while the LLM call was in flight.
        if (!recordings.exists(summary.recordingId)) return@withTransaction
        dao.upsert(summary.toEntity())
        versions.insert(summary.toVersionEntity(notesCount))
        indexer.reindex(summary.recordingId)
    }

    override suspend fun restoreVersion(versionId: Long) = db.withTransaction {
        val version = versions.get(versionId) ?: return@withTransaction
        dao.upsert(version.toSummaryEntity())
        indexer.reindex(version.recordingId)
    }

    override suspend fun clear(recordingId: Long) = db.withTransaction {
        dao.delete(recordingId)
        indexer.reindex(recordingId)
    }
}
