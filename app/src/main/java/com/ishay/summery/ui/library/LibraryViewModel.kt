package com.ishay.summery.ui.library

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ishay.summery.domain.TranscriptionEngine
import com.ishay.summery.domain.Summarizer
import com.ishay.summery.domain.Exporter
import com.ishay.summery.domain.LiveTranscriber
import com.ishay.summery.domain.LiveTranscriptState
import com.ishay.summery.domain.ModelManager
import com.ishay.summery.domain.Pipeline
import com.ishay.summery.domain.ProviderConfig
import com.ishay.summery.domain.ProviderType
import com.ishay.summery.domain.RecorderController
import com.ishay.summery.domain.RecorderState
import com.ishay.summery.domain.Recording
import com.ishay.summery.domain.GroupRepository
import com.ishay.summery.domain.Digest
import com.ishay.summery.domain.DigestKind
import com.ishay.summery.domain.DigestRepository
import com.ishay.summery.domain.RecordingSource
import com.ishay.summery.domain.SpeakerProgressState
import com.ishay.summery.domain.SpeakerProgress
import com.ishay.summery.domain.RecordingImporter
import com.ishay.summery.domain.PromptPreset
import com.ishay.summery.domain.PromptPresetRepository
import com.ishay.summery.domain.RecordingRepository
import com.ishay.summery.domain.SecretStore
import com.ishay.summery.domain.SettingsRepository
import com.ishay.summery.domain.StageStatus
import com.ishay.summery.domain.Tag
import com.ishay.summery.domain.TagRepository
import com.ishay.summery.domain.SpeakerRegistry
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.text.SimpleDateFormat
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface LibraryEvent {
    data class ImportSucceeded(val count: Int) : LibraryEvent
    data class ImportFailed(val message: String?) : LibraryEvent
    data class StartFailed(val message: String?) : LibraryEvent
    data class BatchSummarize(val started: Int, val skippedNoTranscript: Int, val skippedBusy: Int) : LibraryEvent
    data class BatchRetag(val done: Int, val failed: Int, val skipped: Int) : LibraryEvent
    data class BatchTranscribe(val started: Int, val skippedBusy: Int) : LibraryEvent
    data class BatchCancelled(val count: Int) : LibraryEvent
    data class BatchDeleted(val count: Int) : LibraryEvent
    data class ShareReady(val uri: Uri, val shared: Int, val skippedNoSummary: Int) : LibraryEvent
    data object ShareNothing : LibraryEvent
    data class ShareFailed(val message: String?) : LibraryEvent
    data class MergeFailed(val message: String?) : LibraryEvent
}

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
@HiltViewModel
class LibraryViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val recordings: RecordingRepository,
    private val groupRepository: GroupRepository,
    private val recorder: RecorderController,
    private val importer: RecordingImporter,
    private val pipeline: Pipeline,
    private val exporter: Exporter,
    liveTranscriber: LiveTranscriber,
    speakerProgressSource: SpeakerProgress,
    modelManager: ModelManager,
    settingsRepository: SettingsRepository,
    private val secretStore: SecretStore,
    private val tagRepository: TagRepository,
    private val presetRepository: PromptPresetRepository,
    private val summarizer: Summarizer,
    private val speakerRegistry: SpeakerRegistry,
    private val digestRepository: DigestRepository,
) : ViewModel() {

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val searchResults: Flow<List<Recording>> = _query
        .map { it.trim() }
        .distinctUntilChanged()
        .debounce { if (it.isEmpty()) 0L else 250L }
        .flatMapLatest { q ->
            val source: Flow<List<Recording>> = if (q.isEmpty()) recordings.observeLibrary() else recordings.search(q)
            source.catch { emit(emptyList()) }
        }

    val tags: StateFlow<List<Tag>> = tagRepository.observeTags()
        .catch { emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val tagAssignments: StateFlow<Map<Long, List<Tag>>> = tagRepository.observeAssignments()
        .catch { emit(emptyMap()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val partCounts: StateFlow<Map<Long, Int>> = groupRepository.observePartCounts()
        .catch { emit(emptyMap()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    private val _tagFilter = MutableStateFlow<Set<Long>>(emptySet())
    val tagFilter: StateFlow<Set<Long>> = _tagFilter.asStateFlow()

    /** Null until the first emission. Only the first real assignments emission may release the list. */
    val recordingList: StateFlow<List<Recording>?> = combine(
        searchResults,
        tagRepository.observeAssignments().catch { emit(emptyMap()) },
        _tagFilter,
    ) { list, assignments, filter ->
        if (filter.isEmpty()) {
            list
        } else {
            list.filter { r ->
                val ids = assignments[r.id].orEmpty().mapTo(HashSet()) { it.id }
                filter.all { it in ids }
            }
        }
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val recorderState: StateFlow<RecorderState> = recorder.state

    val liveState: StateFlow<LiveTranscriptState> = liveTranscriber.state

    private val _importing = MutableStateFlow(0)
    val importing: StateFlow<Boolean> = _importing
        .map { it > 0 }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val speakerProgress: StateFlow<Map<Long, SpeakerProgressState>> = speakerProgressSource.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val speakersEnabled: StateFlow<Boolean> = settingsRepository.settings
        .map { it.diarization.enabled }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val presets: StateFlow<List<PromptPreset>> = presetRepository.observeAll()
        .catch { emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val defaultPresetId: StateFlow<String> = settingsRepository.settings
        .map { it.defaultPresetId }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "meeting")

    private val _selectedPresetId = MutableStateFlow<String?>(null)
    val selectedPresetId: StateFlow<String?> = _selectedPresetId.asStateFlow()

    fun selectPreset(presetId: String?) {
        _selectedPresetId.value = presetId
    }

    val needsModel: StateFlow<Boolean> =
        combine(modelManager.observeInstalled(), settingsRepository.settings) { installed, settings ->
            val active = if (settings.transcriptionEngine == TranscriptionEngine.ZIPFORMER_HE) settings.zipformerModelId else settings.activeModelId
            active == null || installed.none { it.id == active }
        }
            .distinctUntilChanged()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    // Keys live outside the settings flow, so the screen pokes this on resume to re-check them.
    private val keyRecheck = MutableStateFlow(0)

    val needsLlm: StateFlow<Boolean> =
        combine(settingsRepository.settings, keyRecheck) { settings, _ -> settings.provider }
            .map { config -> config.model.isBlank() || !hasCredentials(config) }
            .flowOn(Dispatchers.IO)
            .distinctUntilChanged()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val digests: StateFlow<Map<Pair<DigestKind, String>, Digest>> = digestRepository.observeAll()
        .map { list -> list.associateBy { it.kind to it.key } }
        .catch { emit(emptyMap()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    private val _events = Channel<LibraryEvent>(Channel.UNLIMITED)
    val events: Flow<LibraryEvent> = _events.receiveAsFlow()

    // ---------------------------------------------------------------- batch selection

    private val _selected = MutableStateFlow<Set<Long>>(emptySet())
    val selection: StateFlow<Set<Long>> = _selected.asStateFlow()

    /** Unfiltered library snapshot (search does not hide selected rows from batch actions). */
    private val _library = MutableStateFlow<List<Recording>>(emptyList())

    /** Merge needs at least two selected recordings, none of them transcribing or summarizing. */
    val mergeReady: StateFlow<Boolean> = combine(_library, _selected) { library, ids ->
        val picked = library.filter { it.id in ids }
        picked.size >= 2 && picked.none { it.transcriptBusy() || it.summaryBusy() }
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /**
     * Person and date grouping over the full library (owner and caller aliases stay stable under search and tag filters);
     * only rows visible in [recordingList] are kept. Null until [recordingList] loads.
     */
    val organizedLibrary: StateFlow<OrganizedLibrary?> = combine(
        _library,
        speakerRegistry.observeRecordingVoices().catch { emit(emptyMap()) }.onStart { emit(emptyMap()) },
        recordingList,
        settingsRepository.settings.map { it.callNamePattern }.distinctUntilChanged(),
    ) { library, voices, visible, callPattern ->
        if (visible == null) {
            null
        } else {
            val shown = visible.mapTo(HashSet()) { it.id }
            val organized = LibraryOrganizer.organize(library, voices, ZoneId.systemDefault(), callPattern)
            OrganizedLibrary(
                entries = organized.entries.filter { it.recording.id in shown },
                people = organized.people
                    .map { p -> p.copy(entries = p.entries.filter { it.recording.id in shown }) }
                    .filter { it.entries.isNotEmpty() },
                unidentified = organized.unidentified.filter { it.recording.id in shown },
            )
        }
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Tag ids of the watched-folder rules; call cards hide these tags. */
    val watchedTagIds: StateFlow<Set<Long>> = settingsRepository.settings
        .map { it.watchedFolderTags.values.toSet() }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    init {
        viewModelScope.launch {
            recordings.observeLibrary().catch { emit(emptyList()) }.collect { list ->
                _library.value = list
                val ids = list.mapTo(HashSet()) { it.id }
                _selected.update { current -> if (current.all { it in ids }) current else current.filterTo(HashSet()) { it in ids } }
            }
        }
        viewModelScope.launch {
            tagRepository.observeTags().catch { emit(emptyList()) }.collect { list ->
                val ids = list.mapTo(HashSet()) { it.id }
                _tagFilter.update { current -> if (current.all { it in ids }) current else current.filterTo(HashSet()) { it in ids } }
            }
        }
    }

    private fun hasCredentials(config: ProviderConfig): Boolean {
        // A custom OpenAI-compatible endpoint (LAN/Ollama) commonly runs without a key.
        if (config.type == ProviderType.OPENAI_COMPATIBLE && config.baseUrl.isNotBlank()) return true
        return secretStore.has(config.type)
    }

    fun recheckCredentials() {
        keyRecheck.update { it + 1 }
    }

    fun setQuery(query: String) {
        _query.value = query
    }

    fun toggleTagFilter(tagId: Long) {
        _tagFilter.update { if (tagId in it) it - tagId else it + tagId }
    }

    fun clearTagFilter() {
        _tagFilter.value = emptySet()
    }

    /** Caller must already hold RECORD_AUDIO. */
    fun startRecording() {
        try {
            recorder.start(_selectedPresetId.value)
            _selectedPresetId.value = null
        } catch (e: Exception) {
            _events.trySend(LibraryEvent.StartFailed(e.message))
        }
    }

    fun pauseRecording() = recorder.pause()

    fun resumeRecording() = recorder.resume()

    fun stopRecording() = recorder.stop()

    fun importUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _importing.update { it + 1 }
            try {
                var imported = 0
                var lastError: String? = null
                var failed = false
                for (uri in uris) {
                    try {
                        importer.import(uri)
                        imported++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failed = true
                        lastError = e.message ?: e::class.java.simpleName
                    }
                }
                if (imported > 0) _events.trySend(LibraryEvent.ImportSucceeded(imported))
                if (failed) _events.trySend(LibraryEvent.ImportFailed(lastError))
            } finally {
                _importing.update { it - 1 }
            }
        }
    }

    fun rename(id: Long, title: String) {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch { recordings.rename(id, trimmed) }
    }

    fun delete(id: Long) {
        pipeline.cancel(id)
        viewModelScope.launch { recordings.delete(id) }
    }

    fun retranscribe(id: Long) = pipeline.transcribe(id)

    /** Summary of a group goes through the merge pipeline (transcribes missing parts first). */
    fun summarize(recording: Recording) =
        if (recording.source == RecordingSource.GROUP) pipeline.mergeSummarize(recording.id) else pipeline.summarize(recording.id, null)

    fun cancel(id: Long) = pipeline.cancel(id)

    // ---------------------------------------------------------------- batch actions

    fun toggleSelected(id: Long) {
        _selected.update { if (id in it) it - id else it + id }
    }

    fun selectAll(ids: List<Long>) {
        _selected.update { it + ids }
    }

    fun clearSelection() {
        _selected.value = emptySet()
    }

    /** The selected recordings, for the merge dialog. */
    fun selectedForMerge(): List<Recording> {
        val ids = _selected.value
        return _library.value.filter { it.id in ids }
    }

    /** Merges the selected recordings into one group (playback order = [orderedIds]), then summarizes it. */
    fun mergeSelected(orderedIds: List<Long>, title: String, presetId: String) {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return
        _selected.value = emptySet()
        viewModelScope.launch {
            try {
                val groupId = groupRepository.merge(orderedIds, trimmed, presetId)
                pipeline.mergeSummarize(groupId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _events.trySend(LibraryEvent.MergeFailed(e.message))
            }
        }
    }

    private fun takeSelected(): List<Recording> {
        val ids = _selected.value
        _selected.value = emptySet()
        return _library.value.filter { it.id in ids }
    }

    private fun Recording.transcriptBusy() = transcriptStatus.busy()
    private fun Recording.summaryBusy() = summaryStatus.busy()
    private fun StageStatus.busy() = this == StageStatus.QUEUED || this == StageStatus.RUNNING

    fun summarizeSelected() {
        val targets = takeSelected()
        var started = 0
        var noTranscript = 0
        var busy = 0
        for (r in targets) {
            when {
                r.source == RecordingSource.GROUP -> when {
                    r.summaryBusy() || r.transcriptBusy() -> busy++
                    else -> {
                        pipeline.mergeSummarize(r.id)
                        started++
                    }
                }
                r.transcriptStatus != StageStatus.DONE -> noTranscript++
                r.summaryBusy() -> busy++
                else -> {
                    pipeline.summarize(r.id, null)
                    started++
                }
            }
        }
        _events.trySend(LibraryEvent.BatchSummarize(started, noTranscript, busy))
    }

    fun retagSelected() {
        val targets = takeSelected()
        val skipped = targets.count { r ->
            r.summaryBusy() || r.transcriptBusy() ||
                (r.summaryStatus != StageStatus.DONE && r.transcriptStatus != StageStatus.DONE)
        }
        val runnable = targets.filterNot { r ->
            r.summaryBusy() || r.transcriptBusy() ||
                (r.summaryStatus != StageStatus.DONE && r.transcriptStatus != StageStatus.DONE)
        }
        viewModelScope.launch {
            var done = 0
            var failed = 0
            for (r in runnable) {
                try {
                    summarizer.generateSubtitle(r.id)
                    done++
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failed++
                }
            }
            _events.trySend(LibraryEvent.BatchRetag(done, failed, skipped))
        }
    }

    fun transcribeSelected() {
        val targets = takeSelected()
        var started = 0
        var busy = 0
        for (r in targets) {
            if (r.source == RecordingSource.GROUP || r.transcriptBusy() || r.summaryBusy()) {
                busy++
            } else {
                pipeline.transcribe(r.id)
                started++
            }
        }
        _events.trySend(LibraryEvent.BatchTranscribe(started, busy))
    }

    fun cancelSelected() {
        val running = takeSelected().filter { it.transcriptBusy() || it.summaryBusy() }
        running.forEach { pipeline.cancel(it.id) }
        _events.trySend(LibraryEvent.BatchCancelled(running.size))
    }

    fun deleteSelected() {
        val targets = takeSelected()
        targets.forEach { pipeline.cancel(it.id) }
        viewModelScope.launch {
            var deleted = 0
            for (r in targets) {
                try {
                    recordings.delete(r.id)
                    deleted++
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Remaining rows are still attempted; the count reports what actually went.
                }
            }
            _events.trySend(LibraryEvent.BatchDeleted(deleted))
        }
    }

    /** One Markdown file with the summaries of the selected recordings, shared as a FileProvider uri. */
    fun shareSelected() {
        val targets = takeSelected()
        val withSummary = targets.filter { it.summaryStatus == StageStatus.DONE }
        val skipped = targets.size - withSummary.size
        viewModelScope.launch {
            if (withSummary.isEmpty()) {
                _events.trySend(LibraryEvent.ShareNothing)
                return@launch
            }
            try {
                val markdown = withSummary
                    .map { exporter.toMarkdown(it.id, includeTranscript = false) }
                    .joinToString("\n\n---\n\n")
                val uri = withContext(Dispatchers.IO) {
                    val dir = File(appContext.cacheDir, "export").apply { mkdirs() }
                    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())
                    val file = File(dir, "summaries-$stamp.md")
                    file.writeText(markdown, Charsets.UTF_8)
                    FileProvider.getUriForFile(appContext, "${appContext.packageName}.fileprovider", file)
                }
                _events.trySend(LibraryEvent.ShareReady(uri, withSummary.size, skipped))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _events.trySend(LibraryEvent.ShareFailed(e.message))
            }
        }
    }
}
