package com.ishay.summery.ui.settings

import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.ishay.summery.R
import com.ishay.summery.domain.DiarizationSettings
import com.ishay.summery.domain.DownloadStatus
import com.ishay.summery.domain.ModelKind
import com.ishay.summery.domain.ModelManager
import com.ishay.summery.domain.ModelSpec
import com.ishay.summery.domain.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private const val SLIDER_DEBOUNCE_MS = 300L
private val SPEAKER_CHOICES = listOf(2, 3, 4, 5, 6)
private const val MAX_SPEAKERS = 20
private const val PYANNOTE_EMBEDDING_ID = "dia-emb-wespeaker-resnet34-lm"
private const val PYANNOTE_THRESHOLD = 0.7f

data class DiarizationModelsUi(
    val segmentation: List<ModelRow>,
    val embedding: List<ModelRow>,
    val wifiOnly: Boolean,
    val onMeteredNetwork: Boolean,
    val segmentationReady: Boolean,
    val embeddingReady: Boolean,
)

@HiltViewModel
class DiarizationViewModel @Inject constructor(
    @ApplicationContext context: Context,
    private val models: ModelManager,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    val ui: StateFlow<DiarizationModelsUi?> = combine(
        models.observeInstalled(),
        models.observeDownloads(),
        settingsRepository.settings,
        unmeteredFlow(context),
    ) { installed, downloads, settings, unmetered ->
        val installedById = installed.associateBy { it.id }
        fun rows(kind: ModelKind, activeId: String?) = models.catalog
            .filter { it.kind == kind }
            .distinctBy { it.id }
            .map { ModelRow(it, installedById[it.id], downloads[it.id], it.id == activeId) }

        val dia = settings.diarization
        DiarizationModelsUi(
            segmentation = rows(ModelKind.SPEAKER_SEGMENTATION, dia.segmentationModelId),
            embedding = rows(ModelKind.SPEAKER_EMBEDDING, dia.embeddingModelId),
            wifiOnly = settings.wifiOnlyDownloads,
            onMeteredNetwork = !unmetered,
            segmentationReady = dia.segmentationModelId?.let { it in installedById } == true,
            embeddingReady = dia.embeddingModelId?.let { it in installedById } == true,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun download(id: String) = models.enqueueDownload(id)

    fun cancel(id: String) = models.cancelDownload(id)

    fun delete(id: String) {
        viewModelScope.launch { models.delete(id) }
    }

    fun use(kind: ModelKind, id: String) {
        settingsWriteScope.launch {
            settingsRepository.update {
                val dia = it.diarization
                it.copy(
                    diarization = if (kind == ModelKind.SPEAKER_SEGMENTATION) {
                        dia.copy(segmentationModelId = id)
                    } else {
                        dia.copy(embeddingModelId = id)
                    },
                )
            }
        }
    }
}

@Composable
fun DiarizationSettingsScreen(onBack: () -> Unit) {
    val settingsVm: SettingsViewModel = hiltViewModel()
    val modelsVm: DiarizationViewModel = hiltViewModel()
    val settings by settingsVm.settings.collectAsStateWithLifecycle()
    val modelsUi by modelsVm.ui.collectAsStateWithLifecycle()
    var deleteTarget by remember { mutableStateOf<ModelSpec?>(null) }

    fun updateDia(change: (DiarizationSettings) -> DiarizationSettings) {
        settingsVm.update { it.copy(diarization = change(it.diarization)) }
    }

    SettingsScaffold(title = stringResource(R.string.set_dia_title), onBack = onBack) {
        val s = settings
        val ui = modelsUi
        if (s == null || ui == null) {
            LoadingBox()
            return@SettingsScaffold
        }
        val dia = s.diarization
        ScrollColumn {
            SwitchRow(
                title = stringResource(R.string.set_dia_enable),
                supporting = stringResource(R.string.set_dia_enable_desc),
                checked = dia.enabled,
                onCheckedChange = { value -> updateDia { it.copy(enabled = value) } },
            )
            SwitchRow(
                title = stringResource(R.string.set_dia_auto_run),
                supporting = stringResource(R.string.set_dia_auto_run_desc),
                checked = dia.autoRun,
                onCheckedChange = { value -> updateDia { it.copy(autoRun = value) } },
            )

            if (dia.enabled && (!ui.segmentationReady || !ui.embeddingReady)) {
                Card(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                ) {
                    Text(
                        stringResource(R.string.set_dia_models_missing),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }

            SectionHeader(stringResource(R.string.set_dia_segmentation))
            ModelGroup(ui.segmentation, ui, modelsVm, ModelKind.SPEAKER_SEGMENTATION) { deleteTarget = it }
            SectionHeader(stringResource(R.string.set_dia_embedding))
            ModelGroup(ui.embedding, ui, modelsVm, ModelKind.SPEAKER_EMBEDDING) { deleteTarget = it }

            SectionHeader(stringResource(R.string.set_dia_preset_section))
            OutlinedButton(
                onClick = {
                    val embeddingInCatalog = ui.embedding.firstOrNull { it.spec.id == PYANNOTE_EMBEDDING_ID }
                    updateDia {
                        it.copy(
                            embeddingModelId = if (embeddingInCatalog != null) PYANNOTE_EMBEDDING_ID else it.embeddingModelId,
                            numSpeakers = 0,
                            clusterThreshold = PYANNOTE_THRESHOLD,
                            minDurationOffSec = 0f,
                        )
                    }
                    if (embeddingInCatalog != null && embeddingInCatalog.installed == null &&
                        embeddingInCatalog.download?.status.let { it != DownloadStatus.DOWNLOADING && it != DownloadStatus.QUEUED && it != DownloadStatus.VERIFYING }
                    ) {
                        modelsVm.download(PYANNOTE_EMBEDDING_ID)
                    }
                },
                modifier = Modifier.padding(horizontal = 16.dp),
            ) { Text(stringResource(R.string.set_dia_preset_pyannote)) }
            HelperText(stringResource(R.string.set_dia_preset_note))
            HelperText(stringResource(R.string.set_dia_preset_threshold_note))
            if (ui.embedding.none { it.spec.id == PYANNOTE_EMBEDDING_ID }) {
                HelperText(stringResource(R.string.set_dia_preset_missing))
            }

            SectionHeader(stringResource(R.string.set_dia_speakers))
            SpeakerCountChooser(dia.numSpeakers) { value -> updateDia { it.copy(numSpeakers = value) } }

            val auto = dia.numSpeakers == 0
            SectionHeader(stringResource(R.string.set_dia_sensitivity))
            DebouncedSlider(
                value = dia.clusterThreshold,
                onCommit = { value -> updateDia { it.copy(clusterThreshold = value) } },
                range = 0.3f..0.9f,
                steps = 11,
                enabled = auto,
                valueText = { String.format("%.2f", it) },
            )
            HelperText(stringResource(R.string.set_dia_sensitivity_help))

            SectionHeader(stringResource(R.string.set_dia_min_turn))
            DebouncedSlider(
                value = dia.minDurationOnSec,
                onCommit = { value -> updateDia { it.copy(minDurationOnSec = value) } },
                range = 0f..1f,
                steps = 19,
                valueText = { String.format("%.2f s", it) },
            )
            HelperText(stringResource(R.string.set_dia_min_turn_help))

            SectionHeader(stringResource(R.string.set_dia_merge))
            DebouncedSlider(
                value = dia.minDurationOffSec,
                onCommit = { value -> updateDia { it.copy(minDurationOffSec = value) } },
                range = 0f..2f,
                steps = 19,
                valueText = { String.format("%.1f s", it) },
            )
            HelperText(stringResource(R.string.set_dia_merge_help))

            SectionHeader(stringResource(R.string.set_dia_threads))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.padding(horizontal = 16.dp),
            ) {
                OutlinedButton(
                    enabled = dia.threads > 0,
                    onClick = { updateDia { it.copy(threads = (it.threads - 1).coerceAtLeast(0)) } },
                ) { Text("−") }
                Text(
                    if (dia.threads == 0) stringResource(R.string.set_options_threads_auto) else dia.threads.toString(),
                    style = MaterialTheme.typography.titleMedium,
                )
                OutlinedButton(
                    enabled = dia.threads < MAX_THREADS_DIA,
                    onClick = { updateDia { it.copy(threads = (it.threads + 1).coerceAtMost(MAX_THREADS_DIA)) } },
                ) { Text("+") }
            }

            SwitchRow(
                title = stringResource(R.string.set_dia_labels),
                supporting = stringResource(R.string.set_dia_labels_desc),
                checked = dia.labelsInSummary,
                onCheckedChange = { value -> updateDia { it.copy(labelsInSummary = value) } },
            )

            OutlinedButton(
                onClick = {
                    updateDia {
                        DiarizationSettings().copy(
                            enabled = it.enabled,
                            segmentationModelId = it.segmentationModelId,
                            embeddingModelId = it.embeddingModelId,
                        )
                    }
                },
                modifier = Modifier.padding(16.dp),
            ) { Text(stringResource(R.string.set_dia_reset)) }
        }
    }

    deleteTarget?.let { spec ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.set_models_delete_title)) },
            text = { Text(stringResource(R.string.set_models_delete_body, spec.label)) },
            confirmButton = {
                TextButton(onClick = { deleteTarget = null; modelsVm.delete(spec.id) }) {
                    Text(stringResource(R.string.set_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text(stringResource(R.string.set_cancel)) }
            },
        )
    }
}

private const val MAX_THREADS_DIA = 4

@Composable
private fun ModelGroup(
    rows: List<ModelRow>,
    ui: DiarizationModelsUi,
    vm: DiarizationViewModel,
    kind: ModelKind,
    onDelete: (ModelSpec) -> Unit,
) {
    if (rows.isEmpty()) {
        HelperText(stringResource(R.string.set_dia_no_models))
        return
    }
    Column(Modifier.fillMaxWidth()) {
        rows.forEach { row ->
            ModelRowItem(
                row = row,
                waitingForWifi = ui.wifiOnly && ui.onMeteredNetwork,
                deviceRamMb = Long.MAX_VALUE,
                onDownload = { vm.download(row.spec.id) },
                onCancel = { vm.cancel(row.spec.id) },
                onUse = { vm.use(kind, row.spec.id) },
                onDelete = { onDelete(row.spec) },
            )
            HorizontalDivider()
        }
    }
}

@Composable
private fun SpeakerCountChooser(numSpeakers: Int, onChange: (Int) -> Unit) {
    var customMode by remember { mutableStateOf(numSpeakers == 1 || numSpeakers > SPEAKER_CHOICES.last()) }
    val custom = customMode || numSpeakers == 1 || numSpeakers > SPEAKER_CHOICES.last()
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
    ) {
        FilterChip(
            selected = !custom && numSpeakers == 0,
            onClick = { customMode = false; onChange(0) },
            label = { Text(stringResource(R.string.set_dia_speakers_auto)) },
        )
        SPEAKER_CHOICES.forEach { n ->
            FilterChip(
                selected = !custom && numSpeakers == n,
                onClick = { customMode = false; onChange(n) },
                label = { Text(n.toString()) },
            )
        }
        FilterChip(
            selected = custom,
            onClick = { customMode = true },
            label = { Text(stringResource(R.string.set_dia_speakers_custom)) },
        )
    }
    if (custom) {
        DebouncedTextField(
            value = if (numSpeakers > 0) numSpeakers.toString() else "",
            onCommit = { text -> text.trim().toIntOrNull()?.let { onChange(it.coerceIn(1, MAX_SPEAKERS)) } },
            label = stringResource(R.string.set_dia_speakers_custom_field),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = FieldModifier,
        )
    }
    HelperText(stringResource(R.string.set_dia_speakers_help))
}

