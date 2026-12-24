package com.ishay.summery.data.repo

import androidx.room.withTransaction
import com.ishay.summery.data.db.AppDatabase
import com.ishay.summery.data.db.SearchIndexer
import com.ishay.summery.data.db.SpeakerLinkEntity
import com.ishay.summery.data.db.SpeakerNameEntity
import com.ishay.summery.data.db.GroupPartEntity
import com.ishay.summery.data.db.SpeakerPersonEntity
import com.ishay.summery.data.db.SpeakerVoiceEntity
import com.ishay.summery.data.db.toBlob
import com.ishay.summery.data.db.toDomain
import com.ishay.summery.data.db.toFloatArray
import com.ishay.summery.diarize.Gallery
import com.ishay.summery.diarize.SpeakerMatcher
import com.ishay.summery.domain.PersonRecording
import com.ishay.summery.domain.SaveVoiceResult
import com.ishay.summery.domain.SpeakerPerson
import com.ishay.summery.domain.SpeakerPersonDetail
import com.ishay.summery.domain.SpeakerProfile
import com.ishay.summery.domain.SpeakerRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SpeakerRegistryImpl @Inject constructor(
    private val db: AppDatabase,
    private val indexer: SearchIndexer,
) : SpeakerRegistry {
    private val speakers = db.speakerDao()
    private val transcripts = db.transcriptDao()

    override suspend fun assign(
        recordingId: Long,
        centroids: List<FloatArray>,
        seconds: List<Double>,
        threshold: Float,
    ): Map<Int, Long> = db.withTransaction {
        speakers.deleteLinksOf(recordingId)
        val profiles = profiles()
        // A speaker without analysed speech has no centroid to match or store.
        val speakerIndices = centroids.indices.filter { seconds[it] > 0.0 }
        val matched = SpeakerMatcher.matchGallery(profiles, speakerIndices.map { centroids[it] }, threshold)
        val result = HashMap<Int, Long>()
        for ((k, speaker) in speakerIndices.withIndex()) {
            val profile = matched[k].takeIf { it >= 0 }?.let { profiles[it] }
            speakers.insertLink(
                SpeakerLinkEntity(recordingId, speaker, profile?.personId, centroids[speaker].toBlob(), seconds[speaker]),
            )
            if (profile != null) {
                transcripts.upsertSpeakerName(SpeakerNameEntity(recordingId, speaker, profile.name))
                result[speaker] = profile.personId
            }
        }
        indexer.reindex(recordingId)
        result
    }

    override suspend fun clear(recordingId: Long) = db.withTransaction {
        speakers.deleteLinksOf(recordingId)
    }

    override fun observePeople(): Flow<List<SpeakerPerson>> =
        speakers.observePeople().map { rows -> rows.map { it.toDomain() } }

    override fun observeRecordingVoices(): Flow<Map<Long, List<String>>> =
        combine(speakers.observeLinks(), speakers.observeVoices(), speakers.observePersonEntities(), speakers.observeGroupParts()) {
                links, voices, people, parts ->
            recordingVoices(links, voices, people, parts)
        }.flowOn(Dispatchers.Default)

    override suspend fun details(personIds: List<Long>): List<SpeakerPersonDetail> {
        val ids = personIds.distinct()
        if (ids.isEmpty()) return emptyList()
        return db.withTransaction {
            val people = speakers.personRowsIn(ids).associateBy { it.id }
            val voices = speakers.voicesOfPeople(ids).groupBy { it.personId }
            val appearances = speakers.appearancesOfPeople(ids).groupBy { it.personId }
            ids.mapNotNull { id ->
                val person = people[id] ?: return@mapNotNull null
                val voiceRows = voices[id].orEmpty()
                SpeakerPersonDetail(
                    person = person.toDomain(),
                    voices = voiceRows.map { it.centroid.toFloatArray() },
                    voiceSeconds = voiceRows.map { it.seconds },
                    recordings = appearances[id].orEmpty().map { PersonRecording(it.recordingId, it.title, it.createdAt, it.seconds) },
                )
            }
        }
    }

    override suspend fun namedProfiles(): List<SpeakerProfile> = db.withTransaction { profiles() }

    override suspend fun findByName(name: String): SpeakerPerson? {
        val trimmed = name.trim().takeIf { it.isNotEmpty() } ?: return null
        return speakers.personRowNamed(trimmed)?.toDomain()
    }

    override suspend fun saveSpeaker(recordingId: Long, speaker: Int, name: String): SaveVoiceResult {
        val trimmed = requireName(name)
        return db.withTransaction {
            val link = requireNotNull(speakers.linkOf(recordingId, speaker)) { "Speaker $speaker of recording $recordingId has no voice" }
            val saved = saveVoice(trimmed, link.centroid.toFloatArray(), link.seconds)
            speakers.setLinkPerson(recordingId, speaker, saved.personId)
            val person = checkNotNull(speakers.person(saved.personId))
            transcripts.upsertSpeakerName(SpeakerNameEntity(recordingId, speaker, person.name))
            indexer.reindex(recordingId)
            saved
        }
    }

    override suspend fun enroll(name: String, centroid: FloatArray, seconds: Double): SaveVoiceResult {
        val trimmed = requireName(name)
        return db.withTransaction { saveVoice(trimmed, centroid, seconds) }
    }

    override suspend fun similarityTo(recordingId: Long, speaker: Int, name: String): Float? {
        val trimmed = name.trim().takeIf { it.isNotEmpty() } ?: return null
        return db.withTransaction {
            val link = speakers.linkOf(recordingId, speaker) ?: return@withTransaction null
            val person = speakers.personNamed(trimmed) ?: return@withTransaction null
            Gallery.score(speakers.voicesOf(person.id).map { it.centroid.toFloatArray() }, link.centroid.toFloatArray())
        }
    }

    override suspend fun renamePerson(personId: Long, name: String) {
        val trimmed = requireName(name)
        db.withTransaction {
            if (speakers.person(personId) == null) return@withTransaction
            val other = speakers.personNamed(trimmed)
            if (other != null && other.id != personId) {
                mergeInTx(from = personId, into = other.id)
                return@withTransaction
            }
            speakers.setPersonName(personId, trimmed)
            val links = speakers.linksOfPerson(personId)
            for (link in links) transcripts.upsertSpeakerName(SpeakerNameEntity(link.recordingId, link.speaker, trimmed))
            reindexAll(links)
        }
    }

    override suspend fun deletePerson(personId: Long) {
        db.withTransaction {
            val person = speakers.person(personId) ?: return@withTransaction
            val links = speakers.linksOfPerson(personId)
            for (link in links) transcripts.deleteSpeakerNameIfNamed(link.recordingId, link.speaker, person.name)
            // Voices cascade; links keep their voice but lose the person.
            speakers.deletePerson(personId)
            reindexAll(links)
        }
    }

    override suspend fun mergePeople(from: Long, into: Long) {
        if (from == into) return
        db.withTransaction { mergeInTx(from, into) }
    }

    /** Folds [from] into [into]: gallery, links and names move to [into]; [from] is deleted. Runs inside a transaction. */
    private suspend fun mergeInTx(from: Long, into: Long) {
        if (speakers.person(from) == null) return
        val target = checkNotNull(speakers.person(into)) { "No person $into to merge into" }
        val links = speakers.linksOfPerson(from)
        var gallery = speakers.voicesOf(into).map { Gallery.Voice(it.centroid.toFloatArray(), it.seconds) }
        for (voice in speakers.voicesOf(from)) gallery = Gallery.add(gallery, voice.centroid.toFloatArray(), voice.seconds)
        speakers.deleteVoicesOf(into)
        for (voice in gallery) speakers.insertVoice(SpeakerVoiceEntity(0, into, voice.centroid.toBlob(), voice.seconds))
        // Links keep their (recordingId, speaker) key, so only the person changes.
        speakers.moveLinks(from, into)
        for (link in links) transcripts.upsertSpeakerName(SpeakerNameEntity(link.recordingId, link.speaker, target.name))
        speakers.deletePerson(from)
        reindexAll(links)
    }

    /**
     * Creates the person [name] with this voice, or merges the voice into the existing person of that name (the name is
     * matched case-insensitively). Runs inside a transaction.
     */
    private suspend fun saveVoice(name: String, centroid: FloatArray, seconds: Double): SaveVoiceResult {
        require(seconds > 0.0) { "Saved voice needs speech" }
        val person = speakers.personNamed(name)
        if (person == null) {
            val id = speakers.insertPerson(SpeakerPersonEntity(0, name))
            speakers.insertVoice(SpeakerVoiceEntity(0, id, centroid.toBlob(), seconds))
            return SaveVoiceResult(id, merged = false, similarity = null)
        }
        val current = speakers.voicesOf(person.id).map { Gallery.Voice(it.centroid.toFloatArray(), it.seconds) }
        val similarity = Gallery.score(current.map { it.centroid }, centroid)
        val gallery = Gallery.add(current, centroid, seconds)
        speakers.deleteVoicesOf(person.id)
        for (voice in gallery) speakers.insertVoice(SpeakerVoiceEntity(0, person.id, voice.centroid.toBlob(), voice.seconds))
        return SaveVoiceResult(person.id, merged = true, similarity = similarity)
    }

    /** Galleries of all saved people, by person id. Runs inside a transaction. */
    private suspend fun profiles(): List<SpeakerProfile> {
        val voicesByPerson = speakers.allVoices().groupBy { it.personId }
        return speakers.people().map { person: SpeakerPersonEntity ->
            SpeakerProfile(person.id, person.name, voicesByPerson[person.id].orEmpty().map { it.centroid.toFloatArray() })
        }
    }

    private fun requireName(name: String): String =
        name.trim().also { require(it.isNotEmpty()) { "Name must not be blank" } }

    private suspend fun reindexAll(links: List<SpeakerLinkEntity>) {
        for (recordingId in links.map { it.recordingId }.distinct()) indexer.reindex(recordingId)
    }
}

