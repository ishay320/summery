package com.ishay.summery.ui.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ishay.summery.domain.EnrollState
import com.ishay.summery.domain.ModelManager
import com.ishay.summery.domain.SettingsRepository
import com.ishay.summery.domain.SpeakerPerson
import com.ishay.summery.domain.SpeakerPersonDetail
import com.ishay.summery.domain.SpeakerRegistry
import com.ishay.summery.domain.VoiceEnroller
import com.ishay.summery.domain.VoiceSample
import com.ishay.summery.ui.detail.AudioPlayerHolder
import com.ishay.summery.ui.detail.AudioSegment
import com.ishay.summery.ui.detail.PlayerUiState
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@HiltViewModel
class PeopleViewModel @Inject constructor(
    @ApplicationContext context: Context,
    private val registry: SpeakerRegistry,
    private val enroller: VoiceEnroller,
    private val settingsRepository: SettingsRepository,
    private val modelManager: ModelManager,
) : ViewModel() {

    /** Null while the first emission is pending. */
    val people: StateFlow<List<SpeakerPerson>?> =
        registry.observePeople().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _selection = MutableStateFlow<Set<Long>>(emptySet())

    /** Ids of the people selected in the list (kept across rotation). */
    val selection: StateFlow<Set<Long>> = _selection.asStateFlow()

    init {
        // Drop selected people that were deleted or merged away.
        viewModelScope.launch {
            people.filterNotNull().collect { list ->
                val ids = list.map { it.id }.toSet()
                _selection.update { current -> current.filterTo(HashSet()) { it in ids } }
            }
        }
    }

    val enrollState: StateFlow<EnrollState> = enroller.state

    private val _enrollMergedInto = MutableStateFlow<String?>(null)

    /** Name of the saved person this enrollment merges into (the name already existed); null for a new person. */
    val enrollMergedInto: StateFlow<String?> = _enrollMergedInto.asStateFlow()

    /** True when the embedding model selected in settings is installed. */
    val embeddingReady: StateFlow<Boolean> = combine(
        settingsRepository.settings.map { it.diarization.embeddingModelId }.distinctUntilChanged(),
        modelManager.observeInstalled(),
    ) { modelId, _ -> modelId }
        .mapLatest { modelId -> modelId != null && modelManager.pathOf(modelId) != null }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    fun toggleSelected(personId: Long) {
        _selection.update { if (personId in it) it - personId else it + personId }
    }

    fun selectAll(personIds: Collection<Long>) {
        _selection.value = personIds.toSet()
    }

    fun clearSelection() {
        _selection.value = emptySet()
    }

    /** Gallery exemplars and recordings of the given people (for the detail sheet and the comparison). */
    suspend fun details(personIds: List<Long>): List<SpeakerPersonDetail> = registry.details(personIds)

    private val player = AudioPlayerHolder(context, viewModelScope)
    val playerState: StateFlow<PlayerUiState> = player.state

    private val _playingSample = MutableStateFlow<Long?>(null)

    /** The sample last started; it is sounding while [playerState] says playing. */
    val playingSample: StateFlow<Long?> = _playingSample.asStateFlow()

    /** Plays everything the sample's speaker says in its recording, or stops it when it is already sounding. */
    fun toggleSample(sample: VoiceSample) {
        val clip = sample.clip ?: return
        if (_playingSample.value == sample.id && player.state.value.isPlaying) {
            player.pause()
            return
        }
        _playingSample.value = sample.id
        player.load(listOf(AudioSegment(clip.audioPath, clip.durationMs)))
        player.playRanges(clip.parts)
    }

    fun stopSample() {
        _playingSample.value = null
        player.unload()
    }

    fun removeVoice(voiceId: Long, clearName: Boolean) {
        stopSample()
        viewModelScope.launch { registry.removeVoice(voiceId, clearName) }
    }

    override fun onCleared() = player.release()

    fun rename(personId: Long, name: String) {
        viewModelScope.launch { registry.renamePerson(personId, name.trim()) }
    }

    fun delete(personId: Long) {
        viewModelScope.launch { registry.deletePerson(personId) }
    }

    fun deleteSelected() {
        val ids = _selection.value.toList()
        _selection.value = emptySet()
        viewModelScope.launch { ids.forEach { registry.deletePerson(it) } }
    }

    fun merge(from: Long, into: Long) {
        viewModelScope.launch { registry.mergePeople(from, into) }
    }

    /** Merges every person of [from] into [into] (one at a time) and clears the selection. */
    fun mergeSelected(into: Long) {
        val from = _selection.value - into
        _selection.value = emptySet()
        viewModelScope.launch { from.forEach { registry.mergePeople(it, into) } }
    }

    fun startEnroll(name: String) {
        val trimmed = name.trim()
        viewModelScope.launch {
            _enrollMergedInto.value = registry.findByName(trimmed)?.name
            enroller.start(trimmed)
        }
    }

    fun cancelEnroll() = enroller.cancel()

    fun resetEnroll() = enroller.reset()
}
