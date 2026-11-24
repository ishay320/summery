package com.ishay.summery.transcribe

import androidx.annotation.StringRes
import com.ishay.summery.R

/** Failure with a localized, user-facing message ([messageRes]); [message] is the English diagnostic. */
open class TranscribeException(
    @StringRes val messageRes: Int,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

class NoModelException : TranscribeException(R.string.tr_error_no_model, "No active whisper model is installed")

class AudioMissingException(path: String) : TranscribeException(R.string.tr_error_audio_missing, "Audio file missing: $path")

class RecordingMissingException(id: Long) : TranscribeException(R.string.tr_error_recording_missing, "Recording $id not found")

class DecodeException(message: String, cause: Throwable? = null) : TranscribeException(R.string.tr_error_decode, message, cause)

class NoZipformerModelException : TranscribeException(R.string.tr_error_no_zipformer, "Zipformer model is not installed")