/**
 * Recording id -> names of the saved people heard in it, a group with the union of its parts'. A stored link keeps its person; an
 * unlinked speaker is matched against today's galleries, but never to a person a stored link of the same recording already holds
 * unless the score reaches [SpeakerMatcher.SHARE_THRESHOLD]. Recordings with nobody are absent.
 */
private fun recordingVoices(
    links: List<SpeakerLinkEntity>,
    voices: List<SpeakerVoiceEntity>,
    people: List<SpeakerPersonEntity>,
    parts: List<GroupPartEntity>,
): Map<Long, List<String>> {
    val voicesByPerson = voices.groupBy { it.personId }
    val profiles = people.map { person ->
        SpeakerProfile(person.id, person.name, voicesByPerson[person.id].orEmpty().map { it.centroid.toFloatArray() })
    }
    val nameOf = people.associate { it.id to it.name }
    val heard = links.groupBy { it.recordingId }.mapValues { (_, rows) -> heardNames(rows, profiles, nameOf) }
    val result = HashMap<Long, List<String>>()
    for ((recordingId, names) in heard) if (names.isNotEmpty()) result[recordingId] = names
    for ((groupId, rows) in parts.groupBy { it.groupId }) {
        val names = (listOf(groupId) + rows.map { it.recordingId }).flatMap { heard[it].orEmpty() }.distinct()
        if (names.isNotEmpty()) result[groupId] = names
    }
    return result
}

/** Names of the people of one recording's speakers, strongest speech first. */
private fun heardNames(rows: List<SpeakerLinkEntity>, profiles: List<SpeakerProfile>, nameOf: Map<Long, String>): List<String> {
    val ordered = rows.sortedByDescending { it.seconds }
    val centroids = ordered.map { it.centroid.toFloatArray() }
    val matched = SpeakerMatcher.matchGallery(profiles, centroids, SpeakerRegistry.MATCH_THRESHOLD)
    val stored = ordered.mapNotNull { it.personId }.toSet()
    val names = LinkedHashSet<String>()
    for ((i, link) in ordered.withIndex()) {
        val personId = link.personId ?: run {
            val profile = matched[i].takeIf { it >= 0 }?.let { profiles[it] } ?: return@run null
            if (profile.personId in stored) {
                val score = Gallery.score(profile.voices, centroids[i]) ?: 0f
                if (score < SpeakerMatcher.SHARE_THRESHOLD) return@run null
            }
            profile.personId
        } ?: continue
        nameOf[personId]?.let { names.add(it) }
    }
    return names.toList()
}
