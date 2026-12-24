package com.ishay.summery.diarize

import android.content.Context
import android.util.Log
import com.ishay.summery.data.repo.SpeakerCompaction
import com.ishay.summery.domain.Diarizer
import com.ishay.summery.domain.ModelManager
import com.ishay.summery.domain.RecordingRepository
import com.ishay.summery.domain.Segment
import com.ishay.summery.domain.SettingsRepository
import com.ishay.summery.domain.SpeakerRegistry
import com.ishay.summery.domain.SpeakerStage
import com.ishay.summery.domain.StageStatus
import com.ishay.summery.domain.TranscriptRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Client side of speaker identification: status, progress, assignment and persistence. The heavy part (decode + window
 * embeddings) runs in the isolated ":diarize" process ([DiarizeProcessService]), so cancelling the coroutine kills it at
 * once and releases [jobLock]; the ~230 MB/hour signal lives in that process's heap, not here. Clustering, assignment
 * and speaker linking run here on the cached embeddings. A job exceeding max(10 min, 3x audio duration) is killed and
 * fails. Jobs are serialized so only one child exists.
 */
@Singleton
class DiarizerImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val recordings: RecordingRepository,
    private val transcripts: TranscriptRepository,
    private val settings: SettingsRepository,
    private val models: ModelManager,
    private val progress: SpeakerProgressImpl,
    private val registry: SpeakerRegistry,
) : Diarizer {

    private val jobLock = Mutex()
    private val client = DiarizeProcessClient(context)

    override suspend fun diarize(recordingId: Long) {
        if (jobLock.isLocked) Log.i(TAG, "Speaker identification of $recordingId waits for the running job")
        jobLock.withLock { runJob(recordingId) }
    }

    private suspend fun runJob(id: Long) {
        try {
            recordings.setSpeakersStatus(id, StageStatus.RUNNING, null)
            execute(id)
            recordings.setSpeakersStatus(id, StageStatus.DONE, null)
        } catch (e: CancellationException) {
            withContext(NonCancellable) { recordings.setSpeakersStatus(id, StageStatus.QUEUED, null) }
            throw e
        } catch (e: Throwable) {
            Log.e(TAG, "Speaker identification of $id failed", e)
            val failure = when (e) {
                is DiarizeException -> e
                is OutOfMemoryError -> outOfMemory(e)
                else -> engineFailed(e)
            }
            withContext(NonCancellable) { recordings.setSpeakersStatus(id, StageStatus.FAILED, failure.localized(context)) }
            throw failure
        } finally {
            progress.clear(id)
        }
    }

    private suspend fun execute(id: Long) {
        val recording = recordings.get(id) ?: throw recordingMissing(id)
        val audio = File(recording.audioPath)
        if (!audio.isFile) throw audioMissing(recording.audioPath)
        val segments = transcripts.get(id)?.segments.orEmpty()
        if (segments.isEmpty()) throw noTranscript()
        if (recording.durationMs > DiarizeEngine.MAX_DURATION_MIN * 60_000L) throw tooLong(DiarizeEngine.MAX_DURATION_MIN)

        val d = settings.current().diarization
        val embeddingId = d.embeddingModelId ?: throw noModels()
        val embeddingPath = models.pathOf(embeddingId)?.takeIf { File(it).isFile } ?: throw modelsMissing()

        val segmentStarts = LongArray(segments.size) { segments[it].startMs }
        val segmentEnds = LongArray(segments.size) { segments[it].endMs }
        val fingerprint = EmbeddingCache.fingerprint(segmentStarts, segmentEnds)
        val cacheFile = EmbeddingCache.file(context.filesDir, id)
        val embeddings = validCache(cacheFile, embeddingPath, fingerprint) ?: run {
            val request = DiarizeRequest(
                audioPath = audio.absolutePath,
                embeddingModel = embeddingPath,
                threads = if (d.threads > 0) d.threads else defaultThreads(),
                durationMs = recording.durationMs,
                embeddingCachePath = cacheFile.absolutePath,
                segmentStartsMs = segmentStarts,
                segmentEndsMs = segmentEnds,
            )
            val budgetMs = maxOf(MIN_BUDGET_MS, recording.durationMs * BUDGET_FACTOR)
            progress.update(id, SpeakerStage.DECODING, 0f)
            withTimeoutOrNull(budgetMs) {
                client.run(request) { stage, local -> progress.update(id, stage, local) }
            } ?: throw timedOut(budgetMs / 60_000L)
            validCache(cacheFile, embeddingPath, fingerprint) ?: throw engineFailed(IllegalStateException("embedding cache missing"))
        }

        progress.update(id, SpeakerStage.GROUPING, 0f)
        val grouped = withContext(Dispatchers.Default) {
            group(embeddings, segments, segmentStarts, segmentEnds, recording.numSpeakers)
        }
        progress.update(id, SpeakerStage.SAVING, 0f)
        persist(id, grouped, distinctSpeakers = recording.numSpeakers > 0)
    }

    /**
     * Stores the speakers of [grouping]. Speakers matched to the same saved person are one voice: they are merged into the lowest
     * index first, then the voices are registered again with the merged centroids so the stored links match the final indices.
     * With [distinctSpeakers] (the user set the number of speakers) no two share a person, so none are merged.
     */
    private suspend fun persist(id: Long, grouped: Grouped, distinctSpeakers: Boolean) {
        // Cut pieces replace the segments before speakers are written: assignments are keyed by piece start times.
        if (grouped.cut) transcripts.replaceSegments(id, grouped.segments)
        val grouping = grouped.grouping
        transcripts.clearSpeakers(id)
        if (grouping.assignment.isEmpty()) {
            registry.clear(id)
            return
        }
        transcripts.setSpeakers(id, grouping.assignment)
        val matched = registry.assign(id, grouping.centroids, grouping.seconds, distinctSpeakers = distinctSpeakers)
        val merged = mergeSameVoices(grouping, matched)
        if (merged.merges.isEmpty()) return
        for (m in merged.merges) transcripts.mergeSpeakers(id, m.from, m.into)
        registry.assign(id, merged.grouping.centroids, merged.grouping.seconds)
    }

    private suspend fun validCache(file: File, embeddingPath: String, fingerprint: Long): CachedEmbeddings? =
        withContext(Dispatchers.IO) {
            EmbeddingCache.read(file)?.takeIf { EmbeddingCache.isValidFor(it, embeddingPath, fingerprint) }
        }

    private fun defaultThreads(): Int = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)

    private companion object {
        const val TAG = "DiarizerImpl"
        const val MIN_BUDGET_MS = 10 * 60_000L
        const val BUDGET_FACTOR = 3L
    }
}

