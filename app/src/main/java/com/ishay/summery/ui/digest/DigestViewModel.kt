package com.ishay.summery.ui.digest

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ishay.summery.domain.Digest
import com.ishay.summery.domain.DigestEstimate
import com.ishay.summery.domain.DigestKind
import com.ishay.summery.domain.DigestRange
import com.ishay.summery.domain.DigestRepository
import com.ishay.summery.domain.DigestRequest
import com.ishay.summery.domain.DigestScheduler
import com.ishay.summery.domain.DigestSource
import com.ishay.summery.domain.Pipeline
import com.ishay.summery.domain.Recording
import com.ishay.summery.domain.RecordingRepository
import com.ishay.summery.domain.RecordingSource
import com.ishay.summery.domain.SettingsRepository
import com.ishay.summery.domain.SpeakerRegistry
import com.ishay.summery.domain.SummaryRepository
import com.ishay.summery.domain.SummaryStamp
import com.ishay.summery.domain.Task
import com.ishay.summery.domain.TaskRepository
import com.ishay.summery.domain.digestDayKey
import com.ishay.summery.domain.newTaskTarget
import com.ishay.summery.ui.library.LibraryOrganizer
import com.ishay.summery.ui.library.OrganizedLibrary
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** A recording of a digest's day or person. [stamp] = its saved summary, null when it has none. */
data class DigestMember(
    val id: Long,
    val title: String,
    val startMs: Long,
    val recording: Recording,
    val stamp: SummaryStamp?,
)

/**
 * The open day or person. [members] oldest first. [unchecked] = recordings left out of the next generation.
 * [range] is always ALL for a day.
 */
data class DigestUiState(
    val kind: DigestKind,
    val key: String,
    val title: String,
    val owner: String?,
    val members: List<DigestMember>,
    val digest: Digest?,
    val range: DigestRange,
    val unchecked: Set<Long>,
)

private data class DigestTarget(val kind: DigestKind, val key: String)

