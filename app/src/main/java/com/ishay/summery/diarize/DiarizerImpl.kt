package com.ishay.summery.diarize

import android.content.Context
import android.util.Log
import com.ishay.summery.domain.DiarizationSettings
import com.ishay.summery.domain.Diarizer
import com.ishay.summery.domain.ModelManager
import com.ishay.summery.domain.RecordingRepository
import com.ishay.summery.domain.SettingsRepository
import com.ishay.summery.domain.SpeakerStage
import com.ishay.summery.domain.StageStatus
import com.ishay.summery.domain.TranscriptRepository
import com.ishay.summery.transcribe.AudioDecoder
import com.ishay.summery.transcribe.DecodeException
import com.k2fsa.sherpa.onnx.FastClusteringConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarization
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarizationConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationPyannoteModelConfig
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.concurrent.Executors
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Decode -> sherpa-onnx diarization -> [SpeakerAssigner] -> TranscriptRepository.setSpeakers.
 *
 * Memory: sherpa needs the whole signal as one FloatArray (16 kHz float = ~230 MB per hour of audio, ~384 MB at the
 * [MAX_DURATION_MIN]-minute limit), plus a JNI copy while processing and the two ONNX models. Needs android:largeHeap="true".
 * Jobs are serialized so only one signal is ever resident.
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

    override suspend fun diarize(recordingId: Long) {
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

        val d = settings.current().diarization
        val segmentationId = d.segmentationModelId ?: throw noModels()
        val embeddingId = d.embeddingModelId ?: throw noModels()
        val segmentationPath = models.pathOf(segmentationId)?.takeIf { File(it).isFile } ?: throw modelsMissing()
        val embeddingPath = models.pathOf(embeddingId)?.takeIf { File(it).isFile } ?: throw modelsMissing()

        val job = currentCoroutineContext().job
        val reporter = Reporter(id)
        val executor = Executors.newSingleThreadExecutor { r -> Thread(null, r, "summery-diarize", STACK_SIZE) }
        val dispatcher = executor.asCoroutineDispatcher()
        try {
            val turns = withContext(dispatcher) {
                val samples = decodeAll(audio.absolutePath, recording.durationMs, { job.ensureActive() }) { local ->
                    reporter.update(SpeakerStage.DECODING, local)
                }
                val engine = createEngine(d, segmentationPath, embeddingPath)
                try {
                    check(engine.sampleRate() == AudioDecoder.TARGET_RATE) { "Unexpected engine sample rate ${engine.sampleRate()}" }
                    reporter.update(SpeakerStage.ANALYZING, 0f, force = true)
                    val result = engine.processWithCallback(
                        samples,
                        CancelCallback(job) { processed, total ->
                            if (total > 0) reporter.update(SpeakerStage.ANALYZING, processed.toFloat() / total)
                        },
                        0L,
                    )
                    job.ensureActive()
                    reporter.update(SpeakerStage.GROUPING, 0f, force = true)
                    result.map { SpeakerTurn((it.start * 1000f).roundToLong(), (it.end * 1000f).roundToLong(), it.speaker) }
                } finally {
                    engine.release()
                }
            }
            val assignment = SpeakerAssigner.assign(segments, turns)
            reporter.update(SpeakerStage.SAVING, 0f, force = true)
            transcripts.clearSpeakers(id)
            if (assignment.isNotEmpty()) transcripts.setSpeakers(id, assignment)
        } finally {
            executor.shutdown()
        }
    }

    private fun createEngine(d: DiarizationSettings, segmentationPath: String, embeddingPath: String): OfflineSpeakerDiarization {
        val threads = if (d.threads > 0) d.threads else defaultThreads()
        val config = OfflineSpeakerDiarizationConfig(
            segmentation = OfflineSpeakerSegmentationModelConfig(
                pyannote = OfflineSpeakerSegmentationPyannoteModelConfig(model = segmentationPath),
                numThreads = threads,
                debug = false,
                provider = PROVIDER,
            ),
            embedding = SpeakerEmbeddingExtractorConfig(model = embeddingPath, numThreads = threads, debug = false, provider = PROVIDER),
            clustering = FastClusteringConfig(
                numClusters = if (d.numSpeakers > 0) d.numSpeakers else -1,
                threshold = d.clusterThreshold,
                computeConfidence = false,
            ),
            minDurationOn = d.minDurationOnSec,
            minDurationOff = d.minDurationOffSec,
        )
        return OfflineSpeakerDiarization(null, config)
    }

    /** Decodes the whole file into one array sized from the duration (+ a short zero tail); enforces the length limit on duration and on actual samples. */
    private fun decodeAll(path: String, knownDurationMs: Long, checkCancelled: () -> Unit, onProgress: (Float) -> Unit): FloatArray {
        val decoder = try {
            AudioDecoder(path)
        } catch (e: DecodeException) {
            throw decodeFailed(e)
        }
        decoder.use {
            val durationMs = maxOf(knownDurationMs, it.durationMs)
            if (durationMs > MAX_DURATION_MIN * 60_000L) throw tooLong(MAX_DURATION_MIN)
            var buffer = FloatArray((durationMs * AudioDecoder.TARGET_RATE / 1000L).toInt() + TAIL_SLACK)
            var length = 0
            val block = FloatArray(AudioDecoder.BLOCK_HINT)
            try {
                while (true) {
                    checkCancelled()
                    if (durationMs > 0) onProgress(it.positionMs.toFloat() / durationMs)
                    val n = it.read(block)
                    if (n < 0) break
                    if (length + n > MAX_SAMPLES) throw tooLong(MAX_DURATION_MIN)
                    if (length + n > buffer.size) buffer = buffer.copyOf(minOf(MAX_SAMPLES, maxOf(length + n, buffer.size + buffer.size / 4)))
                    System.arraycopy(block, 0, buffer, length, n)
                    length += n
                }
            } catch (e: DecodeException) {
                throw decodeFailed(e)
            }
            // Trimming would transiently double the footprint; a short silent tail (zeros) does not affect diarization.
            return if (buffer.size - length <= TAIL_SLACK * 2) buffer else buffer.copyOf(length)
        }
    }

    /** Publishes throttled (~4/s) progress for one job; stage changes pass [force]. */
    private inner class Reporter(private val id: Long) {
        @Volatile private var lastNs = 0L

        fun update(stage: SpeakerStage, local: Float, force: Boolean = false) {
            val now = System.nanoTime()
            if (!force && lastNs != 0L && now - lastNs < PROGRESS_INTERVAL_NS) return
            lastNs = now
            progress.update(id, stage, local)
        }
    }

    private fun defaultThreads(): Int = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)

    private companion object {
        const val TAG = "DiarizerImpl"
        const val PROVIDER = "cpu"
        const val MAX_DURATION_MIN = 100
        const val MAX_SAMPLES = MAX_DURATION_MIN * 60 * AudioDecoder.TARGET_RATE
        const val TAIL_SLACK = 2 * AudioDecoder.TARGET_RATE
        const val PROGRESS_INTERVAL_NS = 250_000_000L
        const val STACK_SIZE = 8L * 1024 * 1024
    }
}

/**
 * sherpa-onnx's JNI looks up `invoke(IIJ)Ljava/lang/Integer;` on the callback object. A Kotlin lambda is compiled
 * (invokedynamic) without that primitive-typed method, which aborts the process; a named class overriding Function3
 * with Int/Long parameters does have it. Returns 1 to stop processing when the job is cancelled.
 */
private class CancelCallback(
    private val job: kotlinx.coroutines.Job,
    private val onProgress: (processedChunks: Int, totalChunks: Int) -> Unit,
) : (Int, Int, Long) -> Int {
    override fun invoke(processed: Int, total: Int, arg: Long): Int {
        onProgress(processed, total)
        return if (job.isActive) 0 else 1
    }
}
