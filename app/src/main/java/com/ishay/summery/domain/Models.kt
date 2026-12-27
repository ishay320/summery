package com.ishay.summery.domain

/**
 * Shared domain types. CONTRACT FILE: owned by the manager. Workers MUST NOT edit it;
 * if something is missing, message the manager (or work around it inside your own package).
 */

/** GROUP = several recordings merged into one item (see [GroupRepository]); it has no audio file (audioPath is ""). */
enum class RecordingSource { MIC, IMPORT, GROUP }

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
    /** Original file name incl. extension when imported; null for mic recordings. */
    val sourceName: String? = null,
)

data class Segment(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    /** 0-based speaker index from diarization, null = not identified. */
    val speaker: Int? = null,
    /**
     * Start of every word of [text] (text split on single spaces), in ms on the recording timeline, when the ASR gave token times
     * (Zipformer); null otherwise or after the text was edited. Lets a segment be cut at a speaker change at word precision.
     */
    val wordStartsMs: List<Long>? = null,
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

/** A user remark that steers or corrects the summary. Applied in creation order. */
data class SummaryNote(val id: Long = 0, val recordingId: Long, val text: String, val createdAt: Long, val viaVoice: Boolean = false)

/** One generated summary, kept for history. [notesCount] = how many notes were included when it was generated. */
data class SummaryVersion(val id: Long = 0, val recordingId: Long, val markdown: String, val provider: ProviderType, val model: String, val presetId: String, val createdAt: Long, val notesCount: Int)

// ---------------------------------------------------------------- whisper models

/** Which pipeline stage a downloadable model file belongs to. */
enum class ModelKind { WHISPER, SPEAKER_EMBEDDING, ASR_ZIPFORMER }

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

/** Gemini model used when none is chosen (the built-in proxy serves this one by default). */
const val DEFAULT_GEMINI_MODEL = "gemini-3.5-flash-lite"

data class ProviderConfig(
    val type: ProviderType = ProviderType.GEMINI,
    /** Only used by OPENAI_COMPATIBLE (OpenAI, OpenRouter, Ollama/LM Studio on LAN...). Empty = provider default. */
    val baseUrl: String = "",
    /** Model id as the provider names it. Empty = not chosen yet. */
    val model: String = DEFAULT_GEMINI_MODEL,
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

/**
 * Speaker identification: transcript speech regions -> 2 s window embeddings (wespeaker ResNet34-LM, sherpa-onnx) ->
 * automatic speaker count (silhouette over k-means) -> Viterbi smoothing -> per-person registry across recordings.
 */
data class DiarizationSettings(
    val enabled: Boolean = false,
    /** Run automatically after transcription (when enabled and the embedding model is installed). */
    val autoRun: Boolean = true,
    /** The speaker embedding model: wespeaker ResNet34-LM with the global-mean metadata (the older file without it cannot tell voices apart). */
    val embeddingModelId: String? = "dia-emb-wespeaker-resnet34-lm-v2",
    /** 0 = auto. */
    val threads: Int = 0,
    /** Prefix transcript lines with speaker names when summarizing / chatting. */
    val labelsInSummary: Boolean = true,
)

/** What happens automatically to an imported recording. FULL = today's behaviour (global autoTranscribe/autoSummarize flags). */
enum class AutoProcess { FULL, TRANSCRIPT_ONLY, NONE }

data class ImportRules(
    /** 0 = off. Shorter recordings are imported but not auto-processed. */
    val minDurationSec: Int = 0,
    /** Non-empty: only recordings whose file name contains one of these (case-insensitive) are auto-processed. */
    val onlyCallers: List<String> = emptyList(),
    /** Recordings whose file name contains one of these (case-insensitive) are never auto-processed. */
    val ignoreCallers: List<String> = emptyList(),
    /** Applied to recordings that pass the rules above. */
    val processing: AutoProcess = AutoProcess.FULL,
)

/** Default [AppSettings.callNamePattern]: Hebrew Samsung call recordings, `<caller>_yyMMdd_HHmmss`. */
const val DEFAULT_CALL_NAME_PATTERN = "^הקלטת שיחה (.+?)_(\\d{6})_(\\d{6})$"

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
    /** SAF tree uris of folders to auto-import from (e.g. the dialer's call-recording folders); empty = off. */
    val watchedFolderUris: List<String> = emptyList(),
    /** Watched folder uri -> id of the tag every recording imported from that folder gets (source FOLDER). Folders without an entry add no tag. */
    val watchedFolderTags: Map<String, Long> = emptyMap(),
    /** Watched folder uri -> id of the summary preset (template) recordings imported from that folder start with ([Recording.presetId]). No entry = the default preset. */
    val watchedFolderPresets: Map<String, String> = emptyMap(),
    val importRules: ImportRules = ImportRules(),
    /**
     * Regex for call-recording file names (no extension). Group 1 is the caller; the digits of any later groups are the call start,
     * year-month-day-hour-minute-second. Blank or invalid = [DEFAULT_CALL_NAME_PATTERN].
     */
    val callNamePattern: String = DEFAULT_CALL_NAME_PATTERN,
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
    val liveTranscribe: Boolean = true,
    /** After a summary is created, ask the LLM for a short subtitle (shown under the title, searchable). */
    val autoSubtitle: Boolean = true,
    /** Editable part of the day / person summary prompt; blank = [defaultDigestTemplate]. */
    val digestDayTemplate: String = "",
    val digestPersonTemplate: String = "",
    val tasks: TaskSettings = TaskSettings(),
)

/** Where tasks live. Ids of [TaskSource]s. "local" always exists and needs no connection. */
object TaskSources {
    const val LOCAL = "local"
    const val GOOGLE = "google"
}

/** Persisted per-source connection state (DataStore). Absent key = never connected. */
data class TaskSourceConfig(
    val connected: Boolean = false,
    /** Remote lists the user chose to mirror (Google: task lists, e.g. Work, Personal). Empty until chosen. */
    val lists: List<RemoteTaskList> = emptyList(),
    /** Where new tasks of this source go; always one of [lists] (null only while [lists] is empty). */
    val defaultListId: String? = null,
    val lastSyncAt: Long? = null,
    /** User-readable message of the last failed sync, cleared on success. */
    val lastError: String? = null,
)

data class TaskSettings(
    /** Source new tasks (typed, voice, from summaries) go to by default. Falls back to LOCAL when that source is not ready. */
    val defaultSource: String = TaskSources.LOCAL,
    val sources: Map<String, TaskSourceConfig> = emptyMap(),
)

/** Where a task lives: [source] and, for non-local sources, the remote [listId] (null for LOCAL). */
data class TaskTarget(val source: String, val listId: String?)

/** A source is ready when connected with at least one mirrored list and a default list that is one of them. */
fun TaskSourceConfig.isReady(): Boolean = connected && lists.isNotEmpty() && lists.any { it.id == defaultListId }

/** Every place a task can be put right now: LOCAL first, then each ready source's lists in the stored order. */
fun AppSettings.taskTargets(): List<TaskTarget> =
    listOf(TaskTarget(TaskSources.LOCAL, null)) +
        tasks.sources.filter { (id, c) -> id != TaskSources.LOCAL && c.isReady() }
            .flatMap { (id, c) -> c.lists.map { TaskTarget(id, it.id) } }

/** Where a new task should be created right now: the default source's default list, else LOCAL. */
fun AppSettings.newTaskTarget(): TaskTarget {
    val id = tasks.defaultSource
    val config = tasks.sources[id]
    return if (id != TaskSources.LOCAL && config != null && config.isReady()) TaskTarget(id, config.defaultListId) else TaskTarget(TaskSources.LOCAL, null)
}

/**
 * Live transcript shown while recording. [lines] are finished segments (recording timeline; [Segment.speaker] = provisional live
 * speaker index or null), [partial] the current unfinished text, [speakerNames] registered names of live speakers matched to a
 * known person (index -> name; missing = default "Speaker N").
 */
data class LiveTranscriptState(
    val active: Boolean = false,
    val lines: List<Segment> = emptyList(),
    val partial: String = "",
    val speakerNames: Map<Int, String> = emptyMap(),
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

/** A SAVED person (the user named and saved its voice): [voices] exemplars in the gallery, [recordings] = recordings where it was detected. */
data class SpeakerPerson(
    val id: Long,
    val name: String,
    val seconds: Double,
    val recordings: Int,
    val voices: Int,
)

/** Gallery of a saved person for matching: unit voice exemplars (at most [SpeakerRegistry.MAX_VOICES]). */
class SpeakerProfile(val personId: Long, val name: String, val voices: List<FloatArray>)

/** Result of saving a voice. [merged] = a saved person with that name already existed and the voice was merged into it; [similarity] = cosine of the new voice to that person's gallery before merging (max over exemplars), null for a new person. */
data class SaveVoiceResult(val personId: Long, val merged: Boolean, val similarity: Float?)

/**
 * One stored speaker link of a recording (or a group's global speaker, over its parts): the saved person it is linked to, whether
 * that person holds a gallery sample taken from this speaker here, and whether the speaker has speech to save as a voice.
 */
data class SpeakerGalleryState(val personId: Long?, val personName: String?, val savedHere: Boolean, val hasVoice: Boolean)

/** One recording a saved person was detected in. [seconds] = that speaker's speech in it. */
class PersonRecording(val recordingId: Long, val title: String, val createdAt: Long, val seconds: Double)

/** Where a saved voice was taken from: a stretch of the audio of one recording. */
data class VoiceSource(val recordingId: Long, val startMs: Long, val endMs: Long)

/** The audio a saved voice sample came from: in [audioPath], the stretches ([parts], ms, in order) where that speaker talks. */
class VoiceClip(val title: String, val createdAt: Long, val audioPath: String, val durationMs: Long, val parts: List<LongRange>)

/** One gallery exemplar; [clip] is null when its source is unknown (read aloud, merged from several, recording deleted). */
class VoiceSample(val id: Long, val clip: VoiceClip?)

/**
 * Everything stored about a saved person: gallery exemplars (unit vectors with their speech seconds, and in the same order
 * their [samples]) and the recordings it appears in (newest first).
 */
class SpeakerPersonDetail(
    val person: SpeakerPerson,
    val voices: List<FloatArray>,
    val voiceSeconds: List<Double>,
    val recordings: List<PersonRecording>,
    val samples: List<VoiceSample>,
)

/** Progress of registering a voice by reading aloud. [speechSeconds] counts only detected speech. */
sealed interface EnrollState {
    data object Idle : EnrollState
    data class Recording(val speechSeconds: Float, val targetSeconds: Int) : EnrollState
    data object Processing : EnrollState
    data class Done(val personId: Long) : EnrollState
    data class Failed(val message: String) : EnrollState
}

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
    /** Id of the matching remote (child) task; null = local only / not pushed yet. */
    val externalId: String? = null,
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
    /** Target date AND time, epoch ms (local time zone when shown); null = no target. Remote services may keep only the date. */
    val dueAt: Long? = null,
    /** Ordered checklist; repository loads and stores it with the task. */
    val subtasks: List<Subtask> = emptyList(),
    /** Recording this task was created from (summary -> tasks); null otherwise. Set null if the recording is deleted. */
    val sourceRecordingId: Long? = null,
    /** Which [TaskSource] owns the task: [TaskSources.LOCAL] or a connected source id. */
    val source: String = TaskSources.LOCAL,
    /** Remote list the task lives in; set for every non-LOCAL task, null for LOCAL. */
    val listId: String? = null,
    /** Id of the matching remote task; null for local tasks and for remote-owned tasks not pushed yet. */
    val externalId: String? = null,
)

/** Sync bookkeeping of a stored task (never shown in UI). Tasks of source LOCAL are always CLEAN. */
enum class TaskSyncState {
    /** Matches the remote copy as of the last sync. */
    CLEAN,
    /** Changed locally (or never pushed) and must be pushed. */
    DIRTY,
    /** Deleted locally; row is kept hidden until the remote delete succeeded, then purged. */
    DELETED,
}

data class SyncTask(
    val task: Task,
    val state: TaskSyncState,
    /** Remote `updated` timestamp (epoch ms) seen at the last sync; null = never synced. */
    val remoteUpdatedAt: Long?,
)

data class TaskSourceState(
    val connected: Boolean = false,
    val syncing: Boolean = false,
    val lastSyncAt: Long? = null,
    /** User-readable. */
    val error: String? = null,
    /** Titles of the mirrored lists, in stored order. */
    val listTitles: List<String> = emptyList(),
)

data class RemoteTaskList(val id: String, val title: String)

data class SyncResult(val pushed: Int, val pulled: Int, val removedLocal: Int, val removedRemote: Int)

/** Step of the interactive connect flow. The UI launches [UserAction] with StartIntentSenderForResult and passes the result Intent to completeConnect. */
sealed interface ConnectStep {
    data object Connected : ConnectStep
    data class UserAction(val intentSender: android.content.IntentSender) : ConnectStep
    /** [message] is user-readable. */
    data class Failed(val message: String) : ConnectStep
}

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