/** The user's choices for the open target; null = not chosen yet, so the value comes from the last request. */
private data class DigestPicks(val range: DigestRange? = null, val unchecked: Set<Long>? = null)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class DigestViewModel @Inject constructor(
    private val recordings: RecordingRepository,
    private val speakerRegistry: SpeakerRegistry,
    private val settingsRepository: SettingsRepository,
    private val summaries: SummaryRepository,
    private val digests: DigestRepository,
    private val scheduler: DigestScheduler,
    private val pipeline: Pipeline,
    private val tasks: TaskRepository,
) : ViewModel() {

    private val target = MutableStateFlow<DigestTarget?>(null)
    private val picks = MutableStateFlow(DigestPicks())

    private val organized: Flow<OrganizedLibrary> = combine(
        recordings.observeLibrary().catch { emit(emptyList()) },
        speakerRegistry.observeRecordingVoices().catch { emit(emptyMap()) },
        settingsRepository.settings.map { it.callNamePattern }.distinctUntilChanged(),
    ) { library, voices, callPattern ->
        LibraryOrganizer.organize(library, voices, ZoneId.systemDefault(), callPattern)
    }.flowOn(Dispatchers.Default)

    private val stamps: Flow<Map<Long, SummaryStamp>> = summaries.observeStamps()
        .catch { emit(emptyList()) }
        .map { list -> list.associateBy { it.recordingId } }

    private val digest: Flow<Digest?> = target.flatMapLatest { t ->
        if (t == null) flowOf(null) else digests.observe(t.kind, t.key)
    }

    val state: StateFlow<DigestUiState?> = combine(target, picks, digest, organized, stamps) { t, pick, current, library, stampById ->
        t?.let { build(it, pick, current, library, stampById) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _added = Channel<Int>(Channel.BUFFERED)
    /** Emits how many tasks [addTasks] stored. */
    val added: Flow<Int> = _added.receiveAsFlow()

    /** Sets the day or person to show. Choices reset when it changes; calling it again for the same target keeps them. */
    fun open(kind: DigestKind, key: String) {
        val next = DigestTarget(kind, key)
        if (target.value == next) return
        picks.value = DigestPicks()
        target.value = next
    }

    fun setRange(range: DigestRange) {
        val current = state.value ?: return
        picks.value = DigestPicks(range = range, unchecked = current.unchecked)
    }

    fun toggleIncluded(recordingId: Long) {
        val current = state.value ?: return
        val unchecked = if (recordingId in current.unchecked) current.unchecked - recordingId else current.unchecked + recordingId
        picks.value = DigestPicks(range = current.range, unchecked = unchecked)
    }

    /** Summaries the digest would use for [summaryChars] of text. */
    fun estimate(summaryChars: Int): DigestEstimate = scheduler.estimate(summaryChars)

    /** Starts a generation from the members that have a summary and fall in the range; the unchecked ones are listed but not used. */
    fun generate() {
        val current = state.value ?: return
        val since = digestSinceMs(current.range, System.currentTimeMillis())
        val sources = current.members.mapNotNull { member ->
            val stamp = member.stamp ?: return@mapNotNull null
            if (member.startMs < since) return@mapNotNull null
            DigestSource(member.id, member.title, member.startMs, stamp.createdAt, included = member.id !in current.unchecked)
        }
        if (sources.none { it.included }) return
        val request = DigestRequest(
            kind = current.kind,
            key = current.key,
            title = current.title,
            range = current.range,
            sinceMs = since,
            sources = sources,
            ownerName = current.owner,
        )
        viewModelScope.launch { scheduler.generate(request) }
    }

    fun cancel() {
        val t = target.value ?: return
        viewModelScope.launch { scheduler.cancel(t.kind, t.key) }
    }

    fun dismissError() = cancel()

    fun retry() {
        val pending = state.value?.digest?.pending ?: return
        viewModelScope.launch { scheduler.generate(pending) }
    }

    fun delete() {
        val t = target.value ?: return
        viewModelScope.launch {
            scheduler.cancel(t.kind, t.key)
            digests.delete(t.kind, t.key)
        }
    }

    fun summarize(recording: Recording) {
        if (recording.source == RecordingSource.GROUP) {
            pipeline.mergeSummarize(recording.id)
        } else {
            pipeline.summarize(recording.id, null)
        }
    }

    /** Stores each task line of [lines] as a task of the default target, linked to its first cited recording when that still exists. */
    fun addTasks(lines: List<DigestLine>) {
        val cited = state.value?.digest?.result?.request?.cited ?: return
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val taskTarget = settingsRepository.current().newTaskTarget()
            var stored = 0
            for (line in lines) {
                if (!line.task) continue
                val title = plainTitle(line.markdown)
                if (title.isEmpty()) continue
                val sourceId = line.cites.firstOrNull()
                    ?.let { cited.getOrNull(it - 1)?.recordingId }
                    ?.takeIf { recordings.get(it) != null }
                tasks.insert(
                    Task(
                        title = title,
                        createdAt = now,
                        updatedAt = now,
                        sourceRecordingId = sourceId,
                        source = taskTarget.source,
                        listId = taskTarget.listId,
                    ),
                )
                stored++
            }
            _added.send(stored)
        }
    }

    private fun build(
        t: DigestTarget,
        pick: DigestPicks,
        current: Digest?,
        library: OrganizedLibrary,
        stampById: Map<Long, SummaryStamp>,
    ): DigestUiState {
        val group = library.people.find { it.key == t.key }
        val entries = when (t.kind) {
            DigestKind.DAY -> library.entries.filter { digestDayKey(it.startMs) == t.key }
            DigestKind.PERSON -> group?.entries ?: emptyList()
        }
        val members = entries.sortedBy { it.startMs }.map { entry ->
            DigestMember(
                id = entry.recording.id,
                title = entry.name,
                startMs = entry.startMs,
                recording = entry.recording,
                stamp = stampById[entry.recording.id],
            )
        }
        val request = current?.pending ?: current?.result?.request
        val range = when (t.kind) {
            DigestKind.DAY -> DigestRange.ALL
            DigestKind.PERSON -> pick.range ?: request?.range ?: DigestRange.MONTH
        }
        val unchecked = pick.unchecked
            ?: (request?.sources ?: emptyList()).filterNot { it.included }.mapTo(HashSet()) { it.recordingId }
        val title = when (t.kind) {
            DigestKind.DAY -> LocalDate.parse(t.key).format(DateTimeFormatter.ofPattern("EEE dd/MM/yyyy", Locale.getDefault()))
            DigestKind.PERSON -> group?.name ?: t.key
        }
        return DigestUiState(
            kind = t.kind,
            key = t.key,
            title = title,
            owner = library.owner,
            members = members,
            digest = current,
            range = range,
            unchecked = unchecked,
        )
    }

    private fun plainTitle(markdown: String): String =
        markdown.replace("**", "").replace("*", "").replace("`", "").trim()
}
