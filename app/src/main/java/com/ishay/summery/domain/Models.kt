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
    /** Short AI-written description shown under the title and used for search; null = none. Never replaces [title]. */
    val subtitle: String? = null,
    /** Absolute path of the audio file inside app-private storage. */
    val audioPath: String,
    val source: RecordingSource,
    val durationMs: Long,
    val createdAt: Long,
    val transcriptStatus: StageStatus = StageStatus.NONE,
    /** 0f..1f while transcriptStatus == RUNNING. */
    val transcriptProgress: Float = 0f,
    val summaryStatus: StageStatus = StageStatus.NONE,
    /** Speaker identification (diarization) stage. */
    val speakersStatus: StageStatus = StageStatus.NONE,
    /** Speakers to find for this recording: 0 = detect automatically, >0 = exactly this many. */
    val numSpeakers: Int = 0,
    /** Preset used / to use for the summary. Null = settings.defaultPresetId. */
    val presetId: String? = null,
    /** Last failure message (either stage), null when healthy. */
    val error: String? = null,
)

data class Segment(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    /** 0-based speaker index from diarization, null = not identified. */
    val speaker: Int? = null,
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

/** Which pipeline stage a downloadable model file belongs to. */
enum class ModelKind { WHISPER, SPEAKER_SEGMENTATION, SPEAKER_EMBEDDING, ASR_ZIPFORMER }

/** Speech-to-text engine used for transcription. */
enum class TranscriptionEngine { WHISPER, ZIPFORMER_HE }

/** One file of a multi-file model (e.g. the three zipformer parts + tokens). */
data class ModelFile(val name: String, val url: String, val sizeBytes: Long, val sha256: String?)

data class ModelSpec(
    val id: String,
    val label: String,
    val description: String,
    val url: String,
    val sizeBytes: Long,
    /** Lower-case hex SHA-256, null = skip verification (custom models). */
    val sha256: String?,
    val minRamMb: Int,
    val kind: ModelKind = ModelKind.WHISPER,
    /**
     * Non-empty = multi-file model: every file is downloaded (in order, each verified) into the directory
     * `models/<id>/`, and [ModelManager.pathOf] returns that DIRECTORY. [url]/[sha256] then describe the first file and
     * [sizeBytes] is the sum of all files.
     */
    val files: List<ModelFile> = emptyList(),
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

/** Speaker identification (diarization) with sherpa-onnx: pyannote segmentation + speaker embedding + clustering. */
data class DiarizationSettings(
    val enabled: Boolean = false,
    /** Run automatically after transcription (when enabled and both models are installed). */
    val autoRun: Boolean = true,
    /** Only the ivrit.ai pyannote 3.1 pipeline models are offered: pyannote segmentation 3.0 + wespeaker ResNet34-LM. */
    val segmentationModelId: String? = "dia-seg-pyannote3",
    val embeddingModelId: String? = "dia-emb-wespeaker-resnet34-lm",
    /** Clustering distance threshold (auto mode). Higher = fewer speakers (more merging). */
    val clusterThreshold: Float = 0.3f,
    /** Ignore speech turns shorter than this (seconds). */
    val minDurationOnSec: Float = 0.2f,
    /** Merge gaps between turns of the same speaker shorter than this (seconds). */
    val minDurationOffSec: Float = 0.0f,
    /** 0 = auto. */
    val threads: Int = 0,
    /** Prefix transcript lines with speaker names when summarizing / chatting. */
    val labelsInSummary: Boolean = true,
)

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
    val diarization: DiarizationSettings = DiarizationSettings(),
    /**
     * Try the GPU (Vulkan) for whisper; any failure silently falls back to CPU and is remembered (see WhisperAcceleration).
     * Off by default: on Adreno 730 the working GPU path is not faster than the CPU; use the benchmark before enabling.
     */
    val whisperUseGpu: Boolean = false,
    /** Which ASR engine transcribes (default: the fast Hebrew zipformer). ZIPFORMER_HE needs the model in [zipformerModelId] (sherpa-onnx, CPU, much faster). */
    val transcriptionEngine: TranscriptionEngine = TranscriptionEngine.ZIPFORMER_HE,
    val zipformerModelId: String? = null,
    /** Transcribe live while recording (needs the Zipformer engine + its model). The transcript is ready when recording stops. */
    val liveTranscribe: Boolean = false,
    /** After a summary is created, ask the LLM for a short subtitle (shown under the title, searchable). */
    val autoSubtitle: Boolean = true,
)

/** Live transcript shown while recording. [lines] are finished segments (recording timeline), [partial] the current unfinished text. */
data class LiveTranscriptState(
    val active: Boolean = false,
    val lines: List<Segment> = emptyList(),
    val partial: String = "",
)

data class AccelerationStatus(
    /** True when this build contains the Vulkan backend library. */
    val gpuInBuild: Boolean,
    /** Backend used by the last model load: e.g. "GPU: Vulkan (Xclipse 920)" or "CPU". Null = never loaded. */
    val lastBackend: String?,
    /** Non-null when GPU was disabled automatically after a failure/crash; human-readable reason. */
    val gpuDisabledReason: String?,
)

data class AccelerationBenchmark(
    val cpuMs: Long?,
    val gpuMs: Long?,
    /** Message when the GPU path failed to load/run. */
    val gpuError: String?,
)

enum class SpeakerStage { DECODING, ANALYZING, GROUPING, SAVING }

/** Live progress of speaker identification for one recording. [fraction] 0f..1f over the whole job. */
data class SpeakerProgressState(val stage: SpeakerStage, val fraction: Float, val startedAtMs: Long = 0L)

sealed interface RecorderState {
    data object Idle : RecorderState
    data class Recording(val elapsedMs: Long, val paused: Boolean) : RecorderState
    data class Error(val message: String) : RecorderState
}

object WorkKeys {
    const val RECORDING_ID = "recordingId"
    const val PRESET_ID = "presetId"
}

// ------------------------------------------------------------------ tasks (voice + AI task management)

enum class TaskStatus { OPEN, DONE }

/** Checklist item of a [Task]. [id] is 0 until stored. */
data class Subtask(
    val id: Long = 0,
    val title: String,
    val done: Boolean = false,
)

data class Task(
    val id: Long = 0,
    val title: String,
    /** "Details" free text. */
    val notes: String? = null,
    val status: TaskStatus = TaskStatus.OPEN,
    val createdAt: Long,
    val updatedAt: Long,
    /** Set when status becomes DONE, cleared when reopened. */
    val completedAt: Long? = null,
    /** Target date AND time, epoch ms (local time zone when shown); null = no target. */
    val dueAt: Long? = null,
    /** Ordered checklist; repository loads and stores it with the task. */
    val subtasks: List<Subtask> = emptyList(),
    /** Recording this task was created from (summary -> tasks); null otherwise. Set null if the recording is deleted. */
    val sourceRecordingId: Long? = null,
    /** Id in a remote task service (Google Tasks, later). Null = local only. Nothing writes it yet; kept so sync needs no re-model. */
    val externalId: String? = null,
)

/** A task proposed by the AI from a summary, not yet stored. The user reviews/edits drafts before they become [Task]s. */
data class TaskDraft(
    val title: String,
    val notes: String? = null,
    val dueAt: Long? = null,
    val subtasks: List<String> = emptyList(),
)

/** What the AI decided to do with a spoken command. Ids refer to [Task.id] of tasks the model was shown. */
sealed interface TaskCommand {
    data class Create(
        val title: String,
        val notes: String? = null,
        val dueAt: Long? = null,
        val subtasks: List<String> = emptyList(),
    ) : TaskCommand
    data class Complete(val ids: List<Long>) : TaskCommand
    data class Delete(val ids: List<Long>) : TaskCommand
    /** Replaces [ids] (>= 2) with one new task; subtasks of the originals are not carried over unless listed here. */
    data class Merge(
        val ids: List<Long>,
        val title: String,
        val notes: String? = null,
        val dueAt: Long? = null,
        val subtasks: List<String> = emptyList(),
    ) : TaskCommand
    /** Command was unclear or referred to nothing; [message] is shown to the user as is. */
    data class Clarify(val message: String) : TaskCommand
}

/** Result of running one spoken command. [summary] is a short user-readable sentence in the command's language. */
data class TaskCommandOutcome(val summary: String, val changed: Boolean, val canUndo: Boolean)

sealed interface VoiceCommandState {
    data object Idle : VoiceCommandState
    data class Listening(val elapsedMs: Long) : VoiceCommandState
    data object Transcribing : VoiceCommandState
    data class Thinking(val heard: String) : VoiceCommandState
    data class Done(val heard: String, val outcome: TaskCommandOutcome) : VoiceCommandState
    /** [message] is user-readable. */
    data class Error(val message: String) : VoiceCommandState
}
