package com.ishay.summery.domain

import kotlinx.coroutines.flow.StateFlow

sealed interface DictationState {
    data object Idle : DictationState
    data class Listening(val elapsedMs: Long) : DictationState
    data object Transcribing : DictationState
    data class Done(val text: String) : DictationState
    /** [message] is user-readable. */
    data class Error(val message: String) : DictationState
}

/**
 * Impl: transcribe slice. Tap-to-start / tap-to-stop dictation for notes with the on-device engine via [VoiceTranscriber].
 * Max 120 s (auto-stops and transcribes). Audio is never stored or sent anywhere. Refuses (Error) when RECORD_AUDIO is
 * missing or [RecorderController] is recording.
 */
interface Dictation {
    val state: StateFlow<DictationState>
    fun start()
    /** Ends capture and transcribes; empty result -> Error with a 'nothing heard' message. */
    fun stop()
    fun cancel()
    /** Back to Idle from Done/Error. */
    fun consume()
}
