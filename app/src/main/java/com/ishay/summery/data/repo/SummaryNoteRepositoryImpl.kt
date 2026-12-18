package com.ishay.summery.data.repo

import com.ishay.summery.data.db.AppDatabase
import com.ishay.summery.data.db.SummaryNoteEntity
import com.ishay.summery.data.db.toDomain
import com.ishay.summery.domain.SummaryNote
import com.ishay.summery.domain.SummaryNoteRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SummaryNoteRepositoryImpl @Inject constructor(
    db: AppDatabase,
) : SummaryNoteRepository {
    private val dao = db.summaryNoteDao()

    override fun observe(recordingId: Long): Flow<List<SummaryNote>> =
        dao.observe(recordingId).map { list -> list.map { it.toDomain() } }

    override suspend fun list(recordingId: Long): List<SummaryNote> = dao.list(recordingId).map { it.toDomain() }

    override suspend fun add(recordingId: Long, text: String, viaVoice: Boolean): Long {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return -1
        return dao.insert(
            SummaryNoteEntity(
                id = 0,
                recordingId = recordingId,
                text = trimmed,
                createdAt = System.currentTimeMillis(),
                viaVoice = viaVoice,
            ),
        )
    }

    override suspend fun delete(id: Long) = dao.delete(id)
}