/** Slider with local state that commits [SLIDER_DEBOUNCE_MS] after the last move; external changes replace it. */
@Composable
private fun DebouncedSlider(
    value: Float,
    onCommit: (Float) -> Unit,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    valueText: (Float) -> String,
    enabled: Boolean = true,
) {
    var local by remember { mutableFloatStateOf(value) }
    var committed by remember { mutableFloatStateOf(value) }
    val latestLocal by rememberUpdatedState(local)
    val latestCommit by rememberUpdatedState(onCommit)

    fun quantized(v: Float) = (v * 100f).roundToInt() / 100f

    LaunchedEffect(value) {
        if (quantized(value) != quantized(committed)) {
            local = value
            committed = value
        }
    }
    LaunchedEffect(local) {
        if (quantized(local) != quantized(committed)) {
            delay(SLIDER_DEBOUNCE_MS)
            committed = local
            latestCommit(quantized(local))
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            if (quantized(latestLocal) != quantized(committed)) latestCommit(quantized(latestLocal))
        }
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
    ) {
        Slider(
            value = local,
            onValueChange = { local = it },
            valueRange = range,
            steps = steps,
            enabled = enabled,
            modifier = Modifier.weight(1f),
        )
        Text(
            valueText(local),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(start = 16.dp),
        )
    }
}
