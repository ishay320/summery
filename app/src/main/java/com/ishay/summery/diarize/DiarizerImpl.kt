package com.ishay.summery.diarize

import android.content.Context
import android.util.Log
import com.ishay.summery.domain.Diarizer
import com.ishay.summery.domain.ModelManager
import com.ishay.summery.domain.RecordingRepository
import com.ishay.summery.domain.SettingsRepository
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
 * Client side of speaker identification: status, progress, assignment and persistence. The heavy part (decode + sherpa-onnx)
 * runs in the isolated ":diarize" process ([DiarizeProcessService]), so cancelling the coroutine kills it at once and
 * releases [jobLock]; the ~230 MB/hour signal lives in that process's heap, not here. A job exceeding
 * max(10 min, 3x audio duration) is killed and fails. Jobs are serialized so only one child exists.
 */
@Singleton
class DiarizerImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val recordings: RecordingRepository,
    private val transcripts: TranscriptRepository,
    private val settings: SettingsRepository,
    private val models: ModelManager,
    private val progress: SpeakerProgressImpl,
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
        val segmentationId = d.segmentationModelId ?: throw noModels()
        val embeddingId = d.embeddingModelId ?: throw noModels()
        val segmentationPath = models.pathOf(segmentationId)?.takeIf { File(it).isFile } ?: throw modelsMissing()
        val embeddingPath = models.pathOf(embeddingId)?.takeIf { File(it).isFile } ?: throw modelsMissing()

        val numClusters = if (recording.numSpeakers > 0) recording.numSpeakers else -1
        val minOnMs = (d.minDurationOnSec * 1000).toLong()
        val minOffMs = (d.minDurationOffSec * 1000).toLong()
        val cacheFile = EmbeddingCache.file(context.filesDir, id)
        val cached = withContext(Dispatchers.IO) {
            EmbeddingCache.read(cacheFile)?.takeIf { EmbeddingCache.isValidFor(it, embeddingPath) }
        }
        val turns = if (cached != null) {
            progress.update(id, SpeakerStage.GROUPING, 0f)
            withContext(Dispatchers.IO) {
                EmbeddingClusterer.turns(cached, numClusters, d.clusterThreshold, minOnMs, minOffMs)
            }
        } else {
            val request = DiarizeRequest(
                audioPath = audio.absolutePath,
                segmentationModel = segmentationPath,
                embeddingModel = embeddingPath,
                numClusters = numClusters,
                threshold = d.clusterThreshold,
                minDurationOnSec = d.minDurationOnSec,
                minDurationOffSec = d.minDurationOffSec,
                threads = if (d.threads > 0) d.threads else defaultThreads(),
                durationMs = recording.durationMs,
                embeddingCachePath = cacheFile.absolutePath,
            )
            val budgetMs = maxOf(MIN_BUDGET_MS, recording.durationMs * BUDGET_FACTOR)
            progress.update(id, SpeakerStage.DECODING, 0f)
            withTimeoutOrNull(budgetMs) {
                client.run(request) { stage, local -> progress.update(id, stage, local) }
            } ?: throw timedOut(budgetMs / 60_000L)
        }

        val assignment = SpeakerAssigner.mergeTinySpeakers(segments, SpeakerAssigner.assign(segments, turns))
        progress.update(id, SpeakerStage.SAVING, 0f)
        transcripts.clearSpeakers(id)
        if (assignment.isNotEmpty()) transcripts.setSpeakers(id, assignment)
    }

    private fun defaultThreads(): Int = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)

    private companion object {
        const val TAG = "DiarizerImpl"
        const val MIN_BUDGET_MS = 10 * 60_000L
        const val BUDGET_FACTOR = 3L
    }
}
