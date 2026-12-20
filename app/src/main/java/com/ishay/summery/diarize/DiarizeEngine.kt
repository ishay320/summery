package com.ishay.summery.diarize

import com.ishay.summery.domain.SpeakerStage
import com.ishay.summery.transcribe.AudioDecoder
import com.ishay.summery.transcribe.DecodeException
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import java.io.File
import java.util.concurrent.CancellationException

/**
 * Decode + speaker embeddings. Plain code (no Hilt, no coroutines): it runs inside the isolated ":diarize" process
 * ([DiarizeProcessService]), where the whole signal (~230 MB/hour as 16 kHz float, ~384 MB at the limit) lives in that
 * process's own heap. Cancellation = [isCancelled] polled while decoding and per embedded window. The result is the
 * embedding cache file; clustering happens in the app process.
 */
internal object DiarizeEngine {
    const val MAX_DURATION_MIN = 100
    private const val MAX_SAMPLES = MAX_DURATION_MIN * 60 * AudioDecoder.TARGET_RATE
    private const val TAIL_SLACK = 2 * AudioDecoder.TARGET_RATE
    private const val PROVIDER = "cpu"
    /** A window is embedded when at least this share of it is covered by transcript speech. */
    private const val SPEECH_MIN = 0.5f

    /** [progress] gets (stage, fraction within the stage, force-publish). Throws [CancellationException] when cancelled. */
    fun run(
        request: DiarizeRequest,
        isCancelled: () -> Boolean,
        progress: (SpeakerStage, Float, Boolean) -> Unit,
    ) {
        progress(SpeakerStage.DECODING, 0f, true)
        val samples = decodeAll(request, isCancelled) { progress(SpeakerStage.DECODING, it, false) }
        progress(SpeakerStage.ANALYZING, 0f, true)
        embedSpeechWindows(request, samples, isCancelled) { progress(SpeakerStage.ANALYZING, it, false) }
    }

    /** Embeds the speech windows of [samples] and writes them to the embedding cache of [r]. */
    private fun embedSpeechWindows(r: DiarizeRequest, samples: FloatArray, isCancelled: () -> Boolean, onProgress: (Float) -> Unit) {
        val grid = EmbeddingCache.gridStartsMs(samples.size)
        val speech = SpeakerClustering.speechFraction(grid, SpeakerClustering.WINDOW_MS, r.segmentStartsMs, r.segmentEndsMs)
        val voiced = grid.filterIndexed { i, _ -> speech[i] >= SPEECH_MIN }.toLongArray()
        val extractor = SpeakerEmbeddingExtractor(
            null,
            SpeakerEmbeddingExtractorConfig(model = r.embeddingModel, numThreads = r.threads, debug = false, provider = PROVIDER),
        )
        try {
            EmbeddingCache.extract(
                samples,
                r.embeddingModel,
                EmbeddingCache.fingerprint(r.segmentStartsMs, r.segmentEndsMs),
                voiced,
                extractor,
                File(r.embeddingCachePath),
                isCancelled,
                onProgress,
            )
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
