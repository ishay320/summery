package com.ishay.summery.whisper

/** One decoded text segment. Timestamps are milliseconds, already shifted by the caller's `offsetMs`. */
data class WhisperSegment(val startMs: Long, val endMs: Long, val text: String)

/**
 * @param language ISO code passed to whisper (`"he"` for Hebrew); `"auto"` lets whisper detect it.
 * @param threads CPU threads for inference; 0 = [WhisperContext.recommendedThreads].
 * @param beamSize 0 or 1 = greedy decoding, larger values use beam search (slower).
 * @param initialPrompt optional text (e.g. a glossary) fed to the decoder as prior context.
 * @param useContext when true, text decoded earlier in the same call conditions later 30 s windows
 *  (whisper's `no_context = false`); each [WhisperContext.transcribe] call starts fresh either way.
 */
class WhisperParams(
    val language: String = "he",
    val threads: Int = 0,
    val beamSize: Int = 1,
    val initialPrompt: String? = null,
    val useContext: Boolean = false,
)
