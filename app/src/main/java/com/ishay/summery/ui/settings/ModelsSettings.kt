package com.ishay.summery.ui.settings

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.RadioButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.ishay.summery.R
import com.ishay.summery.domain.DownloadState
import com.ishay.summery.domain.DownloadStatus
import com.ishay.summery.domain.InstalledModel
import com.ishay.summery.domain.ModelKind
import com.ishay.summery.domain.ModelManager
import com.ishay.summery.domain.ModelSpec
import com.ishay.summery.domain.SettingsRepository
import com.ishay.summery.domain.TranscriptionEngine
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ModelRow(
    val spec: ModelSpec,
    val installed: InstalledModel?,
    val download: DownloadState?,
    val active: Boolean,
)

data class ModelsUi(
    val rows: List<ModelRow>,
    val zipformerRows: List<ModelRow>,
    val engine: TranscriptionEngine,
    val liveTranscribe: Boolean,
    val zipformerReady: Boolean,
    val wifiOnly: Boolean,
    /** True when the current default network is metered or absent. */
    val onMeteredNetwork: Boolean,
)

@HiltViewModel
class ModelsViewModel @Inject constructor(
    @ApplicationContext context: Context,
    private val models: ModelManager,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    val deviceRamMb: Long = run {
        val info = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(info)
        info.totalMem / 1_048_576L
    }

    private val added = MutableStateFlow<List<ModelSpec>>(emptyList())
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    val ui: StateFlow<ModelsUi?> = combine(
        models.observeInstalled(),
        models.observeDownloads(),
        settingsRepository.settings,
        added,
        unmeteredFlow(context),
    ) { installed, downloads, settings, addedSpecs, unmetered ->
        val all = (models.catalog + addedSpecs).distinctBy { it.id }
        val specs = all.filter { it.kind == ModelKind.WHISPER }.toMutableList()
        val known = all.mapTo(HashSet()) { it.id }
        // Models present on disk or downloading but absent from the catalog (e.g. custom ones after restart).
        installed.filter { it.id !in known }.forEach {
            specs += ModelSpec(it.id, it.id, "", "", it.sizeBytes, null, 0)
            known += it.id
        }
        downloads.values.filter { it.modelId !in known }.forEach {
            specs += ModelSpec(it.modelId, it.modelId, "", "", it.totalBytes, null, 0)
            known += it.modelId
        }
        val installedById = installed.associateBy { it.id }
        ModelsUi(
            rows = specs.map { ModelRow(it, installedById[it.id], downloads[it.id], it.id == settings.activeModelId) },
            zipformerRows = all.filter { it.kind == ModelKind.ASR_ZIPFORMER }
                .map { ModelRow(it, installedById[it.id], downloads[it.id], it.id == settings.zipformerModelId) },
            engine = settings.transcriptionEngine,
            liveTranscribe = settings.liveTranscribe,
            zipformerReady = settings.zipformerModelId?.let { it in installedById } == true,
            wifiOnly = settings.wifiOnlyDownloads,
            onMeteredNetwork = !unmetered,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun setWifiOnly(value: Boolean) {
        settingsWriteScope.launch { settingsRepository.update { it.copy(wifiOnlyDownloads = value) } }
    }

    fun download(id: String) = models.enqueueDownload(id)

    fun cancel(id: String) = models.cancelDownload(id)

    fun use(id: String) {
        settingsWriteScope.launch { settingsRepository.update { it.copy(activeModelId = id) } }
    }

    fun setLiveTranscribe(value: Boolean) {
        settingsWriteScope.launch { settingsRepository.update { it.copy(liveTranscribe = value) } }
    }

    fun useZipformer(id: String) {
        settingsWriteScope.launch { settingsRepository.update { it.copy(zipformerModelId = id) } }
    }

    fun setEngine(engine: TranscriptionEngine) {
        settingsWriteScope.launch {
            val installed = models.observeInstalled().first().mapTo(HashSet()) { it.id }
            val firstInstalled = models.catalog.firstOrNull { it.kind == ModelKind.ASR_ZIPFORMER && it.id in installed }?.id
            settingsRepository.update {
                it.copy(
                    transcriptionEngine = engine,
                    zipformerModelId = it.zipformerModelId ?: firstInstalled,
                )
            }
        }
    }

    fun delete(id: String) {
        viewModelScope.launch { models.delete(id) }
    }

    fun addCustom(label: String, url: String, sizeMb: Long) {
        viewModelScope.launch {
            try {
                val spec = models.addCustom(label, url, sizeMb * 1_048_576L)
                added.update { it + spec }
                models.enqueueDownload(spec.id)
            } catch (e: Exception) {
                _error.value = e.message ?: e.javaClass.simpleName
            }
        }
    }

    fun dismissError() {
        _error.value = null
    }
}

internal fun unmeteredFlow(context: Context): Flow<Boolean> = callbackFlow {
    val cm = context.getSystemService(ConnectivityManager::class.java)
    fun unmeteredNow(): Boolean {
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        return caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
    }
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            trySend(unmeteredNow())
        }

        override fun onLost(network: Network) {
            trySend(false)
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            trySend(networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED))
        }
    }
    trySend(unmeteredNow())
    cm.registerDefaultNetworkCallback(callback)
    awaitClose { cm.unregisterNetworkCallback(callback) }
}.distinctUntilChanged()

