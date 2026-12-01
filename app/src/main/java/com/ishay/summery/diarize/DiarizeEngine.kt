package com.ishay.summery.diarize

import com.ishay.summery.domain.SpeakerStage
import com.ishay.summery.transcribe.AudioDecoder
import com.ishay.summery.transcribe.DecodeException
import com.k2fsa.sherpa.onnx.FastClusteringConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarization
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarizationConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationPyannoteModelConfig
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import java.io.File
import java.util.concurrent.CancellationException
import kotlin.math.roundToLong

/**
 * Decode + sherpa-onnx diarization. Plain code (no Hilt, no coroutines): it runs inside the isolated ":diarize" process
 * ([DiarizeProcessService]), where the whole signal (~230 MB/hour as 16 kHz float, ~384 MB at the limit) lives in that
 * process's own heap. Cancellation = [isCancelled] polled while decoding and from the sherpa progress callback.
 */
internal object DiarizeEngine {
    const val MAX_DURATION_MIN = 100
    private const val MAX_SAMPLES = MAX_DURATION_MIN * 60 * AudioDecoder.TARGET_RATE
    private const val TAIL_SLACK = 2 * AudioDecoder.TARGET_RATE
    private const val PROVIDER = "cpu"

    /** [progress] gets (stage, fraction within the stage, force-publish). Throws [CancellationException] when cancelled. */
    fun run(
        request: DiarizeRequest,
        isCancelled: () -> Boolean,
        progress: (SpeakerStage, Float, Boolean) -> Unit,
    ): List<SpeakerTurn> {
        progress(SpeakerStage.DECODING, 0f, true)
        val samples = decodeAll(request, isCancelled) { progress(SpeakerStage.DECODING, it, false) }
        val engine = createEngine(request)
        try {
            check(engine.sampleRate() == AudioDecoder.TARGET_RATE) { "Unexpected engine sample rate ${engine.sampleRate()}" }
            progress(SpeakerStage.ANALYZING, 0f, true)
            saveEmbeddings(request, samples, isCancelled)
            val result = engine.processWithCallback(
                samples,
                CancelCallback(isCancelled) { processed, total ->
                    if (total > 0) progress(SpeakerStage.ANALYZING, processed.toFloat() / total, false)
                },
                0L,
            )
            if (isCancelled()) throw CancellationException("Cancelled")
            progress(SpeakerStage.GROUPING, 0f, true)
            return result.map { SpeakerTurn((it.start * 1000f).roundToLong(), (it.end * 1000f).roundToLong(), it.speaker) }
        } finally {
            engine.release()
        }
    }

    private fun createEngine(r: DiarizeRequest): OfflineSpeakerDiarization {
        val config = OfflineSpeakerDiarizationConfig(
            segmentation = OfflineSpeakerSegmentationModelConfig(
                pyannote = OfflineSpeakerSegmentationPyannoteModelConfig(model = r.segmentationModel),
                numThreads = r.threads,
                debug = false,
                provider = PROVIDER,
            ),
            embedding = SpeakerEmbeddingExtractorConfig(model = r.embeddingModel, numThreads = r.threads, debug = false, provider = PROVIDER),
            clustering = FastClusteringConfig(numClusters = r.numClusters, threshold = r.threshold, computeConfidence = false),
            minDurationOn = r.minDurationOnSec,
            minDurationOff = r.minDurationOffSec,
        )
        return OfflineSpeakerDiarization(null, config)
    }

    /** Saves windowed speaker embeddings so clustering can be re-run later without decoding or embedding again. */
    private fun saveEmbeddings(r: DiarizeRequest, samples: FloatArray, isCancelled: () -> Boolean) {
        val extractor = SpeakerEmbeddingExtractor(
            null,
            SpeakerEmbeddingExtractorConfig(model = r.embeddingModel, numThreads = r.threads, debug = false, provider = PROVIDER),
        )
        try {
            EmbeddingCache.extract(samples, r.embeddingModel, extractor, File(r.embeddingCachePath), isCancelled) {}
        } finally {
            extractor.release()
        }
    }

    /** Decodes the whole file into one array sized from the duration (+ a short zero tail); enforces the length limit on duration and on actual samples. */
    private fun decodeAll(r: DiarizeRequest, isCancelled: () -> Boolean, onProgress: (Float) -> Unit): FloatArray {
        val decoder = try {
            AudioDecoder(r.audioPath)
        } catch (e: DecodeException) {
            throw decodeFailed(e)
        }
        decoder.use {
            val durationMs = maxOf(r.durationMs, it.durationMs)
            if (durationMs > MAX_DURATION_MIN * 60_000L) throw tooLong(MAX_DURATION_MIN)
            var buffer = FloatArray((durationMs * AudioDecoder.TARGET_RATE / 1000L).toInt() + TAIL_SLACK)
            var length = 0
            val block = FloatArray(AudioDecoder.BLOCK_HINT)
            try {
                while (true) {
                    if (isCancelled()) throw CancellationException("Cancelled")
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
}

/**
 * sherpa-onnx's JNI looks up `invoke(IIJ)Ljava/lang/Integer;` on the callback object. A Kotlin lambda is compiled
 * (invokedynamic) without that primitive-typed method, which aborts the process; a named class overriding Function3
 * with Int/Long parameters does have it. Returns 1 to stop processing when cancelled.
 */
private class CancelCallback(
    private val isCancelled: () -> Boolean,
    private val onProgress: (processedChunks: Int, totalChunks: Int) -> Unit,
) : (Int, Int, Long) -> Int {
    override fun invoke(processed: Int, total: Int, arg: Long): Int {
        onProgress(processed, total)
        return if (isCancelled()) 1 else 0
    }
}
