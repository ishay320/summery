package com.ishay.summery.data.repo

import androidx.room.withTransaction
import com.ishay.summery.data.db.AppDatabase
import com.ishay.summery.data.db.GroupPartEntity
import com.ishay.summery.data.db.SearchIndexer
import com.ishay.summery.data.db.SpeakerNameEntity
import com.ishay.summery.data.db.TranscriptEntity
import com.ishay.summery.data.db.toDomain
import com.ishay.summery.data.db.toEntity
import com.ishay.summery.data.db.toFloatArray
import com.ishay.summery.domain.GroupRepository
import com.ishay.summery.domain.Recording
import com.ishay.summery.domain.RecordingRepository
import com.ishay.summery.domain.RecordingSource
import com.ishay.summery.domain.StageStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class GroupRepositoryImpl @Inject constructor(
    private val db: AppDatabase,
    private val indexer: SearchIndexer,
    private val recordingRepository: RecordingRepository,
) : GroupRepository {
    private val groups = db.groupDao()
    private val recordings = db.recordingDao()
    private val tasks = db.taskDao()
    private val transcripts = db.transcriptDao()
    private val speakers = db.speakerDao()
    private val summaries = db.summaryDao()

    override fun observeParts(groupId: Long): Flow<List<Recording>> =
        groups.observeParts(groupId).map { rows -> rows.map { it.toDomain() } }

    override suspend fun parts(groupId: Long): List<Recording> =
        groups.parts(groupId).map { it.toDomain() }

    override fun observePartCounts(): Flow<Map<Long, Int>> =
        groups.observePartCounts().map { rows -> rows.associate { it.groupId to it.partCount } }

    override suspend fun merge(ids: List<Long>, title: String, presetId: String?): Long = db.withTransaction {
        val distinct = ids.distinct()
        val groupIds = distinct.filter { isGroup(it) }
        val members = distinct.flatMap { if (it in groupIds) groups.partIds(it) else listOf(it) }.distinct()
        require(members.size >= 2) { "A group needs at least 2 recordings" }
        val reuse = groupIds.singleOrNull()
        groupIds.filter { it != reuse }.forEach { deleteRow(it) }
        val parts = members.map { requireNotNull(recordings.get(it)) { "Recording $it not found" } }
        val oldGroups = groups.groupIdsOf(members).filter { it != reuse }
        groups.deleteMemberships(members)
        val durationMs = parts.sumOf { it.durationMs }
        val createdAt = parts.minOf { it.createdAt }
        val header = reuse?.let { recordings.get(it) }
        val groupId = if (header == null) {
            recordings.insert(
                Recording(
                    title = title,
                    audioPath = "",
                    source = RecordingSource.GROUP,
                    durationMs = durationMs,
                    createdAt = createdAt,
                    presetId = presetId,
                ).toEntity(),
            )
        } else {
            recordings.update(
                header.copy(
                    title = title,
                    audioPath = "",
                    durationMs = durationMs,
                    createdAt = createdAt,
                    presetId = presetId,
                ),
            )
            header.id
        }
        members.forEachIndexed { index, partId -> groups.insertPart(GroupPartEntity(groupId, partId, index)) }
        groups.copyPartTags(groupId, members)
        oldGroups.forEach { shrink(it) }
        refresh(groupId)
        groupId
    }

    override suspend fun refresh(groupId: Long): Boolean = db.withTransaction {
        if (!isGroup(groupId)) return@withTransaction false
        val partEntities = groups.parts(groupId)
        val loaded = partEntities.map { part ->
            val transcript = transcripts.getTranscript(part.id)
            val input = GroupTranscript.Part(
                durationMs = part.durationMs,
                segments = if (transcript == null) emptyList() else transcripts.getSegments(part.id).map { it.toDomain() },
                speakerNames = transcripts.getSpeakerNames(part.id).associate { it.speaker to it.name },
                voices = speakers.linksOf(part.id).associate { it.speaker to it.centroid.toFloatArray() },
            )
            input to transcript
        }
        val combined = GroupTranscript.combine(loaded.map { it.first })
        val newMeta = loaded.firstNotNullOfOrNull { it.second }?.let { TranscriptEntity(groupId, it.modelId, it.language) }
        val oldMeta = transcripts.getTranscript(groupId)
        val oldSegments = transcripts.getSegments(groupId).map { it.toDomain() }
        val oldNames = transcripts.getSpeakerNames(groupId).associate { it.speaker to it.name }
        val changed = newMeta != oldMeta || combined.segments != oldSegments || combined.speakerNames != oldNames
        if (changed) {
            transcripts.deleteSegments(groupId)
            transcripts.deleteSpeakerNames(groupId)
            transcripts.deleteTranscript(groupId)
            if (newMeta != null) {
                transcripts.upsertTranscript(newMeta)
                combined.segments.forEach { transcripts.insertSegment(it.toEntity(groupId)) }
                combined.speakerNames.forEach { (speaker, name) ->
                    transcripts.upsertSpeakerName(SpeakerNameEntity(groupId, speaker, name))
                }
            }
        }
        val stale = changed && summaries.get(groupId) != null
        val transcriptDone = partEntities.isNotEmpty() && partEntities.all { it.transcriptStatus == StageStatus.DONE }
        val speakersDone = partEntities.isNotEmpty() && partEntities.all { it.speakersStatus == StageStatus.DONE }
        groups.setGroupStatus(
            groupId,
            partEntities.sumOf { it.durationMs },
            if (transcriptDone) StageStatus.DONE else StageStatus.NONE,
            if (speakersDone) StageStatus.DONE else StageStatus.NONE,
        )
        indexer.reindex(groupId)
        stale
    }

    override suspend fun removePart(groupId: Long, partId: Long): Boolean = db.withTransaction {
        if (!isGroup(groupId)) return@withTransaction false
        groups.deleteMembership(groupId, partId)
        if (groups.countParts(groupId) < 2) {
            deleteRow(groupId)
            false
        } else {
            refresh(groupId)
            true
        }
    }

    override suspend fun deleteWithParts(groupId: Long) {
        if (!isGroup(groupId)) return
        groups.partIds(groupId).forEach { recordingRepository.delete(it) }
        recordingRepository.delete(groupId)
    }

    private suspend fun isGroup(id: Long): Boolean =
        recordings.get(id)?.source == RecordingSource.GROUP

    /** Removes a group row only; its parts stay untouched. */
    private suspend fun deleteRow(id: Long) {
        recordings.deleteFts(id)
        recordings.delete(id)
        tasks.clearSourceRecording(id)
    }

    /** Called after a part left [groupId]: a group with fewer than 2 parts is deleted, otherwise it is refreshed. */
    private suspend fun shrink(groupId: Long) {
        if (groups.countParts(groupId) < 2) deleteRow(groupId) else refresh(groupId)
    }
}