/** Speakers in final index order: [assignment] maps transcript segment starts to speaker indices; [centroids]/[seconds] per speaker. */
internal class Grouping(val assignment: Map<Long, Int>, val centroids: List<FloatArray>, val seconds: List<Double>)

/** Transcript pieces after speaker cuts ([segments]; [cut] when any segment was split) and the speakers of those pieces. */
internal class Grouped(val segments: List<Segment>, val cut: Boolean, val grouping: Grouping)

/** Cuts the segments at speaker changes, clusters the cached windows, assigns the pieces, and derives each speaker's voice. */
private fun group(
    e: CachedEmbeddings,
    segments: List<Segment>,
    segmentStarts: LongArray,
    segmentEnds: LongArray,
    numSpeakers: Int,
): Grouped {
    val unassigned = Grouping(emptyMap(), emptyList(), emptyList())
    if (e.startsMs.isEmpty()) return Grouped(segments, false, unassigned)
    val speechFrac = SpeakerClustering.speechFraction(e.startsMs, SpeakerClustering.WINDOW_MS, segmentStarts, segmentEnds)
    val result = SpeakerClustering.diarizeWindows(e.vectors, speechFrac, numSpeakers)
    val pieces = SpeakerSplitter.splitAll(segments, e.startsMs, result.labels, SpeakerClustering.HOP_MS)
    val cut = pieces.size != segments.size
    val turns = SpeakerClustering.labelsToTurns(e.startsMs, result.labels)
    val assignment = SpeakerAssigner.mergeTinySpeakers(pieces, SpeakerAssigner.assign(pieces, turns))
    if (assignment.isEmpty()) return Grouped(pieces, cut, unassigned)

    val k = (assignment.values.maxOrNull() ?: 0) + 1
    val owners = windowOwners(e.startsMs, pieces, assignment)
    val seconds = SpeakerClustering.speakerSeconds(speechFrac, owners, k)
    val spoken = pieces.mapNotNull { piece -> assignment[piece.startMs]?.let { SpeakerTurn(piece.startMs, piece.endMs, it) } }
    // A speaker whose segments contain no window middle has no voice; the registry skips zero-second entries.
    val centroids = SpeakerClustering.centroids(e.startsMs, e.vectors, speechFrac, owners, k, spoken).mapIndexed { s, c ->
        if (seconds[s] > 0.0) c else FloatArray(e.dim)
    }
    return Grouped(pieces, cut, Grouping(assignment, centroids, seconds))
}

