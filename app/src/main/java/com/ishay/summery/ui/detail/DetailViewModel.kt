package com.ishay.summery.ui.detail

import android.content.Context
import android.util.Log
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ishay.summery.domain.ChatMessage
import com.ishay.summery.domain.Exporter
import com.ishay.summery.domain.GroupRepository
import com.ishay.summery.domain.Pipeline
import com.ishay.summery.domain.PromptPreset
import com.ishay.summery.domain.PromptPresetRepository
import com.ishay.summery.domain.Recording
import com.ishay.summery.domain.RecordingSource
import com.ishay.summery.domain.RecordingRepository
import com.ishay.summery.domain.SettingsRepository
import com.ishay.summery.domain.StageStatus
import com.ishay.summery.domain.Summary
import com.ishay.summery.domain.SpeakerProgress
import com.ishay.summery.domain.SpeakerProgressState
import com.ishay.summery.domain.SpeakerRegistry
import com.ishay.summery.domain.SpeakerGalleryState
import com.ishay.summery.domain.Summarizer
import com.ishay.summery.domain.SummaryProgress
import com.ishay.summery.domain.SummaryRepository
import com.ishay.summery.domain.SummaryNote
import com.ishay.summery.domain.SummaryNoteRepository
import com.ishay.summery.domain.SummaryVersion
import com.ishay.summery.domain.Tag
import com.ishay.summery.domain.TagRepository
import com.ishay.summery.domain.Dictation
import com.ishay.summery.domain.DictationState
import com.ishay.summery.domain.Transcript
import com.ishay.summery.domain.TranscriptChat
import com.ishay.summery.domain.TranscriptRepository
import com.ishay.summery.domain.UsageRepository
import com.ishay.summery.domain.UsageTotals
import com.ishay.summery.ui.common.TAG_PALETTE
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

data class DetailUiState(
    val loaded: Boolean = false,
    val recording: Recording? = null,
    val audioAvailable: Boolean = false,
    val transcript: Transcript? = null,
    val summary: Summary? = null,
    val usage: UsageTotals? = null,
    val presets: List<PromptPreset> = emptyList(),
    /** Preset the Summarize / Regenerate controls will use (null only when no presets exist). */
    val selectedPresetId: String? = null,
    val diarizationEnabled: Boolean = false,
    /** Custom speaker names by speaker index; missing = default "Speaker N". */
    val speakerNames: Map<Int, String> = emptyMap(),
    /** App language code (e.g. "he"), used for voice input of summary notes. */
    val language: String = "he",
    /** Parts of a group in play order; empty for a plain recording. */
    val parts: List<Recording> = emptyList(),
) {
    val notFound: Boolean get() = loaded && recording == null
    val isGroup: Boolean get() = recording?.source == RecordingSource.GROUP

    /** What the player plays: the file, or a group's parts back to back. Empty when audio is unavailable. */
    val playbackSegments: List<AudioSegment>
        get() {
            val r = recording ?: return emptyList()
            return when {
                !audioAvailable -> emptyList()
                r.source == RecordingSource.GROUP -> parts.map { AudioSegment(it.audioPath, it.durationMs) }
                else -> listOf(AudioSegment(r.audioPath, r.durationMs))
            }
        }
}

/** [messages] ends with the pending/failed user question while [waiting] or [error] is set. */
data class ChatState(
    val messages: List<ChatMessage> = emptyList(),
    val waiting: Boolean = false,
    val error: String? = null,
    val failed: Boolean = false,
)

enum class ShareFormat { TEXT, MARKDOWN, DOCX }

data class SavedVoiceMatch(val name: String, val similarity: Float?)

/** The speaker other than [except] whose custom name equals [name] (trimmed, case-insensitive), or null. */
fun speakerWithName(names: Map<Int, String>, name: String, except: Int): Int? {
    val wanted = name.trim()
    if (wanted.isEmpty()) return null
    return names.entries.firstOrNull { (index, n) -> index != except && n.trim().equals(wanted, ignoreCase = true) }?.key
}

