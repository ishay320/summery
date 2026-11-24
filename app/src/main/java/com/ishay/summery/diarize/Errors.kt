package com.ishay.summery.diarize

import android.content.Context
import androidx.annotation.StringRes
import com.ishay.summery.R

/** Failure with a localized, user-facing message ([messageRes] formatted with [args]); [message] is the English diagnostic. */
class DiarizeException(
    @StringRes val messageRes: Int,
    message: String,
    val args: List<Any> = emptyList(),
    cause: Throwable? = null,
) : Exception(message, cause) {
    fun localized(context: Context): String = context.getString(messageRes, *args.toTypedArray())
}

internal fun recordingMissing(id: Long) = DiarizeException(R.string.dia_error_recording_missing, "Recording $id not found")
internal fun audioMissing(path: String) = DiarizeException(R.string.dia_error_audio_missing, "Audio file missing: $path")
internal fun noTranscript() = DiarizeException(R.string.dia_error_no_transcript, "Recording has no transcript segments")
internal fun noModels() = DiarizeException(R.string.dia_error_no_models, "Segmentation/embedding model not selected")
internal fun modelsMissing() = DiarizeException(R.string.dia_error_models_missing, "Selected diarization model is not installed")
internal fun tooLong(limitMin: Int) =
    DiarizeException(R.string.dia_error_too_long, "Recording exceeds the $limitMin min limit", listOf(limitMin))
internal fun decodeFailed(cause: Throwable) = DiarizeException(R.string.dia_error_decode, "Decoding failed: ${cause.message}", cause = cause)
internal fun outOfMemory(cause: Throwable) = DiarizeException(R.string.dia_error_memory, "Out of memory", cause = cause)
internal fun engineFailed(cause: Throwable) = DiarizeException(
    R.string.dia_error_engine,
    "sherpa-onnx failed: ${cause.message}",
    listOf(cause.message ?: cause.javaClass.simpleName),
    cause,
)
