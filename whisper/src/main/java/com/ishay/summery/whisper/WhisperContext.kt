package com.ishay.summery.whisper

import java.io.File
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.coroutines.cancellation.CancellationException

/**
 * A loaded whisper model.
 *
 * Thread-safety: calls on one context are serialized internally, but whisper itself is not reentrant, so
 * use a context from a single thread at a time (a dedicated dispatcher). [close] may be called from any
 * other thread: it aborts a running [transcribe] and frees the model once that call has returned.
 */
class WhisperContext private constructor(private var ptr: Long) : AutoCloseable {

    private val lock = ReentrantLock()

    @Volatile
    private var closing = false

    /**
     * Blocking. [samples] = 16 kHz mono float in [-1, 1], ideally at most 30 s. Segments are delivered to
     * [onSegment] as they are decoded, with timestamps shifted by [offsetMs]. [isCancelled] is polled
     * (about every 50 ms) during decoding.
     *
     * @throws CancellationException if [isCancelled] returned true or the context was closed mid-call
     *  (segments already delivered stay valid, but the window is incomplete).
     * @throws IllegalStateException if the context is closed or whisper fails.
     */
    fun transcribe(
        samples: FloatArray,
        offsetMs: Long,
        params: WhisperParams,
        isCancelled: () -> Boolean,
        onSegment: (WhisperSegment) -> Unit,
    ) {
        check(!closing) { "WhisperContext is closed" }
        lock.withLock {
            val handle = ptr
            check(handle != 0L && !closing) { "WhisperContext is closed" }

            val callbacks = WhisperNative.Callbacks(
                segmentSink = { start, end, text -> onSegment(WhisperSegment(start, end, text)) },
                cancelled = { closing || isCancelled() },
            )
            val threads = if (params.threads > 0) params.threads else recommendedThreads()
            val result = WhisperNative.nativeTranscribe(
                ptr = handle,
                samples = samples,
                offsetMs = offsetMs,
                languageUtf8 = params.language.toByteArray(Charsets.UTF_8),
                threads = threads,
                beamSize = params.beamSize,
                initialPromptUtf8 = params.initialPrompt?.takeIf { it.isNotBlank() }?.toByteArray(Charsets.UTF_8),
                useContext = params.useContext,
                callbacks = callbacks,
            )
            when (result) {
                0 -> Unit
                WhisperNative.RESULT_CANCELLED -> throw CancellationException("Transcription cancelled")
                else -> throw IllegalStateException("whisper transcription failed (code $result)")
            }
        }
    }

    /** Frees the native model. Idempotent. Must not be called from inside a [transcribe] callback. */
    override fun close() {
        closing = true
        check(!lock.isHeldByCurrentThread) { "close() must not be called from a transcribe callback" }
        lock.withLock {
            val handle = ptr
            if (handle != 0L) {
                ptr = 0L
                WhisperNative.nativeFree(handle)
            }
        }
    }

    companion object {
        /**
         * Loads a GGML model file. Uses the ARMv8.2 fp16/dot-product native build when /proc/cpuinfo lists
         * the needed features, otherwise the baseline build.
         *
         * @throws IllegalStateException if the native library or the model cannot be loaded.
         */
        fun create(modelPath: String): WhisperContext {
            check(File(modelPath).isFile) { "Model file not found: $modelPath" }
            WhisperNative.ensureLoaded()
            val handle = WhisperNative.nativeInit(modelPath.toByteArray(Charsets.UTF_8))
            check(handle != 0L) { "Failed to load whisper model: $modelPath" }
            return WhisperContext(handle)
        }

        fun systemInfo(): String {
            WhisperNative.ensureLoaded()
            return WhisperNative.nativeSystemInfo()
        }

        /** Number of performance cores by max frequency (all cores if homogeneous), clamped to 2..8. */
        fun recommendedThreads(): Int = CpuInfo.performanceCoreCount.coerceIn(2, 8)
    }
}
