package com.ishay.summery.whisper

/**
 * JNI surface. Both native variants (`whisper`, `whisper_v8fp16_va`) export identical symbols; exactly
 * one is loaded per process. Names here are referenced from jni.cpp and kept by consumer-rules.pro.
 */
internal object WhisperNative {
    const val RESULT_CANCELLED = -1000

    private var loadedVariant: String? = null

    @Synchronized
    fun ensureLoaded(): String {
        loadedVariant?.let { return it }
        val candidates = if (CpuInfo.supportsFp16Dot) listOf("whisper_v8fp16_va", "whisper") else listOf("whisper")
        var failure: UnsatisfiedLinkError? = null
        for (name in candidates) {
            try {
                System.loadLibrary(name)
                loadedVariant = name
                return name
            } catch (e: UnsatisfiedLinkError) {
                failure = e
            }
        }
        throw IllegalStateException("Cannot load native whisper library", failure)
    }

    /** Called from native code on the transcribing thread. */
    class Callbacks(
        private val segmentSink: (startMs: Long, endMs: Long, text: String) -> Unit,
        private val cancelled: () -> Boolean,
    ) {
        fun onSegment(startMs: Long, endMs: Long, utf8Text: ByteArray) {
            val text = String(utf8Text, Charsets.UTF_8).trim()
            if (text.isNotEmpty()) segmentSink(startMs, endMs, text)
        }

        fun pollCancelled(): Boolean = cancelled()
    }

    /** Returns the whisper_context pointer, or 0 on failure. */
    @JvmStatic external fun nativeInit(modelPathUtf8: ByteArray): Long

    @JvmStatic external fun nativeFree(ptr: Long)

    @JvmStatic external fun nativeSystemInfo(): String

    /** Returns 0 on success, [RESULT_CANCELLED] when aborted, another non-zero code on failure. */
    @JvmStatic external fun nativeTranscribe(
        ptr: Long,
        samples: FloatArray,
        offsetMs: Long,
        languageUtf8: ByteArray,
        threads: Int,
        beamSize: Int,
        initialPromptUtf8: ByteArray?,
        useContext: Boolean,
        callbacks: Callbacks,
    ): Int
}