/** Per window: the final speaker of the assigned segment that holds the window's middle, or -1. */
private fun windowOwners(startsMs: LongArray, segments: List<Segment>, assignment: Map<Long, Int>): IntArray {
    val owned = segments.filter { it.startMs in assignment }.sortedBy { it.startMs }
    val owners = IntArray(startsMs.size) { -1 }
    var j = -1
    for (i in startsMs.indices) {
        val middle = startsMs[i] + SpeakerClustering.WINDOW_MS / 2
        while (j + 1 < owned.size && owned[j + 1].startMs <= middle) j++
        if (j >= 0 && owned[j].endMs > middle) owners[i] = assignment.getValue(owned[j].startMs)
    }
    return owners
}

/**
 * One same-voice merge: [from] folds into [into], in the speaker indices that hold right before it is applied (the repository
 * compacts after each merge).
 */
internal data class SpeakerMerge(val from: Int, val into: Int)

/** [grouping] with same-voice speakers merged, and the merges to replay on the stored transcript in order. */
internal class SameVoiceMerge(val grouping: Grouping, val merges: List<SpeakerMerge>)

/**
 * Speakers matched to one saved person ([personBySpeaker]) are one voice: each group folds into its lowest index. The merged
 * centroid is the unit of the seconds-weighted sum of the members' centroids and the seconds add up. Indices are compacted
 * exactly like [SpeakerCompaction.merge] does, so replaying [SameVoiceMerge.merges] on the transcript yields the same labels.
 */
internal fun mergeSameVoices(g: Grouping, personBySpeaker: Map<Int, Long>): SameVoiceMerge {
    // Each speaker is tracked through the relabelling by one of its segments.
    val probe = HashMap<Int, Long>()
    for (start in g.assignment.keys.sorted()) probe.putIfAbsent(g.assignment.getValue(start), start)
    val groups = personBySpeaker.filterKeys { it in probe }.entries
        .groupBy({ it.value }, { it.key })
        .values
        .map { it.sorted() }
        .filter { it.size > 1 }
    if (groups.isEmpty()) return SameVoiceMerge(g, emptyList())

    var assignment: Map<Long, Int> = g.assignment
    val merges = mutableListOf<SpeakerMerge>()
    for (members in groups) {
        for (speaker in members.drop(1)) {
            val into = assignment.getValue(probe.getValue(members.first()))
            val from = assignment.getValue(probe.getValue(speaker))
            merges += SpeakerMerge(from, into)
            assignment = SpeakerCompaction.merge(assignment.map { it.key to it.value }, emptyMap(), from, into).speakerByStartMs
        }
    }

    val k = (assignment.values.maxOrNull() ?: -1) + 1
    val dim = g.centroids.first().size
    val weighted = Array(k) { DoubleArray(dim) }
    val seconds = DoubleArray(k)
    for (s in g.seconds.indices) {
        val label = probe[s]?.let { assignment.getValue(it) } ?: continue
        seconds[label] += g.seconds[s]
        for (j in 0 until dim) weighted[label][j] += g.seconds[s] * g.centroids[s][j]
    }
    val centroids = List(k) { SpeakerClustering.unitOf(weighted[it]) }
    return SameVoiceMerge(Grouping(assignment, centroids, seconds.toList()), merges)
}
