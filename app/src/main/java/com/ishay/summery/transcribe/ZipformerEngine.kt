package com.ishay.summery.transcribe

import android.util.Log
import com.ishay.summery.domain.Segment
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.File

/**
 * ivrit.ai Zipformer-2 (streaming transducer, int8) through sherpa-onnx, CPU only.
 * One [OnlineRecognizer] per job, one stream per window. No Kotlin lambdas are handed to sherpa.
 * Blocking; call from the job's single whisper/ASR thread only.
 */
internal class ZipformerEngine private constructor(private val recognizer: OnlineRecognizer) {

    private val tailPad = FloatArray(TAIL_PAD_SAMPLES)

    /** Appends the window's segments (file timeline) to [out]. Returns early (partial/empty) when cancelled. */
    fun decode(window: SpeechWindow, isCancelled: () -> Boolean, out: MutableList<Segment>) {
        val stream = recognizer.createStream("")
        try {
            stream.acceptWaveform(window.samples, SAMPLE_RATE)
            // The last 1.28 s chunk is only emitted once enough right context exists.
            stream.acceptWaveform(tailPad, SAMPLE_RATE)
            stream.inputFinished()
            while (recognizer.isReady(stream)) {
                if (isCancelled()) return
                recognizer.decode(stream)
            }
            val r = recognizer.getResult(stream)
            val windowEnd = window.offsetMs + window.durationMs
            out += TokenSegmenter.split(r.tokens.asList(), r.timestamps, r.text, window.offsetMs, windowEnd)
        } finally {
            stream.release()
        }
    }

    fun release() {
        try {
            recognizer.release()
        } catch (e: Exception) {
            Log.w(TAG, "Releasing recognizer failed", e)
        }
    }

    companion object {
        private const val TAG = "Asr"
        const val SAMPLE_RATE = 16_000
        const val TAIL_PAD_SAMPLES = SAMPLE_RATE * 3 / 2

        const val ENCODER = "encoder.int8.onnx"
        const val DECODER = "decoder.int8.onnx"
        const val JOINER = "joiner.int8.onnx"
        const val TOKENS = "tokens.txt"

        fun filesPresent(dir: File): Boolean =
            dir.isDirectory && listOf(ENCODER, DECODER, JOINER, TOKENS).all { File(dir, it).isFile }

        fun create(dir: File, threads: Int): ZipformerEngine =
            ZipformerEngine(createRecognizer(dir, threads, endpointDetection = false))

        /** int8 CPU recognizer. [endpointDetection] uses sherpa's default endpoint rules (2.4 s / 1.2 s trailing silence, 20 s utterance). */
        fun createRecognizer(dir: File, threads: Int, endpointDetection: Boolean): OnlineRecognizer {
            val config = OnlineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = File(dir, ENCODER).absolutePath,
                        decoder = File(dir, DECODER).absolutePath,
                        joiner = File(dir, JOINER).absolutePath,
                    ),
                    tokens = File(dir, TOKENS).absolutePath,
                    numThreads = threads,
                    provider = "cpu",
                    modelType = "zipformer2",
                ),
                decodingMethod = "greedy_search",
                enableEndpoint = endpointDetection,
            )
            return OnlineRecognizer(assetManager = null, config = config)
        }
    }
}