sealed interface DetailEvent {
    data class ShareText(val text: String, val subject: String) : DetailEvent
    data class ShareFile(val uri: Uri, val mimeType: String) : DetailEvent
    data class CopyText(val text: String) : DetailEvent
    /** Ask the UI to open the system file picker with this suggested name. */
    data class PickAudioDestination(val fileName: String) : DetailEvent
    data object AudioSaved : DetailEvent
    data object SubtitleGenerated : DetailEvent
    data class SubtitleFailed(val message: String?) : DetailEvent
    data object ShareFailed : DetailEvent
    data object AudioSaveFailed : DetailEvent
    data class SpeakerVoiceSaved(val name: String, val merged: Boolean) : DetailEvent
    data object SpeakerNoVoiceData : DetailEvent
    data object SpeakerVoiceRemoved : DetailEvent
    data object SpeakersMerged : DetailEvent
    data object PartsChanged : DetailEvent
    data object GroupDissolved : DetailEvent
}

private data class RecordingSnapshot(val recording: Recording?, val audioAvailable: Boolean)

private data class PartsSnapshot(val parts: List<Recording>, val audioAvailable: Boolean)

/** State of the AI tag buttons in the tag picker. [suggestions] are new tag names proposed by the LLM. */
data class TagAiState(val busy: Boolean = false, val suggestions: List<String> = emptyList(), val error: String? = null)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class DetailViewModel @Inject constructor(
    @ApplicationContext context: Context,
    private val recordings: RecordingRepository,
    private val transcripts: TranscriptRepository,
    private val summaries: SummaryRepository,
    private val summaryNotes: SummaryNoteRepository,
    private val dictationService: Dictation,
    private val presets: PromptPresetRepository,
    private val usage: UsageRepository,
    private val pipeline: Pipeline,
    private val exporter: Exporter,
    private val settings: SettingsRepository,
    private val summaryProgress: SummaryProgress,
    private val summarizer: Summarizer,
    private val speakerProgressSource: SpeakerProgress,
    private val transcriptChat: TranscriptChat,
    private val registry: SpeakerRegistry,
    private val tagRepository: TagRepository,
    private val groups: GroupRepository,
) : ViewModel() {

    private val recordingId = MutableStateFlow<Long?>(null)
    private val pickedPreset = MutableStateFlow<String?>(null)
    private val audioRecheck = MutableStateFlow(0)
    private val player = AudioPlayerHolder(context, viewModelScope)
    private val _chat = MutableStateFlow(ChatState())
    private val _shareFormat = MutableStateFlow(ShareFormat.TEXT)
    private val _exporting = MutableStateFlow(false)
    private val _generatingSubtitle = MutableStateFlow(false)
    private val _tagAi = MutableStateFlow(TagAiState())
    /** Saved people's names, for name suggestions in the rename dialog. */
    val savedPersonNames: StateFlow<List<String>> = registry.observePeople()
        .map { people -> people.map { it.name } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    private var askJob: Job? = null
    private val _events = Channel<DetailEvent>(Channel.BUFFERED)

    val chat: StateFlow<ChatState> = _chat.asStateFlow()
    val shareFormat: StateFlow<ShareFormat> = _shareFormat.asStateFlow()
    val exporting: StateFlow<Boolean> = _exporting.asStateFlow()
    val generatingSubtitle: StateFlow<Boolean> = _generatingSubtitle.asStateFlow()
    val tagAi: StateFlow<TagAiState> = _tagAi.asStateFlow()
    val playerState: StateFlow<PlayerUiState> = player.state
    val events: Flow<DetailEvent> = _events.receiveAsFlow()

    val uiState: StateFlow<DetailUiState> = recordingId
        .filterNotNull()
        .distinctUntilChanged()
        .flatMapLatest { buildState(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DetailUiState())

    /** Speaker links of the open recording or group, by speaker index; drives the speaker chips and labels. */
    val speakerGallery: StateFlow<Map<Int, SpeakerGalleryState>> = recordingId
        .filterNotNull()
        .distinctUntilChanged()
        .flatMapLatest { id ->
            flow {
                emitAll(if (isGroupId(id)) groups.observeSpeakers(id) else registry.observeRecordingSpeakers(id))
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val speakerProgress: StateFlow<SpeakerProgressState?> = recordingId
        .filterNotNull()
        .distinctUntilChanged()
        .flatMapLatest { speakerProgressSource.observe(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val summaryStartedAt: StateFlow<Long?> = recordingId
        .filterNotNull()
        .distinctUntilChanged()
        .flatMapLatest { summaryProgress.observeStartedAt(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val progressLog: StateFlow<List<String>> = recordingId
        .filterNotNull()
        .distinctUntilChanged()
        .flatMapLatest { summaryProgress.observe(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val notes: StateFlow<List<SummaryNote>> = recordingId
        .filterNotNull()
        .distinctUntilChanged()
        .flatMapLatest { summaryNotes.observe(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val versions: StateFlow<List<SummaryVersion>> = recordingId
        .filterNotNull()
        .distinctUntilChanged()
        .flatMapLatest { summaries.observeVersions(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Every tag the user has created, for the tag picker. */
    val allTags: StateFlow<List<Tag>> = tagRepository.observeTags()
        .catch { emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val recordingTags: StateFlow<List<Tag>> = recordingId
        .filterNotNull()
        .distinctUntilChanged()
        .flatMapLatest { tagRepository.observeForRecording(it) }
        .catch { emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val dictation: StateFlow<DictationState> = dictationService.state

    init {
        viewModelScope.launch {
            uiState
                .map { it.playbackSegments }
                .distinctUntilChanged()
                .collect { segments -> if (segments.isEmpty()) player.unload() else player.load(segments) }
        }
    }

    private fun buildState(id: Long): Flow<DetailUiState> {
        val recording = combine(recordings.observe(id), audioRecheck) { r, _ -> r }
            .map { r -> RecordingSnapshot(r, r != null && File(r.audioPath).exists()) }
            .flowOn(Dispatchers.IO)
        val parts = combine(groups.observeParts(id), audioRecheck) { list, _ -> list }
            .map { list -> PartsSnapshot(list, list.isNotEmpty() && list.all { File(it.audioPath).exists() }) }
            .flowOn(Dispatchers.IO)
        val base = combine(
            recording,
            transcripts.observe(id),
            summaries.observe(id),
            usage.observeTotalsForRecording(id),
            parts,
        ) { r, t, s, u, p ->
            val isGroup = r.recording?.source == RecordingSource.GROUP
            DetailUiState(
                loaded = true,
                recording = r.recording,
                audioAvailable = if (isGroup) p.audioAvailable else r.audioAvailable,
                transcript = t,
                summary = s,
                usage = u,
                parts = p.parts,
            )
        }
        return combine(
            base,
            presets.observeAll(),
            settings.settings,
            pickedPreset,
            transcripts.observeSpeakerNames(id),
        ) { b, all, st, picked, names ->
            val known = all.mapTo(HashSet()) { it.id }
            val selected = picked?.takeIf { it in known }
                ?: b.recording?.presetId?.takeIf { it in known }
                ?: st.defaultPresetId.takeIf { it in known }
                ?: all.firstOrNull()?.id
            b.copy(
                presets = all,
                selectedPresetId = selected,
                diarizationEnabled = st.diarization.enabled,
                speakerNames = names,
                language = st.language,
            )
        }
    }

    fun bind(id: Long) {
        recordingId.value = id
        viewModelScope.launch {
            if (recordings.get(id)?.source == RecordingSource.GROUP && groups.refresh(id)) {
                _events.send(DetailEvent.PartsChanged)
            }
        }
    }

    fun recheckAudio() {
        audioRecheck.value++
    }

    fun selectPreset(presetId: String) {
        pickedPreset.value = presetId
    }

    fun rename(title: String) {
        val clean = title.trim()
        if (clean.isEmpty()) return
        withId { recordings.rename(it, clean) }
    }

    fun delete() {
        withId {
            player.unload()
            pipeline.cancel(it)
            recordings.delete(it)
        }
    }

    /** Removes [partId] from the group; the part returns to the library. */
    fun removePart(partId: Long) {
        withId { id ->
            if (!groups.removePart(id, partId)) {
                _events.send(DetailEvent.GroupDissolved)
            } else if (summaries.get(id) != null) {
                _events.send(DetailEvent.PartsChanged)
            }
        }
    }

    /** Deletes the group together with all its parts. */
    fun deleteWithParts() {
        withId {
            player.unload()
            pipeline.cancel(it)
            groups.deleteWithParts(it)
        }
    }

    fun summarize(presetId: String?) {
        withId { id ->
            val group = recordings.get(id)?.takeIf { it.source == RecordingSource.GROUP }
            if (group != null && presetId != null) recordings.update(group.copy(presetId = presetId))
            recordings.setSummaryStatus(id, StageStatus.QUEUED)
            try {
                if (group != null) {
                    pipeline.mergeSummarize(id)
                } else {
                    pipeline.summarize(id, presetId)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                recordings.setSummaryStatus(id, StageStatus.FAILED, e.message)
            }
        }
    }

    fun regenerate() = summarize(null)

    /** Saves the note first so the regenerated summary includes it. Blank text is ignored. */
    fun addNote(text: String, viaVoice: Boolean, regenerate: Boolean) {
        withId { id ->
            val added = summaryNotes.add(id, text.trim(), viaVoice) >= 0
            if (added && regenerate) summarize(null)
        }
    }

    fun deleteNote(id: Long) {
        viewModelScope.launch { summaryNotes.delete(id) }
    }

    fun restoreVersion(id: Long) {
        viewModelScope.launch { summaries.restoreVersion(id) }
    }

    fun startDictation() = dictationService.start()

    fun stopDictation() = dictationService.stop()

    fun cancelDictation() = dictationService.cancel()

    fun consumeDictation() = dictationService.consume()

    fun transcribe() = startTranscription(summarize = true)

    fun transcribeOnly() = startTranscription(summarize = false)

    private fun startTranscription(summarize: Boolean) {
        withId { id ->
            recordings.setTranscriptStatus(id, StageStatus.QUEUED)
            try {
                pipeline.transcribe(id, summarize)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                recordings.setTranscriptStatus(id, StageStatus.FAILED, error = e.message)
            }
        }
    }

    /** Transcriber resumes from the last checkpoint, so a clean redo needs the old transcript gone first. */
    fun retranscribe() {
        withId { id ->
            pipeline.cancel(id)
            transcripts.clear(id)
            summaries.clear(id)
            recordings.setSummaryStatus(id, StageStatus.NONE)
            transcribe()
        }
    }

    fun ask(question: String) {
        val clean = question.trim()
        val current = _chat.value
        if (clean.isEmpty() || current.waiting) return
        val history = if (current.failed) current.messages.dropLast(1) else current.messages
        runAsk(history, clean)
    }

    fun retryAsk() {
        val current = _chat.value
        if (!current.failed || current.waiting) return
        runAsk(current.messages.dropLast(1), current.messages.last().text)
    }

    fun clearChat() {
        askJob?.cancel()
        askJob = null
        _chat.value = ChatState()
    }

    private fun runAsk(history: List<ChatMessage>, question: String) {
        val id = recordingId.value ?: return
        _chat.value = ChatState(messages = history + ChatMessage(fromUser = true, text = question), waiting = true)
        askJob = viewModelScope.launch {
            try {
                val answer = transcriptChat.ask(id, history, question)
                _chat.update { it.copy(messages = it.messages + ChatMessage(fromUser = false, text = answer), waiting = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _chat.update { it.copy(waiting = false, failed = true, error = e.message) }
            }
        }
    }

    /** [numSpeakers] is saved on the recording first; null keeps the stored count (used by retry). */
    fun identifySpeakers(numSpeakers: Int? = null) {
        withId { id ->
            numSpeakers?.let { recordings.setNumSpeakers(id, it) }
            recordings.setSpeakersStatus(id, StageStatus.QUEUED)
            try {
                pipeline.identifySpeakers(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                recordings.setSpeakersStatus(id, StageStatus.FAILED, e.message)
            }
        }
    }

    fun removeSpeakers() {
        withId {
            transcripts.clearSpeakers(it)
            recordings.setSpeakersStatus(it, StageStatus.NONE)
        }
    }

    fun dismissSpeakersError() {
        withId { recordings.setSpeakersStatus(it, StageStatus.NONE) }
    }

    /** Speaker [index]'s name and gallery link before a change, so [undoSpeakerChange] can restore them. */
    private data class SpeakerSnapshot(val index: Int, val name: String?, val link: SpeakerGalleryState?)

    private var lastSpeakerChange: SpeakerSnapshot? = null

    /**
     * Names speaker [index] [name] and adds its voice to the saved people. Does nothing if it is already saved under [name].
     * Without voice data the name is kept in this recording only. [undoSpeakerChange] reverts the change.
     */
    fun assignSpeaker(index: Int, name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        val before = SpeakerSnapshot(index, uiState.value.speakerNames[index], speakerGallery.value[index])
        if (speakerStatus(before.name, before.link) == SpeakerStatus.SAVED && before.name == trimmed) return
        withId { id ->
            val merged = try {
                saveVoiceAs(id, index, trimmed)
            } catch (e: IllegalArgumentException) {
                renameWithoutVoice(id, index, trimmed)
                lastSpeakerChange = null
                _events.send(DetailEvent.SpeakerNoVoiceData)
                return@withId
            }
            lastSpeakerChange = before
            _events.send(DetailEvent.SpeakerVoiceSaved(trimmed, merged))
        }
    }

    /** Reverts the last [assignSpeaker]: restores the previous name and its gallery link. */
    fun undoSpeakerChange() {
        val before = lastSpeakerChange ?: return
        lastSpeakerChange = null
        withId { id ->
            val name = before.name
            val status = speakerStatus(name, before.link)
            if (status == SpeakerStatus.SAVED && name != null) {
                saveVoiceAs(id, before.index, name)
                return@withId
            }
            removeVoice(id, before.index)
            if (status == SpeakerStatus.RECOGNISED && name != null) {
                linkSpeakerName(id, before.index, name)
            } else {
                renameWithoutVoice(id, before.index, name.orEmpty())
            }
        }
    }

    /**
     * Names speaker [index] [name] in this recording only: its voice leaves the saved people first. Blank [name] resets it to
     * the default "Speaker N". For a name of another speaker, the caller merges with saveVoice = false instead.
     */
    fun nameHereOnly(index: Int, name: String) {
        val trimmed = name.trim()
        withId { id ->
            removeVoice(id, index)
            renameWithoutVoice(id, index, trimmed)
        }
    }

    /**
     * Merges speaker [from] into speaker [into] of this recording; [name] is the name of [into] and wins. With [saveVoice]
     * both voices are saved under [name] first. Voice data that is missing is skipped: the names still merge.
     */
    fun mergeSpeakersWithName(from: Int, into: Int, name: String, saveVoice: Boolean) {
        val trimmed = name.trim()
        withId { id ->
            var noVoice = false
            if (!saveVoice) removeVoice(id, from)
            if (isGroupId(id)) {
                // One call: renaming renumbers the group's speakers, so [from]/[into] are only valid once.
                try {
                    groups.mergeSpeakers(id, from, into, trimmed, saveVoice)
                } catch (e: IllegalArgumentException) {
                    groups.mergeSpeakers(id, from, into, trimmed, false)
                    noVoice = true
                }
            } else {
                if (saveVoice) {
                    try {
                        saveVoiceAs(id, from, trimmed)
                    } catch (e: IllegalArgumentException) {
                        noVoice = true
                    }
                    if (!noVoice) {
                        try {
                            saveVoiceAs(id, into, trimmed)
                        } catch (e: IllegalArgumentException) {
                            Log.w("DetailViewModel", "Saving voice of speaker $into failed", e)
                        }
                    }
                }
                transcripts.mergeSpeakers(id, from, into)
            }
            _events.send(DetailEvent.SpeakersMerged)
            if (noVoice) _events.send(DetailEvent.SpeakerNoVoiceData)
        }
    }


    /** The saved person named [name] that this speaker's voice would be merged into, with the voice's similarity to them; null if none. */
    suspend fun savedVoiceMatch(index: Int, name: String): SavedVoiceMatch? {
        val id = recordingId.value ?: return null
        val person = registry.findByName(name.trim()) ?: return null
        val similarity = if (isGroupId(id)) groups.similarityTo(id, index, person.name) else registry.similarityTo(id, index, person.name)
        return SavedVoiceMatch(person.name, similarity)
    }

    /** The saved people's names, most similar to speaker [index]'s voice first; names with no voice data last. */
    suspend fun rankedSavedNames(index: Int): List<SavedVoiceMatch> {
        val names = savedPersonNames.value
        val id = recordingId.value ?: return names.map { SavedVoiceMatch(it, null) }
        val group = isGroupId(id)
        return names
            .map { name -> SavedVoiceMatch(name, if (group) groups.similarityTo(id, index, name) else registry.similarityTo(id, index, name)) }
            .sortedByDescending { it.similarity ?: Float.NEGATIVE_INFINITY }
    }


    fun setSegmentSpeaker(startMs: Long, speaker: Int) {
        withId {
            if (isGroupId(it)) {
                groups.setSegmentSpeaker(it, startMs, speaker)
            } else {
                transcripts.setSegmentSpeaker(it, startMs, speaker)
                transcripts.compactSpeakers(it)
            }
        }
    }

    /** Removes speaker [index]'s voice from the saved people; the speaker keeps its name in this recording. */
    fun removeSpeakerVoice(index: Int) {
        withId { id ->
            removeVoice(id, index)
            _events.send(DetailEvent.SpeakerVoiceRemoved)
        }
    }

    /** Deletes the saved person [personId] with all of their voice samples. */
    fun deleteSavedPerson(personId: Long) {
        withId { id ->
            registry.deletePerson(personId)
            // The group's combined names are a copy of its parts'.
            if (isGroupId(id)) groups.refresh(id)
        }
    }

    fun playSample(startMs: Long, endMs: Long) = player.playRange(startMs, endMs)

    fun stopSample() = player.pause()

    private suspend fun removeVoice(id: Long, index: Int) {
        if (isGroupId(id)) groups.removeSpeakerVoice(id, index) else registry.removeSpeakerVoice(id, index)
    }

    private suspend fun linkSpeakerName(id: Long, index: Int, name: String) {
        if (isGroupId(id)) groups.linkSpeaker(id, index, name) else registry.linkSpeaker(id, index, name)
    }

    private suspend fun renameWithoutVoice(id: Long, index: Int, name: String) {
        if (isGroupId(id)) groups.renameSpeaker(id, index, name, false) else transcripts.renameSpeaker(id, index, name)
    }

    private suspend fun isGroupId(id: Long): Boolean = recordings.get(id)?.source == RecordingSource.GROUP

    /** Saves speaker [index]'s voice as the person [name] and returns whether it was merged into an existing one. */
    private suspend fun saveVoiceAs(id: Long, index: Int, name: String): Boolean =
        if (isGroupId(id)) groups.renameSpeaker(id, index, name, true)?.merged ?: false
        else registry.saveSpeaker(id, index, name).merged

    fun generateSubtitle() {
        if (_generatingSubtitle.value) return
        withId { id ->
            _generatingSubtitle.value = true
            try {
                summarizer.generateSubtitle(id)
                _events.send(DetailEvent.SubtitleGenerated)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _events.send(DetailEvent.SubtitleFailed(e.message))
            } finally {
                _generatingSubtitle.value = false
            }
        }
    }

    /** Blank clears the subtitle. */
    fun setSubtitle(text: String) {
        withId { recordings.setSubtitle(it, text.trim().ifEmpty { null }) }
    }

    fun addTag(tagId: Long) {
        withId { id -> logTagFailure { tagRepository.addUserTag(id, tagId) } }
    }

    fun removeTag(tagId: Long) {
        withId { id -> logTagFailure { tagRepository.removeTag(id, tagId) } }
    }

    /** Blank names are ignored. The new tag is applied to the recording right away. */
    fun createAndAddTag(name: String, color: Int) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        withId { id ->
            logTagFailure {
                val tagId = tagRepository.create(clean, color)
                tagRepository.addUserTag(id, tagId)
            }
        }
    }

    /** Asks the LLM which of the existing tags apply to this recording. The subtitle is untouched. */
    fun autoTag() {
        if (_tagAi.value.busy) return
        val id = recordingId.value ?: return
        _tagAi.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                summarizer.generateTags(id)
                _tagAi.update { it.copy(busy = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = e.message?.takeIf { it.isNotBlank() } ?: e::class.java.simpleName
                _tagAi.update { it.copy(busy = false, error = message) }
            }
        }
    }

    /** Asks the LLM for up to 6 new tag names that fit the summary. Nothing is stored until [addSuggestions]. */
    fun suggestTags() {
        if (_tagAi.value.busy) return
        val id = recordingId.value ?: return
        _tagAi.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                val names = summarizer.suggestTags(id)
                _tagAi.update { it.copy(busy = false, suggestions = names) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = e.message?.takeIf { it.isNotBlank() } ?: e::class.java.simpleName
                _tagAi.update { it.copy(busy = false, error = message) }
            }
        }
    }

    /** Creates each suggested name as a tag (colors cycle through the palette), adds them to the recording, and drops them from the suggestions. */
    fun addSuggestions(names: List<String>) {
        val id = recordingId.value ?: return
        viewModelScope.launch {
            val cleanNames = names.map { it.trim() }.filter { it.isNotEmpty() }
            val existingCount = tagRepository.listTags().size
            cleanNames.forEachIndexed { index, name ->
                try {
                    val tagId = tagRepository.create(name, TAG_PALETTE[(existingCount + index) % TAG_PALETTE.size])
                    tagRepository.addUserTag(id, tagId)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IllegalArgumentException) {
                    // The repository rejected this name: skip it and keep the others.
                }
            }
            _tagAi.update { it.copy(suggestions = it.suggestions - cleanNames.toSet()) }
        }
    }

    fun clearTagAi() {
        _tagAi.value = TagAiState()
    }

    fun cancelSummary() {
        withId { pipeline.cancel(it) }
    }

    fun cancelTranscription() {
        withId { pipeline.cancel(it) }
    }

    fun updateSegmentText(startMs: Long, text: String) {
        withId { transcripts.updateSegmentText(it, startMs, text.trim()) }
    }

    fun setShareFormat(format: ShareFormat) {
        _shareFormat.value = format
    }

    fun share(format: ShareFormat, includeTranscript: Boolean) {
        export { id ->
            when (format) {
                ShareFormat.TEXT -> DetailEvent.ShareText(
                    text = exporter.toPlainText(id, includeTranscript),
                    subject = uiState.value.recording?.title.orEmpty(),
                )
                ShareFormat.MARKDOWN -> DetailEvent.ShareFile(exporter.toShareUri(id, includeTranscript), MIME_MARKDOWN)
                ShareFormat.DOCX -> DetailEvent.ShareFile(exporter.toDocxUri(id, includeTranscript), MIME_DOCX)
            }
        }
    }

    /** Copies Markdown source when the Markdown format is chosen, plain text otherwise. */
    fun copy(format: ShareFormat, includeTranscript: Boolean) {
        export { id ->
            DetailEvent.CopyText(
                if (format == ShareFormat.MARKDOWN) exporter.toMarkdown(id, includeTranscript)
                else exporter.toPlainText(id, includeTranscript),
            )
        }
    }

    fun shareAudio() {
        export { id -> DetailEvent.ShareFile(exporter.toAudioShareUri(id), exporter.audioMimeType(id)) }
    }

    fun requestSaveAudio() {
        export { id -> DetailEvent.PickAudioDestination(exporter.audioFileName(id)) }
    }

    fun saveAudio(destination: Uri) {
        export(DetailEvent.AudioSaveFailed) { id ->
            withContext(Dispatchers.IO) { exporter.saveAudioTo(id, destination) }
            DetailEvent.AudioSaved
        }
    }

    private fun export(onError: DetailEvent = DetailEvent.ShareFailed, produce: suspend (Long) -> DetailEvent) {
        if (_exporting.value) return
        withId { id ->
            _exporting.value = true
            try {
                _events.send(produce(id))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _events.send(onError)
            } finally {
                _exporting.value = false
            }
        }
    }

    fun togglePlay() = player.togglePlay()
    fun pausePlayback() = player.pause()
    fun seekTo(positionMs: Long) = player.seekTo(positionMs)
    /** Starts [SEEK_LEAD_IN_MS] before the tapped line: segment timestamps lag the audible start of the words. */
    fun seekAndPlay(positionMs: Long) = player.seekAndPlay((positionMs - SEEK_LEAD_IN_MS).coerceAtLeast(0))
    fun skipBy(deltaMs: Long) = player.skipBy(deltaMs)
    fun setSpeed(speed: Float) = player.setSpeed(speed)

    private fun withId(block: suspend (Long) -> Unit) {
        val id = recordingId.value ?: return
        viewModelScope.launch { block(id) }
    }

    /** Tag edits are best-effort: a failed write is logged and never crashes the screen. */
    private suspend fun logTagFailure(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalArgumentException) {
            // The repository rejected the name (blank or clashing): nothing was changed.
        } catch (e: Exception) {
            Log.w("DetailViewModel", "Tag change failed", e)
        }
    }

    override fun onCleared() {
        player.release()
        super.onCleared()
    }
}

private const val SEEK_LEAD_IN_MS = 1_000L
private const val MIME_MARKDOWN = "text/markdown"
private const val MIME_DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
