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
class WhisperContext private constructor(
    private var ptr: Long,
    private val bindings: WhisperBindings,
    /** `"CPU"`, or `"Vulkan0: <device name>"` for a context created with a verified GPU backend. */
    val backendName: String,
) : AutoCloseable {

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

            val callbacks = NativeCallbacks(
                segmentSink = { start, end, text -> onSegment(WhisperSegment(start, end, text)) },
                cancelled = { closing || isCancelled() },
            )
            val threads = if (params.threads > 0) params.threads else recommendedThreads()
            val result = bindings.nativeTranscribe(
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
                NATIVE_RESULT_CANCELLED -> throw CancellationException("Transcription cancelled")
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
                bindings.nativeFree(handle)
            }
        }
    }

    companion object {
        /**
         * Loads a GGML model file.
         *
         * With [useGpu] false: uses the ARMv8.2 fp16/dot-product native build when /proc/cpuinfo lists the
         * needed features, otherwise the baseline build.
         *
         * With [useGpu] true: loads the `whisper_vulkan` library and requires whisper.cpp to run the model on
         * the Vulkan device; there is no silent CPU fallback.
         *
         * @throws GpuUnavailableException (an [IllegalStateException]) for ANY GPU failure: library missing,
         *  no Vulkan device, init failure, or the Vulkan backend not being the one selected. Driver crashes
         *  (SIGSEGV) cannot be caught here; guard the call in the caller.
         * @throws IllegalStateException if the model file or the CPU native library cannot be loaded.
         */
        fun create(modelPath: String, useGpu: Boolean = false): WhisperContext {
            check(File(modelPath).isFile) { "Model file not found: $modelPath" }
            return if (useGpu) createGpu(modelPath) else createCpu(modelPath)
        }

        private fun createCpu(modelPath: String): WhisperContext {
            try {
                WhisperNative.ensureLoaded()
            } catch (e: UnsatisfiedLinkError) {
                throw IllegalStateException("Cannot load native whisper library", e)
            }
            val info = arrayOfNulls<String>(1)
            val handle = WhisperNative.nativeInit(modelPath.toByteArray(Charsets.UTF_8), false, info)
            check(handle != 0L) { "Failed to load whisper model: $modelPath (${info[0]})" }
            return WhisperContext(handle, WhisperNative, info[0] ?: "CPU")
        }

        private fun createGpu(modelPath: String): WhisperContext {
            val info = arrayOfNulls<String>(1)
            val handle = try {
                WhisperNativeVk.ensureLoaded()
                WhisperNativeVk.nativeInit(modelPath.toByteArray(Charsets.UTF_8), true, info)
            } catch (e: LinkageError) {
                throw GpuUnavailableException("Vulkan native library unavailable: ${e.message}", e)
            } catch (e: RuntimeException) {
                throw GpuUnavailableException("GPU initialisation failed: ${e.message}", e)
            }
            if (handle == 0L) {
                throw GpuUnavailableException("GPU backend unavailable: ${info[0] ?: "unknown error"}")
            }
            return WhisperContext(handle, WhisperNativeVk, info[0] ?: "Vulkan")
        }

        fun systemInfo(): String {
            WhisperNative.ensureLoaded()
            return WhisperNative.nativeSystemInfo()
        }

        /** Number of performance cores by max frequency (all cores if homogeneous), clamped to 2..8. */
        fun recommendedThreads(): Int = CpuInfo.performanceCoreCount.coerceIn(2, 8)
    }
}

/**
 * Runs a short decode of low-level noise (1.5 s; whisper rejects inputs of about 1 s or less) to prove the
 * backend actually executes, e.g. right after a GPU load. Returns false on any exception, including a failed
 * or cancelled decode. A crash inside a graphics driver still kills the process and cannot be caught.
 */
fun WhisperContext.selfTest(): Boolean {
    val samples = FloatArray(24_000)
    var seed = 12345
    for (i in samples.indices) {
        seed = seed * 1103515245 + 12345
        samples[i] = ((seed ushr 16) and 0x7fff) / 32768f * 0.02f - 0.01f
    }
    return try {
        transcribe(samples, 0L, WhisperParams(), { false }, { })
        true
    } catch (_: Exception) {
        false
    }
}
