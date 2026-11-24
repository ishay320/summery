package com.ishay.summery.domain

/**
 * Shared domain types. CONTRACT FILE: owned by the manager. Workers MUST NOT edit it;
 * if something is missing, message the manager (or work around it inside your own package).
 */

enum class RecordingSource { MIC, IMPORT }

enum class StageStatus { NONE, QUEUED, RUNNING, DONE, FAILED }

data class Recording(
    val id: Long = 0,
    val title: String,
    /** Absolute path of the audio file inside app-private storage. */
    val audioPath: String,
    val source: RecordingSource,
    val durationMs: Long,
    val createdAt: Long,
    val transcriptStatus: StageStatus = StageStatus.NONE,
    /** 0f..1f while transcriptStatus == RUNNING. */
    val transcriptProgress: Float = 0f,
    val summaryStatus: StageStatus = StageStatus.NONE,
    /** Preset used / to use for the summary. Null = settings.defaultPresetId. */
    val presetId: String? = null,
    /** Last failure message (either stage), null when healthy. */
    val error: String? = null,
)

data class Segment(
    val startMs: Long,
    val endMs: Long,
    val text: String,
)

data class Transcript(
    val recordingId: Long,
    val modelId: String,
    val language: String,
    val segments: List<Segment>,
) {
    val fullText: String get() = segments.joinToString("\n") { it.text.trim() }
}

data class Summary(
    val recordingId: Long,
    /** Markdown produced by the LLM. */
    val markdown: String,
    val provider: ProviderType,
    val model: String,
    val presetId: String,
    val createdAt: Long,
)

// ---------------------------------------------------------------- whisper models

data class ModelSpec(
    val id: String,
    val label: String,
    val description: String,
    val url: String,
    val sizeBytes: Long,
    /** Lower-case hex SHA-256, null = skip verification (custom models). */
    val sha256: String?,
    val minRamMb: Int,
)

data class InstalledModel(
    val id: String,
    val path: String,
    val sizeBytes: Long,
)

enum class DownloadStatus { IDLE, QUEUED, DOWNLOADING, VERIFYING, DONE, FAILED }

data class DownloadState(
    val modelId: String,
    val status: DownloadStatus,
    val downloadedBytes: Long = 0,
    val totalBytes: Long = 0,
    val error: String? = null,
)

// ---------------------------------------------------------------- summarization

enum class ProviderType { GEMINI, OPENAI_COMPATIBLE, ANTHROPIC }

data class ProviderConfig(
    val type: ProviderType = ProviderType.GEMINI,
    /** Only used by OPENAI_COMPATIBLE (OpenAI, OpenRouter, Ollama/LM Studio on LAN...). Empty = provider default. */
    val baseUrl: String = "",
    /** Model id as the provider names it. Empty = not chosen yet. */
    val model: String = "",
)

/** User-editable price list; provider prices churn, so nothing is hardcoded as truth. */
data class ModelPrice(
    val provider: ProviderType,
    val model: String,
    val inputUsdPerMillion: Double,
    val outputUsdPerMillion: Double,
)

/** One LLM call, feeds the cost meter. */
data class UsageRecord(
    val id: Long = 0,
    val recordingId: Long?,
    val provider: ProviderType,
    val model: String,
    val inputTokens: Long,
    val outputTokens: Long,
    /** Computed at write time from ModelPrice; null if no price was configured. */
    val costUsd: Double?,
    val createdAt: Long,
)

data class UsageTotals(
    val calls: Int,
    val inputTokens: Long,
    val outputTokens: Long,
    val costUsd: Double,
    /** True when at least one call had no configured price (total is a lower bound). */
    val hasUnpricedCalls: Boolean,
)

/**
 * Prompt preset. [prompt] is the full instruction text and may contain placeholders:
 * {{transcript}} {{title}} {{date}} {{duration}} {{language}}
 * If {{transcript}} is absent the transcript is appended after the prompt.
 */
data class PromptPreset(
    val id: String,
    val name: String,
    val prompt: String,
    val builtIn: Boolean,
)

// ---------------------------------------------------------------- settings

data class AppSettings(
    // transcription
    val activeModelId: String? = null,
    val wifiOnlyDownloads: Boolean = true,
    /** 0 = auto (performance-core count). */
    val whisperThreads: Int = 0,
    val language: String = "he",
    /** Free text names/jargon fed to whisper as initial prompt. */
    val glossary: String = "",
    // import
    /** SAF tree uri of a folder (e.g. the dialer's call-recording folder) to auto-import from; null = off. */
    val watchedFolderUri: String? = null,
    // summarization
    val provider: ProviderConfig = ProviderConfig(),
    val defaultPresetId: String = "meeting",
    val prices: List<ModelPrice> = emptyList(),
    // auto pipeline
    val autoTranscribe: Boolean = true,
    val autoSummarize: Boolean = true,
    val notifyOnDone: Boolean = true,
    val transcribeOnlyWhileCharging: Boolean = false,
    /** Privacy: delete the audio file once transcript exists. */
    val deleteAudioAfterTranscribe: Boolean = false,
)

sealed interface RecorderState {
    data object Idle : RecorderState
    data class Recording(val elapsedMs: Long, val paused: Boolean) : RecorderState
    data class Error(val message: String) : RecorderState
}

object WorkKeys {
    const val RECORDING_ID = "recordingId"
    const val PRESET_ID = "presetId"
}
