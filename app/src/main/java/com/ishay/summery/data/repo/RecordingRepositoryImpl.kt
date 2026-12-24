package com.ishay.summery.data.repo

import androidx.room.withTransaction
import com.ishay.summery.data.db.AppDatabase
import com.ishay.summery.data.db.SearchIndexer
import com.ishay.summery.data.db.toDomain
import com.ishay.summery.data.db.toEntity
import com.ishay.summery.domain.GroupRepository
import com.ishay.summery.domain.Recording
import com.ishay.summery.domain.RecordingRepository
import com.ishay.summery.domain.StageStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

@Singleton
class RecordingRepositoryImpl @Inject constructor(
    private val db: AppDatabase,
    private val indexer: SearchIndexer,
    /** Lazy: GroupRepositoryImpl depends on this repository. */
    private val groups: Provider<GroupRepository>,
) : RecordingRepository {
    private val dao = db.recordingDao()
    private val taskDao = db.taskDao()

    override fun observeAll(): Flow<List<Recording>> = dao.observeAll().map { list -> list.map { it.toDomain() } }

    override fun observeLibrary(): Flow<List<Recording>> = dao.observeLibrary().map { list -> list.map { it.toDomain() } }

    override fun observe(id: Long): Flow<Recording?> = dao.observe(id).map { it?.toDomain() }

    override suspend fun get(id: Long): Recording? = dao.get(id)?.toDomain()

    override suspend fun insert(recording: Recording): Long = db.withTransaction {
        val id = dao.insert(recording.toEntity())
        indexer.reindex(id)
        id
    }

    override suspend fun update(recording: Recording) = db.withTransaction {
        dao.update(recording.toEntity())
        indexer.reindex(recording.id)
    }

    override suspend fun setTranscriptStatus(id: Long, status: StageStatus, progress: Float, error: String?) =
        db.withTransaction {
            dao.setTranscriptStatus(id, status, progress, error)
            // Transcript is indexed once complete; appendSegments never touches the index.
            if (status == StageStatus.DONE) indexer.reindex(id)
        }

    override suspend fun setSummaryStatus(id: Long, status: StageStatus, error: String?) =
        dao.setSummaryStatus(id, status, error)

    override suspend fun setSpeakersStatus(id: Long, status: StageStatus, error: String?) =
        dao.setSpeakersStatus(id, status, error)
    override suspend fun setNumSpeakers(id: Long, numSpeakers: Int) = dao.setNumSpeakers(id, numSpeakers)

    override suspend fun setSubtitle(id: Long, subtitle: String?) = db.withTransaction {
        dao.setSubtitle(id, subtitle?.trim()?.takeIf { it.isNotEmpty() })
        indexer.reindex(id)
    }

    override suspend fun rename(id: Long, title: String) = db.withTransaction {
        dao.rename(id, title)
        indexer.reindex(id)
    }

    override suspend fun delete(id: Long) {
        val audioPath = dao.get(id)?.audioPath
        val owners = db.groupDao().groupIdsOf(listOf(id))
        db.withTransaction {
            dao.deleteFts(id)
            dao.delete(id)
            taskDao.clearSourceRecording(id)
        }
        // The part's membership went with the row (cascade); a group left with fewer than 2 parts is dissolved, else refreshed.
        owners.forEach { groups.get().removePart(it, id) }
        if (audioPath != null) {
            withContext(Dispatchers.IO) { File(audioPath).delete() }
        }
    }

    override fun search(query: String): Flow<List<Recording>> {
        if (query.isBlank()) return observeLibrary()
        val match = SearchIndexer.buildMatch(query) ?: return flowOf(emptyList())
        return dao.search(match).map { list -> list.map { it.toDomain() } }
    }
}