private class RamWarning(val spec: ModelSpec, val proceed: () -> Unit)

@Composable
fun ModelsSettingsScreen(onBack: () -> Unit) {
    val vm: ModelsViewModel = hiltViewModel()
    val ui by vm.ui.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    var ramWarning by remember { mutableStateOf<RamWarning?>(null) }
    var deleteTarget by remember { mutableStateOf<ModelSpec?>(null) }
    var showCustom by remember { mutableStateOf(false) }

    SettingsScaffold(title = stringResource(R.string.set_models_title), onBack = onBack) {
        val state = ui
        if (state == null) {
            LoadingBox()
            return@SettingsScaffold
        }
        fun guarded(spec: ModelSpec, action: () -> Unit) {
            if (spec.minRamMb > vm.deviceRamMb) ramWarning = RamWarning(spec, action) else action()
        }
        LazyColumn(Modifier.fillMaxWidth()) {
            item { EngineSelector(state.engine, vm::setEngine) }
            item {
                val available = state.engine == TranscriptionEngine.ZIPFORMER_HE && state.zipformerReady
                Column {
                    SwitchRow(
                        title = stringResource(R.string.set_live_title),
                        supporting = stringResource(R.string.set_live_desc),
                        checked = state.liveTranscribe && available,
                        enabled = available,
                        onCheckedChange = vm::setLiveTranscribe,
                    )
                    if (!available) HelperText(stringResource(R.string.set_live_unavailable))
                }
            }
            item {
                Column {
                    SwitchRow(
                        title = stringResource(R.string.set_models_wifi_only),
                        supporting = stringResource(R.string.set_models_wifi_only_desc),
                        checked = state.wifiOnly,
                        onCheckedChange = vm::setWifiOnly,
                    )
                    HelperText(stringResource(R.string.set_models_intro))
                    HorizontalDivider(Modifier.padding(top = 8.dp))
                }
            }
            if (state.engine == TranscriptionEngine.ZIPFORMER_HE) {
                item { SectionHeader(stringResource(R.string.set_engine_zip_models)) }
                items(state.zipformerRows, key = { it.spec.id }) { row ->
                    Column {
                        ModelRowItem(
                            row = row,
                            waitingForWifi = state.wifiOnly && state.onMeteredNetwork,
                            deviceRamMb = vm.deviceRamMb,
                            onDownload = { guarded(row.spec) { vm.download(row.spec.id) } },
                            onCancel = { vm.cancel(row.spec.id) },
                            onUse = { guarded(row.spec) { vm.useZipformer(row.spec.id) } },
                            onDelete = { deleteTarget = row.spec },
                        )
                        HorizontalDivider()
                    }
                }
                item {
                    if (state.zipformerRows.none { it.installed != null }) {
                        HelperText(stringResource(R.string.set_engine_use_after_download))
                    }
                }
            }
            item { SectionHeader(stringResource(R.string.set_engine_whisper_models)) }
            items(state.rows, key = { it.spec.id }) { row ->
                Column {
                ModelRowItem(
                    row = row,
                    waitingForWifi = state.wifiOnly && state.onMeteredNetwork,
                    deviceRamMb = vm.deviceRamMb,
                    onDownload = { guarded(row.spec) { vm.download(row.spec.id) } },
                    onCancel = { vm.cancel(row.spec.id) },
                    onUse = { guarded(row.spec) { vm.use(row.spec.id) } },
                    onDelete = { deleteTarget = row.spec },
                )
                HorizontalDivider()
                }
            }
            item {
                OutlinedButton(
                    onClick = { showCustom = true },
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                ) { Text(stringResource(R.string.set_models_add_custom)) }
            }
        }
    }

    ramWarning?.let { warning ->
        AlertDialog(
            onDismissRequest = { ramWarning = null },
            title = { Text(stringResource(R.string.set_models_ram_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.set_models_ram_body,
                        warning.spec.label,
                        warning.spec.minRamMb,
                        vm.deviceRamMb,
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = { ramWarning = null; warning.proceed() }) {
                    Text(stringResource(R.string.set_models_ram_continue))
                }
            },
            dismissButton = {
                TextButton(onClick = { ramWarning = null }) { Text(stringResource(R.string.set_cancel)) }
            },
        )
    }

    deleteTarget?.let { spec ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.set_models_delete_title)) },
            text = { Text(stringResource(R.string.set_models_delete_body, spec.label)) },
            confirmButton = {
                TextButton(onClick = { deleteTarget = null; vm.delete(spec.id) }) {
                    Text(stringResource(R.string.set_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text(stringResource(R.string.set_cancel)) }
            },
        )
    }

    if (showCustom) {
        CustomModelDialog(
            onDismiss = { showCustom = false },
            onConfirm = { label, url, sizeMb ->
                showCustom = false
                vm.addCustom(label, url, sizeMb)
            },
        )
    }

    error?.let { message ->
        AlertDialog(
            onDismissRequest = vm::dismissError,
            title = { Text(stringResource(R.string.set_models_custom_error)) },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = vm::dismissError) { Text(stringResource(R.string.set_ok)) } },
        )
    }
}

