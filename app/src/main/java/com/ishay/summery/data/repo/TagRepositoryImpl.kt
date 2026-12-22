package com.ishay.summery.data.repo

import androidx.room.withTransaction
import com.ishay.summery.data.db.AppDatabase
import com.ishay.summery.data.db.RecordingTagEntity
import com.ishay.summery.data.db.RecordingTagRow
import com.ishay.summery.data.db.SearchIndexer
import com.ishay.summery.data.db.TagEntity
import com.ishay.summery.domain.Tag
import com.ishay.summery.domain.TagRepository
import com.ishay.summery.domain.TagSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TagRepositoryImpl @Inject constructor(
    private val db: AppDatabase,
    private val indexer: SearchIndexer,
) : TagRepository {
    private val dao = db.tagDao()

    override fun observeTags(): Flow<List<Tag>> = dao.observeAll().map { list -> list.map { it.toDomain() } }

    override suspend fun listTags(): List<Tag> = dao.listAll().map { it.toDomain() }

    override suspend fun create(name: String, color: Int, description: String): Long {
        val clean = name.trim()
        require(clean.isNotEmpty()) { "Tag name is blank" }
        return db.withTransaction {
            dao.findByName(clean)?.id
                ?: dao.insert(TagEntity(id = 0, name = clean, color = color, description = description))
        }
    }

    override suspend fun update(tag: Tag) {
        val clean = tag.name.trim()
        require(clean.isNotEmpty()) { "Tag name is blank" }
        db.withTransaction {
            val clash = dao.findByName(clean)
            require(clash == null || clash.id == tag.id) { "Tag name already used: $clean" }
            dao.update(TagEntity(id = tag.id, name = clean, color = tag.color, description = tag.description))
            dao.recordingIdsWithTag(tag.id).forEach { indexer.reindex(it) }
        }
    }

    override suspend fun delete(tagId: Long) {
        db.withTransaction {
            val affected = dao.recordingIdsWithTag(tagId)
            dao.delete(tagId)
            affected.forEach { indexer.reindex(it) }
        }
    }

    override fun observeAssignments(): Flow<Map<Long, List<Tag>>> =
        dao.observeAssignments().map { rows -> rows.groupBy({ it.recordingId }, { it.toTag() }) }

    override fun observeForRecording(recordingId: Long): Flow<List<Tag>> =
        dao.observeForRecording(recordingId).map { rows -> rows.map { it.toTag() } }

    override suspend fun tagsOf(recordingId: Long): List<Tag> = dao.listForRecording(recordingId).map { it.toTag() }

    override suspend fun addUserTag(recordingId: Long, tagId: Long) {
        db.withTransaction {
            dao.upsert(RecordingTagEntity(recordingId, tagId, TagSource.USER.name, suppressed = false))
            indexer.reindex(recordingId)
        }
    }

    override suspend fun addUserTagToMany(recordingIds: List<Long>, tagId: Long) {
        db.withTransaction { recordingIds.forEach { addUserTag(it, tagId) } }
    }

    override suspend fun removeTag(recordingId: Long, tagId: Long) {
        db.withTransaction {
            val row = dao.assignment(recordingId, tagId) ?: return@withTransaction
            if (TagSource.valueOf(row.source) == TagSource.USER) {
                dao.deleteAssignment(recordingId, tagId)
            } else {
                dao.upsert(row.copy(suppressed = true))
            }
            indexer.reindex(recordingId)
        }
    }

    override suspend fun addFolderTag(recordingId: Long, tagId: Long) {
        db.withTransaction {
            if (dao.assignment(recordingId, tagId) != null || dao.get(tagId) == null) return@withTransaction
            dao.insertIgnore(RecordingTagEntity(recordingId, tagId, TagSource.FOLDER.name, suppressed = false))
            indexer.reindex(recordingId)
        }
    }

    override suspend fun setLlmTags(recordingId: Long, tagIds: Set<Long>) {
        db.withTransaction {
            dao.deleteLlm(recordingId)
            for (tagId in tagIds) {
                if (dao.get(tagId) == null) continue
                dao.insertIgnore(RecordingTagEntity(recordingId, tagId, TagSource.LLM.name, suppressed = false))
            }
            indexer.reindex(recordingId)
        }
    }
}

private fun TagEntity.toDomain() = Tag(id = id, name = name, color = color, description = description)

private fun RecordingTagRow.toTag() = Tag(id = tagId, name = name, color = color, description = description)
