package com.ishay.summery.whisper

internal const val NATIVE_RESULT_CANCELLED = -1000

/**
 * JNI surface shared by the CPU libraries ([WhisperNative]) and the Vulkan library ([WhisperNativeVk]).
 * Each native library exports its JNI symbols for exactly one of the two holder classes, so both can be
 * loaded in one process. The holder class names are referenced from jni.cpp (WHISPER_JNI_CLASS) and kept by
 * consumer-rules.pro.
 */
internal interface WhisperBindings {
    /** @throws UnsatisfiedLinkError if no native library can be loaded. */
    fun ensureLoaded()

    /**
     * Returns the whisper_context pointer, or 0 on failure. `info[0]` receives the backend label on success
     * ("CPU" or "Vulkan0: <device>") or an error message on failure. With [useGpu], success means the GPU
     * backend was verified to be the one selected.
     */
    fun nativeInit(modelPathUtf8: ByteArray, useGpu: Boolean, info: Array<String?>): Long

    fun nativeFree(ptr: Long)

    fun nativeSystemInfo(): String

    /** Returns 0 on success, [NATIVE_RESULT_CANCELLED] when aborted, another non-zero code on failure. */
    fun nativeTranscribe(
        ptr: Long,
        samples: FloatArray,
        offsetMs: Long,
        languageUtf8: ByteArray,
        threads: Int,
        beamSize: Int,
        initialPromptUtf8: ByteArray?,
        useContext: Boolean,
        callbacks: NativeCallbacks,
    ): Int
}

/** Called from native code on the transcribing thread. */
internal class NativeCallbacks(
    private val segmentSink: (startMs: Long, endMs: Long, text: String) -> Unit,
    private val cancelled: () -> Boolean,
) {
    fun onSegment(startMs: Long, endMs: Long, utf8Text: ByteArray) {
        val text = String(utf8Text, Charsets.UTF_8).trim()
        if (text.isNotEmpty()) segmentSink(startMs, endMs, text)
    }

    fun pollCancelled(): Boolean = cancelled()
}

/** CPU-only libraries: `whisper_v8fp16_va` when the CPU supports it, else `whisper`. */
internal object WhisperNative : WhisperBindings {
    private var loaded = false

    @Synchronized
    override fun ensureLoaded() {
        if (loaded) return
        val candidates = if (CpuInfo.supportsFp16Dot) listOf("whisper_v8fp16_va", "whisper") else listOf("whisper")
        var failure: UnsatisfiedLinkError? = null
        for (name in candidates) {
            try {
                System.loadLibrary(name)
                loaded = true
                return
            } catch (e: UnsatisfiedLinkError) {
                failure = e
            }
        }
        throw failure ?: UnsatisfiedLinkError("Cannot load native whisper library")
    }

    external override fun nativeInit(modelPathUtf8: ByteArray, useGpu: Boolean, info: Array<String?>): Long

    external override fun nativeFree(ptr: Long)

    external override fun nativeSystemInfo(): String

    external override fun nativeTranscribe(
        ptr: Long,
        samples: FloatArray,
        offsetMs: Long,
        languageUtf8: ByteArray,
        threads: Int,
        beamSize: Int,
        initialPromptUtf8: ByteArray?,
        useContext: Boolean,
        callbacks: NativeCallbacks,
    ): Int
}

/** The `whisper_vulkan` library (CPU + Vulkan backends). Loading it does not touch Vulkan. */
internal object WhisperNativeVk : WhisperBindings {
    private var loaded = false

    @Synchronized
    override fun ensureLoaded() {
        if (loaded) return
        System.loadLibrary("whisper_vulkan")
        loaded = true
    }

    external override fun nativeInit(modelPathUtf8: ByteArray, useGpu: Boolean, info: Array<String?>): Long

    external override fun nativeFree(ptr: Long)

    external override fun nativeSystemInfo(): String

    external override fun nativeTranscribe(
        ptr: Long,
        samples: FloatArray,
        offsetMs: Long,
        languageUtf8: ByteArray,
        threads: Int,
        beamSize: Int,
        initialPromptUtf8: ByteArray?,
        useContext: Boolean,
        callbacks: NativeCallbacks,
    ): Int
}
