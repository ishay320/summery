package com.ishay.summery.ui.settings

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.ishay.summery.R
import com.ishay.summery.domain.DiarizationSettings
import com.ishay.summery.domain.ModelKind
import com.ishay.summery.domain.ModelManager
import com.ishay.summery.domain.ModelSpec
import com.ishay.summery.domain.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class DiarizationModelsUi(
    val embedding: List<ModelRow>,
    val wifiOnly: Boolean,
    val onMeteredNetwork: Boolean,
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
        fun rows(activeId: String?) = models.catalog
            .filter { it.kind == ModelKind.SPEAKER_EMBEDDING }
            .distinctBy { it.id }
            .map { ModelRow(it, installedById[it.id], downloads[it.id], it.id == activeId) }

        val dia = settings.diarization
        DiarizationModelsUi(
            embedding = rows(dia.embeddingModelId),
            wifiOnly = settings.wifiOnlyDownloads,
            onMeteredNetwork = !unmetered,
            embeddingReady = dia.embeddingModelId?.let { it in installedById } == true,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun download(id: String) = models.enqueueDownload(id)

    fun cancel(id: String) = models.cancelDownload(id)

    fun delete(id: String) {
        viewModelScope.launch { models.delete(id) }
    }

    fun use(id: String) {
        settingsWriteScope.launch {
            settingsRepository.update { it.copy(diarization = it.diarization.copy(embeddingModelId = id)) }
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

            if (dia.enabled && !ui.embeddingReady) {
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

            SectionHeader(stringResource(R.string.set_dia_embedding))
            ModelGroup(ui.embedding, ui, modelsVm) { deleteTarget = it }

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
                        DiarizationSettings().copy(enabled = it.enabled, embeddingModelId = it.embeddingModelId)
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
                onUse = { vm.use(row.spec.id) },
                onDelete = { onDelete(row.spec) },
            )
            HorizontalDivider()
        }
    }
}
