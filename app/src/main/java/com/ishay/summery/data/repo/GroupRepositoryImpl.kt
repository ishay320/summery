package com.ishay.summery.data.repo

import androidx.room.withTransaction
import com.ishay.summery.data.db.AppDatabase
import com.ishay.summery.data.db.GroupPartEntity
import com.ishay.summery.data.db.RecordingEntity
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
import com.ishay.summery.domain.SaveVoiceResult
import com.ishay.summery.domain.SpeakerGalleryState
import com.ishay.summery.domain.SpeakerRegistry
import com.ishay.summery.domain.StageStatus
import com.ishay.summery.domain.TranscriptRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.combine
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class GroupRepositoryImpl @Inject constructor(
    private val db: AppDatabase,
    private val indexer: SearchIndexer,
    private val recordingRepository: RecordingRepository,
    private val transcriptRepository: TranscriptRepository,
    private val registry: SpeakerRegistry,
) : GroupRepository {
    private val groups = db.groupDao()
    private val recordings = db.recordingDao()
    private val tasks = db.taskDao()
    private val transcripts = db.transcriptDao()
    private val speakers = db.speakerDao()
    private val summaries = db.summaryDao()

    /** One local speaker of one part, addressed for a write to that part. */
    private class Target(val partId: Long, val local: Int)

    /** A group's parts, their stored transcripts and the combined timeline built from them. */
    private class Loaded(
        val parts: List<RecordingEntity>,
        val transcripts: List<TranscriptEntity?>,
        val inputs: List<GroupTranscript.Part>,
        val combined: GroupTranscript.Combined,
    ) {
        /** Every (part, local speaker) pair that is global speaker [speaker]. */
        fun targetsOf(speaker: Int): List<Target> =
            combined.localToGlobal.flatMapIndexed { part, map ->
                map.filterValues { it == speaker }.keys.map { Target(parts[part].id, it) }
            }
    }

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
        val loaded = load(groupId)
        val partEntities = loaded.parts
        val combined = loaded.combined
        val newMeta = loaded.transcripts.firstNotNullOfOrNull { it }?.let { TranscriptEntity(groupId, it.modelId, it.language) }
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

    override suspend fun renameSpeaker(groupId: Long, speaker: Int, name: String, saveVoice: Boolean): SaveVoiceResult? =
        db.withTransaction {
            val trimmed = name.trim()
            val loaded = load(groupId)
            val targets = loaded.targetsOf(speaker)
            val withVoice = if (saveVoice) targets.filter { speakers.linkOf(it.partId, it.local) != null } else emptyList()
            if (saveVoice) {
                require(trimmed.isNotEmpty()) { "Name must not be blank" }
                require(withVoice.isNotEmpty()) { "Speaker $speaker of group $groupId has no voice" }
            }
            targets.forEach { transcriptRepository.renameSpeaker(it.partId, it.local, trimmed) }
            val first = withVoice.map { registry.saveSpeaker(it.partId, it.local, trimmed) }.firstOrNull()
            refresh(groupId)
            first
        }

    override suspend fun mergeSpeakers(groupId: Long, from: Int, into: Int, name: String?, saveVoice: Boolean) {
        if (from == into) return
        db.withTransaction {
            val loaded = load(groupId)
            val fromTargets = loaded.targetsOf(from)
            val intoTargets = loaded.targetsOf(into)
            val target = name?.trim()?.takeIf { it.isNotEmpty() }
                ?: loaded.combined.speakerNames[into]
                ?: loaded.combined.speakerNames[from]
                ?: "Speaker ${into + 1}"
            if (saveVoice) {
                require(!name.isNullOrBlank()) { "Name must not be blank" }
                val fromVoices = fromTargets.filter { speakers.linkOf(it.partId, it.local) != null }
                require(fromVoices.isNotEmpty()) { "Speaker $from of group $groupId has no voice" }
                val intoVoices = intoTargets.filter { speakers.linkOf(it.partId, it.local) != null }
                (fromVoices + intoVoices).forEach { registry.saveSpeaker(it.partId, it.local, target) }
            }
            (fromTargets + intoTargets).forEach { transcriptRepository.renameSpeaker(it.partId, it.local, target) }
            // Same name in one part = same global speaker: fold those locals together until one is left.
            loaded.parts.forEach { part ->
                if ((fromTargets + intoTargets).none { it.partId == part.id }) return@forEach
                while (true) {
                    val locals = transcriptRepository.getSpeakerNames(part.id).filterValues { it == target }.keys.sorted()
                    if (locals.size < 2) break
                    transcriptRepository.mergeSpeakers(part.id, locals[1], locals[0])
                }
            }
            refresh(groupId)
        }
    }

    override suspend fun setSegmentSpeaker(groupId: Long, startMs: Long, speaker: Int) {
        db.withTransaction {
            val loaded = load(groupId)
            val segment = loaded.combined.segments.firstOrNull { it.startMs == startMs } ?: return@withTransaction
            if (segment.speaker == speaker) return@withTransaction
            val origin = loaded.combined.origins.getValue(startMs)
            val partId = loaded.parts[origin.partIndex].id
            val existing = loaded.combined.localToGlobal[origin.partIndex].filterValues { it == speaker }.keys.minOrNull()
            val local = if (existing != null) {
                existing
            } else {
                // A new local in this part. If [speaker] already exists elsewhere, it takes that name so the parts join by name.
                val part = loaded.inputs[origin.partIndex]
                val used = part.segments.mapNotNull { it.speaker } + part.speakerNames.keys + part.voices.keys
                val newLocal = (used.maxOrNull() ?: -1) + 1
                val sharers = loaded.targetsOf(speaker)
                if (sharers.isNotEmpty()) {
                    val name = loaded.combined.speakerNames[speaker] ?: "Speaker ${speaker + 1}"
                    sharers.forEach { transcriptRepository.renameSpeaker(it.partId, it.local, name) }
                    transcriptRepository.renameSpeaker(partId, newLocal, name)
                }
                newLocal
            }
            transcriptRepository.setSegmentSpeaker(partId, origin.partStartMs, local)
            transcriptRepository.compactSpeakers(partId)
            refresh(groupId)
        }
    }

    override suspend fun similarityTo(groupId: Long, speaker: Int, name: String): Float? {
        val loaded = load(groupId)
        return loaded.targetsOf(speaker).mapNotNull { registry.similarityTo(it.partId, it.local, name) }.maxOrNull()
    }

    override fun observeSpeakers(groupId: Long): Flow<Map<Int, SpeakerGalleryState>> =
        combine(
            speakers.observeLinks(),
            speakers.observeVoices(),
            speakers.observePersonEntities(),
            speakers.observeGroupParts(),
            transcripts.observeSpeakerNames(groupId),
        ) { _, _, _, _, _ -> }.map { db.withTransaction { speakerStates(groupId) } }

    override suspend fun removeSpeakerVoice(groupId: Long, speaker: Int) {
        db.withTransaction {
            load(groupId).targetsOf(speaker).forEach { registry.removeSpeakerVoice(it.partId, it.local) }
            refresh(groupId)
        }
    }

    override suspend fun linkSpeaker(groupId: Long, speaker: Int, name: String) {
        db.withTransaction {
            load(groupId).targetsOf(speaker).forEach { registry.linkSpeaker(it.partId, it.local, name) }
            refresh(groupId)
        }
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

    /** Loads the parts of [groupId] with their transcripts, and combines them. */
    private suspend fun load(groupId: Long): Loaded {
        val partEntities = groups.parts(groupId)
        val transcriptRows = partEntities.map { transcripts.getTranscript(it.id) }
        val inputs = partEntities.mapIndexed { index, part ->
            GroupTranscript.Part(
                durationMs = part.durationMs,
                segments = if (transcriptRows[index] == null) emptyList() else transcripts.getSegments(part.id).map { it.toDomain() },
                speakerNames = transcripts.getSpeakerNames(part.id).associate { it.speaker to it.name },
                voices = speakers.linksOf(part.id).associate { it.speaker to it.centroid.toFloatArray() },
            )
        }
        return Loaded(
            parts = partEntities,
            transcripts = transcriptRows,
            inputs = inputs,
            combined = GroupTranscript.combine(inputs),
        )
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

    /** Global speaker -> state over its parts' stored links (see [SpeakerGalleryState]). Runs in a transaction. */
    private suspend fun speakerStates(groupId: Long): Map<Int, SpeakerGalleryState> {
        if (!isGroup(groupId)) return emptyMap()
        val loaded = load(groupId)
        val globals = loaded.combined.localToGlobal.flatMap { it.values }.distinct()
        return globals.associateWith { global ->
            val states = loaded.targetsOf(global).map { stateOf(it) }
            val linked = states.firstOrNull { it.personId != null }
            SpeakerGalleryState(
                personId = linked?.personId,
                personName = linked?.personName,
                savedHere = states.any { it.savedHere },
                hasVoice = states.any { it.hasVoice },
            )
        }
    }

    /** One part's local speaker, stated as [SpeakerRegistry.observeRecordingSpeakers] does. Runs in a transaction. */
    private suspend fun stateOf(target: Target): SpeakerGalleryState {
        val link = speakers.linkOf(target.partId, target.local)
        val personId = link?.personId
        val savedHere = personId != null && speakers.voicesOf(personId).any { sample ->
            sample.sourceRecordingId == target.partId &&
                sample.sourceStartMs?.let { speakers.speakerAt(target.partId, it) } == target.local
        }
        return SpeakerGalleryState(
            personId = personId,
            personName = personId?.let { speakers.person(it)?.name },
            savedHere = savedHere,
            hasVoice = (link?.seconds ?: 0.0) > 0.0,
        )
    }
}
