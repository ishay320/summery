package com.ishay.summery.data.repo

import androidx.room.withTransaction
import com.ishay.summery.data.db.AppDatabase
import com.ishay.summery.data.db.SearchIndexer
import com.ishay.summery.data.db.toDomain
import com.ishay.summery.data.db.toEntity
import com.ishay.summery.domain.Summary
import com.ishay.summery.domain.SummaryRepository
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
    private val recordings = db.recordingDao()

    override fun observe(recordingId: Long): Flow<Summary?> = dao.observe(recordingId).map { it?.toDomain() }

    override suspend fun get(recordingId: Long): Summary? = dao.get(recordingId)?.toDomain()

    override suspend fun save(summary: Summary) = db.withTransaction {
        // Recording may have been deleted while the LLM call was in flight.
        if (!recordings.exists(summary.recordingId)) return@withTransaction
        dao.upsert(summary.toEntity())
        indexer.reindex(summary.recordingId)
    }

    override suspend fun clear(recordingId: Long) = db.withTransaction {
        dao.delete(recordingId)
        indexer.reindex(recordingId)
    }
}