@Composable
internal fun ModelRowItem(
    row: ModelRow,
    waitingForWifi: Boolean,
    deviceRamMb: Long,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onUse: () -> Unit,
    onDelete: () -> Unit,
) {
    val spec = row.spec
    val download = row.download
    val tooBig = spec.minRamMb > deviceRamMb
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(spec.label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f, fill = false))
            if (row.active) {
                SuggestionChip(onClick = {}, label = { Text(stringResource(R.string.set_models_active)) })
            }
        }
        if (spec.description.isNotBlank()) {
            Text(
                spec.description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val facts = buildString {
            if (spec.sizeBytes > 0) append(formatBytes(spec.sizeBytes))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (facts.isNotEmpty()) {
                Text(facts, style = MaterialTheme.typography.labelMedium)
            }
            if (spec.minRamMb > 0) {
                Text(
                    stringResource(R.string.set_models_ram_hint, spec.minRamMb),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (tooBig) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(8.dp))

        val status = download?.status
        when {
            row.installed != null -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!row.active) {
                    Button(onClick = onUse) { Text(stringResource(R.string.set_models_use)) }
                }
                OutlinedButton(onClick = onDelete) { Text(stringResource(R.string.set_delete)) }
            }

            status == DownloadStatus.QUEUED -> {
                Text(
                    stringResource(if (waitingForWifi) R.string.set_models_waiting_wifi else R.string.set_models_queued),
                    style = MaterialTheme.typography.bodyMedium,
                )
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 6.dp))
                TextButton(onClick = onCancel) { Text(stringResource(R.string.set_cancel)) }
            }

            status == DownloadStatus.DOWNLOADING -> {
                val downloaded = download?.downloadedBytes ?: 0L
                val reported = download?.totalBytes ?: 0L
                val total = if (reported > 0) reported else spec.sizeBytes
                val fraction = if (total > 0) (downloaded.toFloat() / total).coerceIn(0f, 1f) else 0f
                LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(
                            R.string.set_models_progress,
                            formatBytes(downloaded),
                            if (total > 0) formatBytes(total) else "?",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onCancel) { Text(stringResource(R.string.set_cancel)) }
                }
            }

            status == DownloadStatus.VERIFYING -> {
                Text(stringResource(R.string.set_models_verifying), style = MaterialTheme.typography.bodyMedium)
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 6.dp))
            }

            else -> {
                if (status == DownloadStatus.FAILED) {
                    Text(
                        stringResource(R.string.set_models_failed, download?.error ?: ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Button(onClick = onDownload) {
                    Text(
                        stringResource(
                            if (status == DownloadStatus.FAILED) R.string.set_models_retry else R.string.set_models_download,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun CustomModelDialog(onDismiss: () -> Unit, onConfirm: (label: String, url: String, sizeMb: Long) -> Unit) {
    var label by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var size by remember { mutableStateOf("") }
    val sizeMb = size.trim().toLongOrNull()
    val urlOk = url.trim().let { it.startsWith("https://") || it.startsWith("http://") }
    val valid = label.isNotBlank() && urlOk && sizeMb != null && sizeMb > 0

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.set_models_add_custom)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.set_models_custom_help), style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text(stringResource(R.string.set_models_custom_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text(stringResource(R.string.set_models_custom_url)) },
                    placeholder = { Text("https://…/ggml-model.bin") },
                    singleLine = true,
                    isError = url.isNotBlank() && !urlOk,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = size,
                    onValueChange = { size = it.filter(Char::isDigit) },
                    label = { Text(stringResource(R.string.set_models_custom_size)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = { onConfirm(label.trim(), url.trim(), sizeMb ?: 0L) }) {
                Text(stringResource(R.string.set_models_custom_add))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.set_cancel)) } },
    )
}

@Composable
private fun EngineSelector(engine: TranscriptionEngine, onSelect: (TranscriptionEngine) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        SectionHeader(stringResource(R.string.set_engine_title))
        EngineRow(
            selected = engine == TranscriptionEngine.WHISPER,
            title = stringResource(R.string.set_engine_whisper),
            description = stringResource(R.string.set_engine_whisper_desc),
            onClick = { onSelect(TranscriptionEngine.WHISPER) },
        )
        EngineRow(
            selected = engine == TranscriptionEngine.ZIPFORMER_HE,
            title = stringResource(R.string.set_engine_zip),
            description = stringResource(R.string.set_engine_zip_desc),
            onClick = { onSelect(TranscriptionEngine.ZIPFORMER_HE) },
        )
        if (engine == TranscriptionEngine.ZIPFORMER_HE) {
            HelperText(stringResource(R.string.set_engine_zip_credit))
        }
    }
}

@Composable
private fun EngineRow(selected: Boolean, title: String, description: String, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(description) },
        leadingContent = { RadioButton(selected = selected, onClick = null) },
        modifier = Modifier.selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
    )
}
