package com.ishay.summery.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.ishay.summery.R
import com.ishay.summery.domain.AppSettings
import com.ishay.summery.domain.DEFAULT_GEMINI_MODEL
import com.ishay.summery.domain.ProviderModelLister
import com.ishay.summery.domain.ProviderType
import com.ishay.summery.domain.SecretStore
import com.ishay.summery.domain.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface ModelListState {
    data object Idle : ModelListState
    data object Loading : ModelListState
    data class Loaded(val models: List<String>) : ModelListState
    data class Failed(val message: String) : ModelListState
}

@HiltViewModel
class ProviderViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val secretStore: SecretStore,
    private val lister: ProviderModelLister,
) : ViewModel() {
    val settings: StateFlow<AppSettings?> =
        settingsRepository.settings.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _hasKey = MutableStateFlow<Map<ProviderType, Boolean>>(emptyMap())
    val hasKey: StateFlow<Map<ProviderType, Boolean>> = _hasKey

    private val _models = MutableStateFlow<ModelListState>(ModelListState.Idle)
    val models: StateFlow<ModelListState> = _models

    init {
        refreshKeys()
    }

    private fun refreshKeys() {
        viewModelScope.launch(Dispatchers.IO) {
            _hasKey.value = ProviderType.entries.associateWith { secretStore.has(it) }
        }
    }

    fun saveKey(type: ProviderType, key: String) {
        viewModelScope.launch(Dispatchers.IO) {
            secretStore.set(type, key.trim().ifEmpty { null })
            refreshKeys()
        }
    }

    fun clearKey(type: ProviderType) {
        viewModelScope.launch(Dispatchers.IO) {
            secretStore.set(type, null)
            refreshKeys()
        }
    }

    fun setType(type: ProviderType) {
        _models.value = ModelListState.Idle
        settingsWriteScope.launch {
            // A model id from another provider is meaningless here.
            settingsRepository.update {
                if (it.provider.type == type) it else it.copy(
                    provider = it.provider.copy(
                        type = type,
                        model = if (type == ProviderType.GEMINI) DEFAULT_GEMINI_MODEL else "",
                    ),
                )
            }
        }
    }

    fun setBaseUrl(url: String) {
        settingsWriteScope.launch {
            settingsRepository.update { it.copy(provider = it.provider.copy(baseUrl = url.trim())) }
        }
    }

    fun setModel(model: String) {
        settingsWriteScope.launch {
            settingsRepository.update { it.copy(provider = it.provider.copy(model = model.trim())) }
        }
    }

    fun fetchModels() {
        if (_models.value == ModelListState.Loading) return
        viewModelScope.launch {
            _models.value = ModelListState.Loading
            val config = settingsRepository.current().provider
            _models.value = try {
                lister.listModels(config).fold(
                    onSuccess = { ModelListState.Loaded(it.distinct().sorted()) },
                    onFailure = { ModelListState.Failed(it.message ?: it.javaClass.simpleName) },
                )
            } catch (e: Exception) {
                ModelListState.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }
}

private const val MAX_SUGGESTIONS = 30

@Composable
fun ProviderSettingsScreen(onBack: () -> Unit) {
    val vm: ProviderViewModel = hiltViewModel()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val hasKey by vm.hasKey.collectAsStateWithLifecycle()
    val modelList by vm.models.collectAsStateWithLifecycle()

    SettingsScaffold(title = stringResource(R.string.set_provider_title), onBack = onBack) {
        val s = settings
        if (s == null) {
            LoadingBox()
            return@SettingsScaffold
        }
        val type = s.provider.type
        ScrollColumn {
            SectionHeader(stringResource(R.string.set_provider_section))
            Column(Modifier.fillMaxWidth()) {
                ProviderType.entries.forEach { option ->
                    ListItem(
                        headlineContent = { Text(providerLabel(option)) },
                        leadingContent = { RadioButton(selected = option == type, onClick = null) },
                        modifier = Modifier.selectable(
                            selected = option == type,
                            role = Role.RadioButton,
                            onClick = { vm.setType(option) },
                        ),
                    )
                }
            }

            SectionHeader(stringResource(R.string.set_provider_key_section))
            ApiKeyEditor(
                type = type,
                saved = hasKey[type] == true,
                onSave = { vm.saveKey(type, it) },
                onClear = { vm.clearKey(type) },
            )

            if (type == ProviderType.OPENAI_COMPATIBLE) {
                SectionHeader(stringResource(R.string.set_provider_base_url_section))
                DebouncedTextField(
                    value = s.provider.baseUrl,
                    onCommit = vm::setBaseUrl,
                    label = stringResource(R.string.set_provider_base_url),
                    placeholder = "https://api.openai.com/v1",
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    textDirection = TextDirection.Ltr,
                    modifier = FieldModifier,
                )
                HelperText(stringResource(R.string.set_provider_base_url_examples))
            }

            SectionHeader(stringResource(R.string.set_provider_model_section))
            ModelPicker(
                model = s.provider.model,
                state = modelList,
                onModelChange = vm::setModel,
                onFetch = vm::fetchModels,
            )
            if (type == ProviderType.GEMINI) {
                Text(
                    stringResource(R.string.set_provider_gemini_free_models),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }

            SectionHeader(stringResource(R.string.set_provider_privacy_section))
            Card(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.set_provider_privacy_note), style = MaterialTheme.typography.bodyMedium)
                    if (type == ProviderType.GEMINI) {
                        Text(stringResource(R.string.set_provider_gemini_caution), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun ApiKeyEditor(type: ProviderType, saved: Boolean, onSave: (String) -> Unit, onClear: () -> Unit) {
    // Never prefilled: the stored key is not read back into the UI.
    var key by remember(type) { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (saved) {
                Icon(Icons.Filled.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            }
            Text(
                stringResource(
                    if (saved) R.string.set_provider_key_saved else R.string.set_provider_key_missing,
                    providerLabel(type),
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        OutlinedTextField(
            value = key,
            onValueChange = { key = it },
            label = { Text(stringResource(R.string.set_provider_key_field)) },
            supportingText = {
                Text(
                    stringResource(
                        if (type == ProviderType.OPENAI_COMPATIBLE) R.string.set_provider_key_help_openai
                        else R.string.set_provider_key_help,
                    ),
                )
            },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = key.isNotBlank(), onClick = { onSave(key); key = "" }) {
                Text(stringResource(R.string.set_provider_key_save))
            }
            if (saved) {
                OutlinedButton(onClick = onClear) { Text(stringResource(R.string.set_provider_key_remove)) }
            }
        }
    }
}

@Composable
private fun ModelPicker(
    model: String,
    state: ModelListState,
    onModelChange: (String) -> Unit,
    onFetch: () -> Unit,
) {
    var showList by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf(model) }

    DebouncedTextField(
        value = model,
        onCommit = onModelChange,
        label = stringResource(R.string.set_provider_model),
        supportingText = stringResource(R.string.set_provider_model_help),
        textDirection = TextDirection.Ltr,
        modifier = FieldModifier,
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.padding(horizontal = 16.dp),
    ) {
        OutlinedButton(
            enabled = state != ModelListState.Loading,
            onClick = { showList = true; onFetch() },
        ) { Text(stringResource(R.string.set_provider_fetch)) }
        if (state == ModelListState.Loading) {
            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        }
    }

    when (state) {
        is ModelListState.Failed -> Text(
            stringResource(R.string.set_provider_fetch_failed, state.message),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )

        is ModelListState.Loaded -> if (showList) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text(stringResource(R.string.set_provider_model_search)) },
                singleLine = true,
                textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr),
                modifier = FieldModifier,
            )
            val filtered = state.models.filter { it.contains(query.trim(), ignoreCase = true) }
            if (filtered.isEmpty()) {
                HelperText(stringResource(R.string.set_provider_model_none))
            }
            Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                filtered.take(MAX_SUGGESTIONS).forEachIndexed { index, id ->
                    if (index > 0) HorizontalDivider()
                    Text(
                        id,
                        style = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Ltr),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onModelChange(id)
                                showList = false
                            }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                }
            }
            if (filtered.size > MAX_SUGGESTIONS) {
                HelperText(stringResource(R.string.set_provider_model_more, filtered.size - MAX_SUGGESTIONS))
            }
        }

        else -> Unit
    }
}
