package com.ishay.summery.domain

import android.net.Uri
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Cross-slice interfaces. CONTRACT FILE: owned by the manager.
 * Each interface has exactly one implementing slice (named in the KDoc) which binds it in
 * its own Hilt module (`@Module @InstallIn(SingletonComponent::class)` in that slice's `di` file).
 * Consumers only inject the interface.
 */

// ------------------------------------------------------------------ data slice

/** Impl: data slice (Room). */
interface RecordingRepository {
    fun observeAll(): Flow<List<Recording>>
    fun observe(id: Long): Flow<Recording?>
    suspend fun get(id: Long): Recording?
    /** Returns the new id. */
    suspend fun insert(recording: Recording): Long
    suspend fun update(recording: Recording)
    suspend fun setTranscriptStatus(id: Long, status: StageStatus, progress: Float = 0f, error: String? = null)
    suspend fun setSummaryStatus(id: Long, status: StageStatus, error: String? = null)
    suspend fun setSpeakersStatus(id: Long, status: StageStatus, error: String? = null)
    /** 0 = detect automatically, >0 = exactly this many speakers. */
    suspend fun setNumSpeakers(id: Long, numSpeakers: Int)
    suspend fun rename(id: Long, title: String)
    /** Blank/null clears it. Reindexes search. */
    suspend fun setSubtitle(id: Long, subtitle: String?)
    /** Deletes row + transcript + summary + audio file. */
    suspend fun delete(id: Long)
    /** Full-text search over title, transcript and summary, without recordings that are part of a group. Empty query = observeLibrary(). */
    fun search(query: String): Flow<List<Recording>>
    /** What the library lists: all recordings except parts of a group. [observeAll] still returns parts. */
    fun observeLibrary(): Flow<List<Recording>>
}

/**
 * Impl: data slice (data/repo/GroupRepositoryImpl, table group_parts). A group is a [Recording] with source GROUP whose transcript and
 * speaker names are a stored COPY of its parts' transcripts (times shifted by the durations of the earlier parts, speakers unified).
 * The parts keep all their own data. Deleting the group row ([RecordingRepository.delete]) = "separate": parts reappear.
 */
interface GroupRepository {
    /** Parts in playback order; empty when [groupId] is not a group. Re-emits when membership or a part changes. */
    fun observeParts(groupId: Long): Flow<List<Recording>>
    suspend fun parts(groupId: Long): List<Recording>
    /** group recording id -> number of parts, for library badges. */
    fun observePartCounts(): Flow<Map<Long, Int>>
    /**
     * Creates a group from [ids] (>= 2 after expansion). An id that is a group contributes its parts; if exactly one id is a group it is
     * reused (title/presetId applied to it), other groups in [ids] are deleted. Parts are ordered as given in [ids]. Tags of the parts
     * are added to the group. Does NOT require transcripts and does not build the transcript. Returns the group id.
     */
    suspend fun merge(ids: List<Long>, title: String, presetId: String?): Long
    /**
     * Rebuilds the group's transcript and speaker names from its parts and sets durationMs, transcriptStatus (DONE when every part
     * has a DONE transcript, else NONE) and speakersStatus. Returns true when the stored text/speakers changed and a summary already
     * exists (it is stale).
     */
    suspend fun refresh(groupId: Long): Boolean
    /** Removes one part and refreshes the group. When fewer than 2 parts would remain the group is deleted; returns false then. */
    suspend fun removePart(groupId: Long, partId: Long): Boolean
    /** Deletes the group AND all its parts (audio included). */
    suspend fun deleteWithParts(groupId: Long)
    /**
     * Renames global speaker [speaker] of the group. The name is written to every part's copy of that speaker and the group is
     * refreshed. With [saveVoice] the voices of the parts that have one are saved as people under [name]; throws
     * IllegalArgumentException (nothing changed) when no part has a voice or the name is blank. Returns the first save result.
     */
    suspend fun renameSpeaker(groupId: Long, speaker: Int, name: String, saveVoice: Boolean): SaveVoiceResult?
    /**
     * Merges global speaker [from] into [into] in every part. Both get [name] (default: [into]'s custom name, else [from]'s, else
     * "Speaker N" of [into]) and the group is refreshed. With [saveVoice] their voices are first saved as the person [name];
     * IllegalArgumentException (nothing changed) when the name is blank or [from] has no stored voice.
     */
    suspend fun mergeSpeakers(groupId: Long, from: Int, into: Int, name: String?, saveVoice: Boolean = false)
    /** Gives the segment that starts at [startMs] of the group to global speaker [speaker] (in its part); see [TranscriptRepository.setSegmentSpeaker]. */
    suspend fun setSegmentSpeaker(groupId: Long, startMs: Long, speaker: Int)
    /** Max similarity of [speaker]'s voice (over its parts) to the saved person called [name]; null when none. */
    suspend fun similarityTo(groupId: Long, speaker: Int, name: String): Float?

    /**
     * Global speaker -> its state over the parts' stored links (see [SpeakerGalleryState]): the person is the first linked part's,
     * savedHere and hasVoice hold when any part's local speaker does. Re-emits when the parts' links, voices, people, group parts or
     * the group's speaker names change.
     */
    fun observeSpeakers(groupId: Long): Flow<Map<Int, SpeakerGalleryState>>
    /** Deletes the gallery samples taken from global speaker [speaker] in every part; the speaker keeps its name. Refreshes the group. */
    suspend fun removeSpeakerVoice(groupId: Long, speaker: Int)
    /** Names global speaker [speaker] in every part, linking it to the saved person of that name when there is one. Adds no sample. Refreshes the group. */
    suspend fun linkSpeaker(groupId: Long, speaker: Int, name: String)
}

/** Impl: data slice. */
interface TranscriptRepository {
    fun observe(recordingId: Long): Flow<Transcript?>
    suspend fun get(recordingId: Long): Transcript?
    /** Appends segments (transcription checkpoint). Creates the transcript row if missing. */
    suspend fun appendSegments(recordingId: Long, modelId: String, language: String, segments: List<Segment>)
    suspend fun clear(recordingId: Long)
    /** User edits to transcript text (fixing mis-hearings). */
    suspend fun updateSegmentText(recordingId: Long, startMs: Long, text: String)
    /** Sets Segment.speaker for the given segments (key = segment startMs). Segments not in the map get null. */
    suspend fun setSpeakers(recordingId: Long, speakerByStartMs: Map<Long, Int>)
    suspend fun clearSpeakers(recordingId: Long)
    /** User-chosen display names, key = speaker index. Missing key = default "Speaker N" (N = index + 1). */
    fun observeSpeakerNames(recordingId: Long): Flow<Map<Int, String>>
    suspend fun getSpeakerNames(recordingId: Long): Map<Int, String>
    /** Blank name removes the custom name. Changes only this recording's label; it never touches saved people (see [SpeakerRegistry.saveSpeaker]). */
    suspend fun renameSpeaker(recordingId: Long, speaker: Int, name: String)
    /**
     * Replaces ALL segments of the recording with [segments] (speaker per segment from [Segment.speaker]), e.g. after the
     * transcript was cut at speaker changes. Keeps the transcript row (model/language) and the speaker names; reindexes search.
     */
    suspend fun replaceSegments(recordingId: Long, segments: List<Segment>)
    /** Gives one segment (key = startMs) to [speaker]. Use `newSpeakerIndex` semantics: pass speakers.max()+1 for a new speaker. */
    suspend fun setSegmentSpeaker(recordingId: Long, startMs: Long, speaker: Int)
    /**
     * Moves every segment of [from] to [into]. Afterwards speaker indices are compacted to 0..N-1 in order of first appearance;
     * custom names follow their speakers (the name of [into] wins; [from]'s name is dropped).
     */
    suspend fun mergeSpeakers(recordingId: Long, from: Int, into: Int)
    /** Same compaction for a manual per-segment change that left a speaker without segments (call after setSegmentSpeaker). */
    suspend fun compactSpeakers(recordingId: Long)
}

/** Impl: diarize slice. In-memory live progress of the running speaker identification; null when not running. */
interface SpeakerProgress {
    fun observe(recordingId: Long): Flow<SpeakerProgressState?>
    /** Progress of every running identification, keyed by recording id (for the library list). */
    fun observeAll(): Flow<Map<Long, SpeakerProgressState>>
}

/** [createdAt] and Markdown length of one stored summary. */
data class SummaryStamp(val recordingId: Long, val createdAt: Long, val chars: Int)

/** Impl: data slice. */
interface SummaryRepository {
    fun observe(recordingId: Long): Flow<Summary?>
    suspend fun get(recordingId: Long): Summary?
    /** Stamp of every stored summary, without loading the texts. */
    fun observeStamps(): Flow<List<SummaryStamp>>
    /** Upserts the current summary and records a [SummaryVersion] with the same data. [notesCount] = notes it was generated with. */
    suspend fun save(summary: Summary, notesCount: Int = 0)
    /** Versions of the summary, newest first. Kept when the summary is cleared. */
    fun observeVersions(recordingId: Long): Flow<List<SummaryVersion>>
    /** Makes that version the current summary and reindexes search. Adds no version. */
    suspend fun restoreVersion(versionId: Long)
    suspend fun clear(recordingId: Long)
}

/** Impl: data slice. */
interface SummaryNoteRepository {
    fun observe(recordingId: Long): Flow<List<SummaryNote>>
    /** Oldest first. */
    suspend fun list(recordingId: Long): List<SummaryNote>
    /** Blank text is ignored (returns -1). Returns the new id. */
    suspend fun add(recordingId: Long, text: String, viaVoice: Boolean): Long
    suspend fun delete(id: Long)
}

/**
 * Impl: data slice (DataStore). Prompt presets: built-ins are seeded and can be reset;
 * users can edit built-ins (stored as override), create, delete custom ones.
 */
interface PromptPresetRepository {
    fun observeAll(): Flow<List<PromptPreset>>
    suspend fun get(id: String): PromptPreset?
    suspend fun upsert(preset: PromptPreset)
    /** Custom presets are removed; built-ins are reverted to the shipped text. */
    suspend fun deleteOrReset(id: String)
}

/** Impl: data slice (DataStore). */
interface SettingsRepository {
    val settings: Flow<AppSettings>
    suspend fun current(): AppSettings
    suspend fun update(transform: (AppSettings) -> AppSettings)
}

/** Impl: data slice. Records usage, computes cost from AppSettings.prices at write time. */
interface UsageRepository {
    suspend fun record(usage: UsageRecord)
    fun observeTotals(): Flow<UsageTotals>
    fun observeTotalsForRecording(recordingId: Long): Flow<UsageTotals>
    fun observeRecent(limit: Int = 50): Flow<List<UsageRecord>>
    suspend fun clear()
}

// ------------------------------------------------------------------ recording slice

/**
 * Impl: recording slice. Backed by a microphone foreground service.
 * start() MUST be called while the app has a visible activity (Android 14+ rule).
 * RECORD_AUDIO must already be granted (UI asks for it first).
 * On stop the implementation finalizes the file, inserts a Recording via RecordingRepository,
 * then calls [Pipeline.onNewRecording].
 */
interface RecorderController {
    val state: StateFlow<RecorderState>
    /** [presetId]: summary preset stored as [Recording.presetId] of the recording that this start produces; null = default preset. */
    fun start(presetId: String? = null)
    fun pause()
    fun resume()
    fun stop()
}

/**
 * Impl: recording slice. Copies the uri content into app storage, inserts a Recording, calls Pipeline.onNewRecording.
 * [folderTagId]: tag added to the new recording with source [TagSource.FOLDER] (watched folder import); null = none.
 */
interface RecordingImporter {
    /** [folderPresetId]: summary preset stored as [Recording.presetId] of the new recording (watched folder import); null = default preset. */
    suspend fun import(uri: Uri, fromWatchedFolder: Boolean = false, folderTagId: Long? = null, folderPresetId: String? = null): Long
}

// ------------------------------------------------------------------ models slice

/** Impl: models slice. */
interface ModelManager {
    /** Static catalog (ivrit.ai large-v3-turbo q5_0 / q8_0, stock small, ...). */
    val catalog: List<ModelSpec>
    fun observeInstalled(): Flow<List<InstalledModel>>
    fun observeDownloads(): Flow<Map<String, DownloadState>>
    /** Honors settings.wifiOnlyDownloads (WorkManager UNMETERED constraint). Resumable. */
    fun enqueueDownload(modelId: String)
    fun cancelDownload(modelId: String)
    suspend fun delete(modelId: String)
    /** Absolute path of an installed model by id (any kind), else null. */
    suspend fun pathOf(modelId: String): String?
    /** Path of settings.activeModelId (the WHISPER model) if installed, else null. */
    suspend fun activeModelPath(): String?
    /** Registers a user-provided ggml file/url as a custom catalog entry (no sha256). */
    suspend fun addCustom(label: String, url: String, sizeBytes: Long): ModelSpec
}

// ------------------------------------------------------------------ transcribe / summarize slices

/**
 * Impl: transcribe slice. Decodes audio -> 16k mono PCM -> VAD windows -> whisper.
 * Checkpoints segments via TranscriptRepository so it can resume; updates Recording.transcriptStatus/Progress.
 * Throws on failure (the Worker maps to FAILED + error text).
 */
interface Transcriber {
    suspend fun transcribe(recordingId: Long)
}

/**
 * Impl: diarize slice. Decodes audio, embeds the speech regions given by the transcript segments, detects the number of
 * speakers (or uses Recording.numSpeakers when > 0), assigns a speaker to each transcript segment
 * (TranscriptRepository.setSpeakers), links the speakers to people known from other recordings ([SpeakerRegistry]) and
 * updates Recording.speakersStatus. Requires a transcript and the embedding model (settings.diarization.embeddingModelId).
 * Throws on failure.
 */
interface Diarizer {
    suspend fun diarize(recordingId: Long)
}

/**
 * Impl: data slice (Room). Voices the USER saved. Detected speakers are never turned into people automatically: every detected
 * speaker of a recording keeps only its unit voice centroid and speech seconds in that recording (table speaker_links, personId null
 * until it matches or is saved). A saved person = a name + a gallery of up to [MAX_VOICES] unit exemplar centroids; the person's score
 * for a query voice is the MAX cosine over its exemplars. Saving the same name again (case-insensitive) adds the new voice to the
 * gallery: stored exemplars unlike the rest (mean cosine below 0.3, the new voice included) are dropped first, then, when over
 * [MAX_VOICES], the two closest merge, weighted by seconds. Merging two people never drops a voice. Several speakers of one
 * recording may match the same saved person when they also sound like each other.
 */
interface SpeakerRegistry {
    /**
     * Removes one gallery exemplar; the last one of a person stays (delete the person instead). With [clearName] the speaker at
     * the exemplar's source in its recording loses this person's link and name.
     */
    suspend fun removeVoice(voiceId: Long, clearName: Boolean)

    /**
     * Replaces this recording's stored speaker voices with [centroids]/[seconds] (index = speaker index; zero-second speakers are
     * skipped). Each speaker is matched to the saved person with the highest score when that score is >= [threshold]
     * (and clearly above the runner-up person); matched speakers get the person's name in this recording's speaker names.
     * With [distinctSpeakers] (the user set the number of speakers) each person goes to one speaker only, the best one.
     * Creates NO people. Returns speaker index -> person id for the matched speakers only.
     */
    suspend fun assign(
        recordingId: Long,
        centroids: List<FloatArray>,
        seconds: List<Double>,
        threshold: Float = MATCH_THRESHOLD,
        distinctSpeakers: Boolean = false,
    ): Map<Int, Long>
    /** Drops the stored speaker voices of [recordingId]. */
    suspend fun clear(recordingId: Long)

    /** Saved people, by name (case-insensitive). */
    fun observePeople(): Flow<List<SpeakerPerson>>
    /**
     * Recording id -> names of the saved people heard in it: the stored link, else a match against today's galleries by the same rule
     * as [assign] (so voices saved after a recording was processed count too). A group has the union of its parts'. Recordings with no
     * such person are absent. Nothing is written. Re-emits on changes.
     */
    fun observeRecordingVoices(): Flow<Map<Long, List<String>>>

    /**
     * Stored speaker link of each speaker of [recordingId] (a speaker without a link is absent) -> its [SpeakerGalleryState]. Re-emits
     * when links, voices, people or the recording's segments change.
     */
    fun observeRecordingSpeakers(recordingId: Long): Flow<Map<Int, SpeakerGalleryState>>
    /** Galleries of all saved people (for live matching). */
    suspend fun namedProfiles(): List<SpeakerProfile>
    /** The saved person with this name (trimmed, case-insensitive) or null (for the 'will merge' notice). */
    suspend fun findByName(name: String): SpeakerPerson?
    /**
     * Saves the voice of [speaker] of [recordingId] under [name], replacing the voice this speaker already has saved: first deletes every
     * gallery sample taken from this speaker (of any person), a person left with no sample is deleted unless it already has the name
     * [name] (case-insensitive). Then creates the person or merges the voice into the existing person with that name; links the speaker
     * to the person and sets its name in that recording's speaker names. Blank name or a speaker without a stored voice ->
     * IllegalArgumentException.
     */
    suspend fun saveSpeaker(recordingId: Long, speaker: Int, name: String): SaveVoiceResult
    /** Saves a voice sample read aloud ([centroid] unit vector, [seconds] of speech) the same way (creates or merges). */
    suspend fun enroll(name: String, centroid: FloatArray, seconds: Double): SaveVoiceResult
    /** Cosine (max over the gallery) of [speaker]'s stored voice in [recordingId] to the saved person called [name]; null if either is missing. For the low-similarity warning. */
    suspend fun similarityTo(recordingId: Long, speaker: Int, name: String): Float?
    /** Renames the saved person (blank -> IllegalArgumentException); the name is propagated to the speaker names of every recording the person is linked to. A name that belongs to another saved person merges the two people. */
    suspend fun renamePerson(personId: Long, name: String)
    /** Deletes the person and its gallery; links go back to unsaved; the person's name is removed from linked recordings' speaker names. */
    suspend fun deletePerson(personId: Long)
    /**
     * Deletes the gallery samples taken from [speaker] of [recordingId] (of any person). A person left with no sample is deleted. The
     * speaker is unlinked from its person and keeps its name in this recording.
     */
    suspend fun removeSpeakerVoice(recordingId: Long, speaker: Int)
    /** Sets [speaker] of [recordingId] to [name], linking it to the saved person of that name when there is one. Adds no sample. Blank name -> IllegalArgumentException. */
    suspend fun linkSpeaker(recordingId: Long, speaker: Int, name: String)
    /** Merges the gallery and links of [from] into [into] (names in recordings follow [into]); [from] is deleted. */
    suspend fun mergePeople(from: Long, into: Long)
    /** Gallery exemplars and per-recording appearances of the given saved people, in the order of [personIds] (unknown ids skipped). */
    suspend fun details(personIds: List<Long>): List<SpeakerPersonDetail>

    companion object {
        /** Max cosine of a speaker's centroid to a saved exemplar at or above which the speaker is that person (lab: shared person 0.77-0.85, others <= 0.38). */
        const val MATCH_THRESHOLD = 0.60f
        const val MAX_VOICES = 6
    }
}

/**
 * Impl: diarize slice. Registers a person by voice: records the microphone (16 kHz) until [EnrollState.Recording.targetSeconds]
 * of speech were detected, embeds 4 s chunks with the speaker embedding model (settings.diarization.embeddingModelId, must be
 * installed), drops nothing, takes the unit mean and calls [SpeakerRegistry.enroll]. The UI must hold RECORD_AUDIO.
 * Refuses (Failed) while a recording is in progress or the model is missing.
 */
interface VoiceEnroller {
    val state: StateFlow<EnrollState>
    fun start(name: String)
    /** Stops and discards. */
    fun cancel()
    /** Back to Idle after Done/Failed was shown. */
    fun reset()
}

/**
 * Impl: summarize slice. Builds prompt from preset + transcript, chunks (map-reduce) when long,
 * calls the configured provider, saves Summary, records usage via UsageRepository.
 * presetId null = Recording.presetId ?: settings.defaultPresetId.
 */
interface Summarizer {
    suspend fun summarize(recordingId: Long, presetId: String?)
    /** (Re)generates only the subtitle from the existing summary (or transcript if none). Throws on failure. */
    suspend fun generateSubtitle(recordingId: Long)
    /**
     * Tags-only LLM call: the model picks which of the user's tags apply (from the summary, else the transcript) and the result is
     * stored with [TagRepository.setLlmTags]; subtitle untouched. Does nothing when no tags exist. Throws on failure.
     */
    suspend fun generateTags(recordingId: Long)
    /**
     * Asks the LLM for up to 6 NEW tag names (not among the existing tags, compared ignoring case) that would fit the recording,
     * based on its summary (else transcript) and the existing tag names. Stores nothing. Throws on failure.
     */
    suspend fun suggestTags(recordingId: Long): List<String>
}

/** Impl: summarize slice. API keys in Android Keystore-backed storage. */
interface SecretStore {
    fun get(provider: ProviderType): String?
    fun set(provider: ProviderType, key: String?)
    fun has(provider: ProviderType): Boolean
}

/** Impl: summarize slice. Asks the provider for its current model ids (don't hardcode model names). */
interface ProviderModelLister {
    suspend fun listModels(config: ProviderConfig): Result<List<String>>
}

// ------------------------------------------------------------------ pipeline slice

/**
 * Impl: pipeline slice. Owns WorkManager chaining of
 * com.ishay.summery.transcribe.TranscribeWorker -> com.ishay.summery.summarize.SummarizeWorker -> NotifyWorker,
 * honoring AppSettings.autoTranscribe/autoSummarize/notifyOnDone/transcribeOnlyWhileCharging.
 * Workers take input Data keys from [WorkKeys].
 */
interface Pipeline {
    /** Called after a new recording/import is inserted. Applies the auto-* settings. mode null/FULL = global settings; TRANSCRIPT_ONLY transcribes but never summarizes; NONE queues nothing. */
    fun onNewRecording(recordingId: Long, mode: AutoProcess? = null)
    /** summarize=false forces a transcript-only chain even when autoSummarize is on. */
    fun transcribe(recordingId: Long, summarize: Boolean = true)
    fun summarize(recordingId: Long, presetId: String?)
    fun cancel(recordingId: Long)
    /** Runs speaker identification only (needs a transcript). Honors settings; chains nothing else. */
    fun identifySpeakers(recordingId: Long)
    /** For a group: transcribes parts lacking a DONE transcript, refreshes the group, then summarizes it. */
    fun mergeSummarize(groupId: Long)
}

/** Impl: pipeline slice. Markdown export + system share. */
interface Exporter {
    /** Markdown: title, date, summary, then full transcript with timestamps. */
    suspend fun toMarkdown(recordingId: Long, includeTranscript: Boolean = true): String
    /** Writes a .md into cache and returns a FileProvider content uri for ACTION_SEND. */
    suspend fun toShareUri(recordingId: Long, includeTranscript: Boolean = true): Uri
    /** Same content without Markdown syntax (headings/bold markers stripped, bullets as "•"), for pasting into chat apps. */
    suspend fun toPlainText(recordingId: Long, includeTranscript: Boolean = true): String
    /** Writes a Word .docx (RTL-aware for Hebrew) into cache and returns a FileProvider content uri. */
    suspend fun toDocxUri(recordingId: Long, includeTranscript: Boolean = true): Uri
    /** FileProvider uri of the original audio file for ACTION_SEND (no copy). Throws if the audio no longer exists. */
    suspend fun toAudioShareUri(recordingId: Long): Uri
    /** MIME type of the audio file (from its extension, e.g. audio/ogg, audio/mp4, audio/mpeg). */
    suspend fun audioMimeType(recordingId: Long): String
    /** Suggested file name for saving, e.g. "<sanitized title>.ogg". */
    suspend fun audioFileName(recordingId: Long): String
    /** Copies the audio file into [destination] (a SAF uri from ACTION_CREATE_DOCUMENT, or a MediaStore uri). Throws on failure. */
    suspend fun saveAudioTo(recordingId: Long, destination: Uri)
}

// ------------------------------------------------------------------ progress / pricing

/** Impl: summarize slice. In-memory live activity log of the running summary (cleared when a new run starts). */
interface SummaryProgress {
    fun observe(recordingId: Long): Flow<List<String>>
    /** Wall-clock start (ms) of the running summary, stable across screen changes; null when not running. */
    fun observeStartedAt(recordingId: Long): Flow<Long?>
}

/** Impl: summarize slice. Reads current paid prices from Google's public pricing page. */
interface PricingFetcher {
    suspend fun fetchGeminiPrices(): Result<List<ModelPrice>>
}

// ------------------------------------------------------------------ chat

data class ChatMessage(val fromUser: Boolean, val text: String)

/**
 * Impl: summarize slice. Answers a question using only the recording's transcript, with the configured provider.
 * [history] = earlier turns of this conversation (oldest first, excluding [question]). Records usage.
 * Throws on failure (message is user-readable).
 */
interface TranscriptChat {
    suspend fun ask(recordingId: Long, history: List<ChatMessage>, question: String): String
}

// ------------------------------------------------------------------ whisper acceleration

/**
 * Impl: transcribe slice. Reports which backend whisper used and owns the GPU crash/failure guard.
 * A GPU failure (exception, failed sanity check, or a native crash detected on next start) disables the GPU until
 * [resetGpuFailure] is called; transcription then silently uses the CPU.
 */
interface WhisperAcceleration {
    val status: kotlinx.coroutines.flow.StateFlow<AccelerationStatus>
    fun resetGpuFailure()
    /** Times one 30 s window on CPU and on GPU with the active model (synthetic audio; encoder-dominated). A failed GPU run auto-disables the GPU. */
    suspend fun benchmark(): AccelerationBenchmark
}

// ------------------------------------------------------------------ live transcription while recording

/**
 * Impl: transcribe slice (streaming Zipformer via sherpa-onnx). Driven by the recording service, which feeds 16 kHz mono
 * float PCM from its own AudioRecord. Only works when settings.liveTranscribe && engine == ZIPFORMER_HE && the model is
 * installed; otherwise [start] returns false and recording proceeds without live text.
 * Timeline = audio actually fed (paused time is not fed), which matches the recorded file's timeline.
 */
interface LiveTranscriber {
    val state: kotlinx.coroutines.flow.StateFlow<LiveTranscriptState>
    /** Starts a session; false = not available (reason logged). */
    fun start(): Boolean
    /** Called from the capture thread, ~every 100 ms; must not block. [length] valid samples in [pcm]. */
    fun feed(pcm: FloatArray, length: Int)
    fun pause()
    fun resume()
    /**
     * Flushes the recognizer and persists all segments (TranscriptRepository.appendSegments, modelId/language),
     * then sets Recording.transcriptStatus = DONE (progress 1f). Returns true when a complete transcript was stored
     * (so the pipeline can skip offline transcription). Clears the live state.
     */
    suspend fun finish(recordingId: Long): Boolean
    /** Drops the session without saving (recording discarded/failed). */
    fun abort()
}

// ------------------------------------------------------------------ tasks

/**
 * Impl: data slice (Room, tables `tasks` + `subtasks`, subtasks cascade-deleted with their task).
 * Every [Task] returned carries its ordered [Task.subtasks]; every write that takes a Task stores them too.
 *
 * Sync bookkeeping (see [TaskSyncStore]): tasks whose source != LOCAL become [TaskSyncState.DIRTY] on every write made
 * through this interface (insert, update, setDone, setSubtaskDone, merge result, restore, moveTo). delete()/deleteDone()/merge()
 * on such a task that has an externalId marks it [TaskSyncState.DELETED] (hidden from every read here) instead of removing it;
 * without an externalId (never pushed) it is removed for real. LOCAL tasks are always CLEAN and removed for real.
 * Reads (observeAll/get/getOpen) hide DELETED rows and return tasks of all sources.
 */
interface TaskRepository {
    /** OPEN tasks first (oldest first), then DONE tasks (most recently completed first). */
    fun observeAll(): Flow<List<Task>>
    suspend fun get(id: Long): Task?
    suspend fun getOpen(): List<Task>
    /** Stores the task and its subtasks (ids ignored, new ones assigned) in one transaction. Returns the new task id. */
    suspend fun insert(task: Task): Long
    /** Re-inserts [tasks] with their original task AND subtask ids (undo of delete/merge); also revives DELETED rows with those ids. One transaction. */
    suspend fun restore(tasks: List<Task>)
    /** Updates the task row and replaces its subtasks with [Task.subtasks] (keeps ids that still exist, inserts id==0 ones, deletes missing). Never changes source/externalId. One transaction. */
    suspend fun update(task: Task)
    /** Sets status and completedAt/updatedAt for each existing id; unknown ids are ignored. Subtasks untouched. */
    suspend fun setDone(ids: List<Long>, done: Boolean)
    /** Toggles one subtask and bumps the parent's updatedAt; unknown id ignored. */
    suspend fun setSubtaskDone(subtaskId: Long, done: Boolean)
    /** Unknown ids are ignored. */
    suspend fun delete(ids: List<Long>)
    /** One transaction: inserts [merged] (with its subtasks) and deletes [ids]. Returns the new id. */
    suspend fun merge(ids: List<Long>, merged: Task): Long
    suspend fun deleteDone()
    /**
     * Moves a task that has no externalId yet (e.g. LOCAL) to [target] (source + list); it becomes DIRTY and is created remotely on the
     * next sync. LOCAL target clears listId and makes it CLEAN. No-op when the task has an externalId or does not exist.
     * Moving a synced task to another list is not supported.
     */
    suspend fun moveTo(id: Long, target: TaskTarget)
}

/**
 * Impl: data slice. Storage access for [TaskSource] implementations only (UI and AI code use [TaskRepository]).
 * Methods here never mark rows DIRTY and never touch updatedAt.
 */
interface TaskSyncStore {
    /** Every stored task of [source] in remote list [listId], including CLEAN ones and DELETED tombstones. */
    suspend fun all(source: String, listId: String): List<SyncTask>
    /**
     * Stores a task that came from the remote as CLEAN. task.id == 0 inserts; otherwise updates that row (all fields incl. subtasks,
     * keeping subtask ids matched by externalId). Returns the local id.
     */
    suspend fun saveFromRemote(source: String, task: Task, remoteUpdatedAt: Long): Long
    /**
     * After a push: stores [externalId], [remoteUpdatedAt] and the subtasks' externalIds (key = local subtask id).
     * [pushedUpdatedAt] = the local task's `updatedAt` that was pushed: the state becomes CLEAN only if the stored row still has that
     * updatedAt AND the same subtask ids; otherwise the user edited meanwhile and the row stays DIRTY (ids/timestamps are still stored).
     * One transaction.
     */
    suspend fun markPushed(taskId: Long, externalId: String, remoteUpdatedAt: Long, subtaskExternalIds: Map<Long, String>, pushedUpdatedAt: Long)
    /** Removes rows for real (remote deletion confirmed or remote copy vanished). */
    suspend fun purge(taskIds: List<Long>)
    /** Source disconnected: [deleteTasks] true removes all its rows (every list), false converts them to LOCAL (source=LOCAL, listId and externalIds cleared, CLEAN, tombstones removed). */
    suspend fun detach(source: String, deleteTasks: Boolean)
    /** The user stopped mirroring one list: removes its rows for real, tombstones included (the remote list itself is untouched). */
    suspend fun detachList(source: String, listId: String)
    /** Number of DIRTY/DELETED rows of non-LOCAL sources; emits on every change (drives "sync soon"). */
    fun observePendingCount(): Flow<Int>
}

/**
 * One optional task backend (Google Tasks now; others later register the same way: bind into the Set<TaskSource> multibinding).
 * Impl: one slice per source. The local database stays the single store the UI reads; a source mirrors the remote lists the user chose into it.
 * All suspend functions throw a user-readable [Exception] message on failure (never leak tokens).
 */
interface TaskSource {
    /** Stable id, equals [Task.source], e.g. [TaskSources.GOOGLE]. */
    val id: String
    /** Display name (proper noun, not localized), e.g. "Google Tasks". */
    val label: String
    /** Derived from settings (connected/lists/lastSync/error) + in-memory syncing flag. */
    val state: StateFlow<TaskSourceState>
    /** Starts the account/permission flow. [ConnectStep.Connected] when no UI is needed. */
    suspend fun connect(): ConnectStep
    /** Call with the result Intent of the launched [ConnectStep.UserAction]. May return another UserAction. */
    suspend fun completeConnect(result: android.content.Intent?): ConnectStep
    /** Remote lists the user can choose from. Requires a connected account. */
    suspend fun lists(): List<RemoteTaskList>
    /**
     * Sets the mirrored lists (>= 1) and the default list for new tasks (must be one of them); marks the source connected in settings.
     * Lists dropped since the last call are removed from the phone ([TaskSyncStore.detachList], their remote data stays). Does not sync.
     */
    suspend fun setLists(lists: List<RemoteTaskList>, defaultListId: String)
    /** Forgets credentials and settings; tasks are deleted or kept as LOCAL ([TaskSyncStore.detach]). */
    suspend fun disconnect(removeTasks: Boolean)
    /** Two-way sync of every mirrored list (each independently: one list failing does not stop the others; the first error is rethrown at the end). No-op returning summed zeros when not connected/no lists. Serialized per source. */
    suspend fun sync(): SyncResult
}

/**
 * Impl: tasks slice (tasks/sync). Owns scheduling: WorkManager unique one-off sync (network constraint), periodic sync while any source
 * is connected, and "sync soon" (debounced ~5 s) whenever [TaskSyncStore.observePendingCount] grows or the app returns to foreground.
 */
interface TaskSyncManager {
    val sources: List<TaskSource>
    fun source(id: String): TaskSource?
    /** Ids of sources that are connected AND have a list chosen. */
    val states: StateFlow<Map<String, TaskSourceState>>
    /** Runs sync of every connected source now (unique work, REPLACE-safe); returns immediately. */
    fun syncNow()
}

/**
 * Impl: tasks slice. Reads the recording's summary (fallback: transcript), plus the user's optional [extraInfo]
 * ("focus on X", "deadline is Friday", names...), asks [LlmCompletion] for action items and returns drafts.
 * Nothing is stored. Resolves relative dates against now/time zone. Empty list = no action items found.
 * Throws SummarizeException (user-readable) on failure or when the recording has neither summary nor transcript.
 */
interface SummaryTaskExtractor {
    suspend fun extract(recordingId: Long, extraInfo: String?): List<TaskDraft>
}

/**
 * Impl: summarize slice (reuses ProviderRegistry, SecretStore, settings provider/model, UsageRepository).
 * Plain text completion for non-summary features. Throws [com.ishay.summery.summarize.SummarizeException]
 * with a user-readable message on failure (missing key, network, ...).
 */
interface LlmCompletion {
    suspend fun complete(system: String, user: String): String
}

/**
 * Impl: transcribe slice. Short one-shot dictation (a few seconds) using the active engine (settings.engine),
 * same models as recording transcription. No transcript is stored. Returns trimmed text, possibly empty.
 * Throws with a user-readable message when no model is installed or decoding fails.
 */
interface VoiceTranscriber {
    /** 16 kHz mono float PCM in -1f..1f. */
    suspend fun transcribe(pcm: FloatArray): String
}

/**
 * Impl: tasks slice. Sends [text] plus the current OPEN tasks (id + title) to [LlmCompletion], parses the reply into
 * [TaskCommand]s, applies them through [TaskRepository]. Only ids that were shown to the model are accepted.
 * Remembers the inverse of the last applied command set for [undoLast].
 */
interface TaskCommandRunner {
    suspend fun run(text: String): TaskCommandOutcome
    /** Reverts the last [run] that changed something; no-op when there is nothing to undo. */
    suspend fun undoLast()
}

/**
 * Impl: tasks slice. Push-to-talk: [startListening] on press, [stopAndProcess] on release.
 * Captures 16 kHz mono PCM with AudioRecord (max 30 s, auto-stops and processes at the limit), then
 * [VoiceTranscriber] -> [TaskCommandRunner.run]. Refuses (state = Error) when RECORD_AUDIO is missing or
 * [RecorderController] is recording a meeting. Must be started from a visible activity; no service.
 */
interface VoiceCommandController {
    val state: StateFlow<VoiceCommandState>
    fun startListening()
    /** Ends capture and runs the pipeline. Press shorter than ~400 ms is treated as cancel (state = Idle). */
    fun stopAndProcess()
    fun cancel()
    /** Back to Idle from Done/Error. */
    fun dismiss()
    fun undoLast()
}

enum class FeedbackType { SUGGESTION, BUG, OTHER }

/** Impl: data slice (Firestore). Sends one anonymous feedback document; never includes transcripts, recordings or device ids. */
interface FeedbackRepository {
    /** [photo] is an optional content Uri picked by the user. Fails with a user-readable message. */
    suspend fun send(type: FeedbackType, text: String, photo: Uri? = null): Result<Unit>
}

// ------------------------------------------------------------------ app update

data class AppUpdate(val version: String, val sizeBytes: Long = 0, val notes: String = "")

/** Impl: data slice (GitHub Releases of the public repo; no sign-in). No call throws except on cancellation. */
interface UpdateChecker {
    /** Reads the latest GitHub Release; returns it when newer than this build, or null when up to date or unavailable. */
    suspend fun check(): AppUpdate?
    /**
     * Downloads the APK found by [check] into the app cache. [onProgress] gets (bytesRead, totalBytes; -1 if unknown).
     * A complete earlier download is reused. Failure message includes the cause. Cancellation-safe; deletes partial files.
     */
    suspend fun download(onProgress: (Long, Long) -> Unit): Result<Unit>
    /**
     * Hands the downloaded APK to the system PackageInstaller (session + user confirmation). First sends the user to
     * 'Install unknown apps' settings if not allowed (Result.failure with a readable message). Failure message includes the cause.
     */
    suspend fun install(): Result<Unit>
    /** Copies the downloaded APK into the public Downloads folder (MediaStore.Downloads, no storage permission) and returns the saved file name. */
    suspend fun saveToDownloads(): Result<String>
}
