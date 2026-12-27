package com.ishay.summery.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.ishay.summery.R
import com.ishay.summery.domain.AppSettings
import com.ishay.summery.domain.DigestKind
import com.ishay.summery.domain.defaultDigestTemplate
import com.ishay.summery.domain.PromptPreset
import com.ishay.summery.domain.PromptPresetRepository
import com.ishay.summery.domain.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private val PLACEHOLDERS = listOf("{{transcript}}", "{{title}}", "{{date}}", "{{duration}}", "{{language}}")
private const val TRANSCRIPT_PLACEHOLDER = "{{transcript}}"

@HiltViewModel
class PresetsViewModel @Inject constructor(
    private val repository: PromptPresetRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {
    val presets: StateFlow<List<PromptPreset>?> =
        repository.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val defaultId: StateFlow<String?> =
        settingsRepository.settings.map { it.defaultPresetId }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    suspend fun digestTemplate(kind: DigestKind): String = settingsRepository.current().let {
        when (kind) {
            DigestKind.DAY -> it.digestDayTemplate
            DigestKind.PERSON -> it.digestPersonTemplate
        }
    }.ifBlank { defaultDigestTemplate(kind) }

    /** The default text is stored as blank, so it keeps following the shipped one. */
    fun saveDigestTemplate(kind: DigestKind, text: String, onDone: () -> Unit) {
        val stored = if (text == defaultDigestTemplate(kind)) "" else text
        viewModelScope.launch {
            settingsRepository.update {
                when (kind) {
                    DigestKind.DAY -> it.copy(digestDayTemplate = stored)
                    DigestKind.PERSON -> it.copy(digestPersonTemplate = stored)
                }
            }
            onDone()
        }
    }

    fun setDefault(id: String) {
        settingsWriteScope.launch { settingsRepository.update { it.copy(defaultPresetId = id) } }
    }

    suspend fun load(id: String): PromptPreset? = repository.get(id)

    fun save(preset: PromptPreset, onDone: () -> Unit) {
        viewModelScope.launch {
            repository.upsert(preset)
            onDone()
        }
    }

    /** Custom: removed (default falls back to the stock default); built-in: reverted to shipped text. */
    fun deleteOrReset(preset: PromptPreset, onDone: () -> Unit) {
        viewModelScope.launch {
            repository.deleteOrReset(preset.id)
            if (!preset.builtIn) {
                settingsRepository.update {
                    if (it.defaultPresetId == preset.id) it.copy(defaultPresetId = AppSettings().defaultPresetId) else it
                }
            }
            onDone()
        }
    }
}

@Composable
fun PresetsSettingsScreen(onBack: () -> Unit, onEdit: (String?) -> Unit, onEditDigest: (DigestKind) -> Unit) {
    val vm: PresetsViewModel = hiltViewModel()
    val presets by vm.presets.collectAsStateWithLifecycle()
    val defaultId by vm.defaultId.collectAsStateWithLifecycle()

    SettingsScaffold(
        title = stringResource(R.string.set_presets_title),
        onBack = onBack,
        actions = {
            IconButton(onClick = { onEdit(null) }) {
                Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.set_presets_new))
            }
        },
    ) {
        val list = presets
        if (list == null) {
            LoadingBox()
            return@SettingsScaffold
        }
        LazyColumn(Modifier.fillMaxWidth()) {
            item { HelperText(stringResource(R.string.set_presets_intro)) }
            items(list, key = { it.id }) { preset ->
                Column {
                ListItem(
                    leadingContent = {
                        RadioButton(
                            selected = preset.id == defaultId,
                            onClick = { vm.setDefault(preset.id) },
                        )
                    },
                    headlineContent = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(preset.name, modifier = Modifier.weight(1f, fill = false))
                            if (preset.builtIn) {
                                SuggestionChip(onClick = {}, label = { Text(stringResource(R.string.set_presets_builtin)) })
                            }
                        }
                    },
                    supportingContent = {
                        Text(
                            preset.prompt,
                            maxLines = 2,
                            style = LocalTextStyle.current.copy(textDirection = TextDirection.Content),
                        )
                    },
                    overlineContent = if (preset.id == defaultId) {
                        { Text(stringResource(R.string.set_presets_default)) }
                    } else {
                        null
                    },
                    modifier = Modifier.clickable { onEdit(preset.id) },
                )
                HorizontalDivider()
                }
            }
            item {
                OutlinedButton(
                    onClick = { onEdit(null) },
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                ) { Text(stringResource(R.string.set_presets_new)) }
            }
            item { SectionHeader(stringResource(R.string.digest_setting_templates)) }
            items(DigestKind.entries, key = { "digest_" + it.name }) { kind ->
                ListItem(
                    headlineContent = { Text(stringResource(digestTemplateTitle(kind))) },
                    modifier = Modifier.clickable { onEditDigest(kind) },
                )
                HorizontalDivider()
            }
        }
    }
}

private sealed interface EditorLoad {
    data object Loading : EditorLoad
    data object Missing : EditorLoad
    data class Ready(val preset: PromptPreset) : EditorLoad
}

/** [presetId] null = create a new custom preset. */
@Composable
fun PresetEditorScreen(presetId: String?, onClose: () -> Unit) {
    val vm: PresetsViewModel = hiltViewModel()
    val newId = rememberSaveable { "custom_" + UUID.randomUUID() }
    val load by produceState<EditorLoad>(EditorLoad.Loading, presetId) {
        value = if (presetId == null) {
            EditorLoad.Ready(PromptPreset(newId, "", "", builtIn = false))
        } else {
            vm.load(presetId)?.let { EditorLoad.Ready(it) } ?: EditorLoad.Missing
        }
    }
    when (val state = load) {
        EditorLoad.Loading -> SettingsScaffold(stringResource(R.string.set_preset_edit_title), onClose) { LoadingBox() }
        EditorLoad.Missing -> LaunchedEffect(Unit) { onClose() }
        is EditorLoad.Ready -> PresetEditorBody(state.preset, isNew = presetId == null, vm = vm, onClose = onClose)
    }
}

@Composable
private fun PresetEditorBody(initial: PromptPreset, isNew: Boolean, vm: PresetsViewModel, onClose: () -> Unit) {
    var name by rememberSaveable(initial.id) { mutableStateOf(initial.name) }
    var prompt by rememberSaveable(initial.id, stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(initial.prompt))
    }
    var confirmDiscard by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val promptFocus = remember { FocusRequester() }
    val copyName = stringResource(R.string.set_preset_copy_name, name.trim())

    val dirty = name != initial.name || prompt.text != initial.prompt
    val canSave = name.isNotBlank() && prompt.text.isNotBlank()

    fun attemptClose() {
        if (dirty) confirmDiscard = true else onClose()
    }

    fun current() = PromptPreset(initial.id, name.trim(), prompt.text, initial.builtIn)

    BackHandler { attemptClose() }

    SettingsScaffold(
        title = stringResource(if (isNew) R.string.set_preset_new_title else R.string.set_preset_edit_title),
        onBack = ::attemptClose,
        actions = {
            TextButton(enabled = canSave, onClick = { vm.save(current(), onClose) }) {
                Text(stringResource(R.string.set_save))
            }
        },
    ) {
        ScrollColumn {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.set_preset_name)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Content),
                modifier = FieldModifier.padding(top = 8.dp),
            )

            SectionHeader(stringResource(R.string.set_preset_placeholders))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            ) {
                PLACEHOLDERS.forEach { placeholder ->
                    AssistChip(
                        onClick = {
                            val start = prompt.selection.min
                            val end = prompt.selection.max
                            prompt = TextFieldValue(
                                text = prompt.text.replaceRange(start, end, placeholder),
                                selection = TextRange(start + placeholder.length),
                            )
                            promptFocus.requestFocus()
                        },
                        label = { Text(placeholder, style = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr)) },
                    )
                }
            }
            HelperText(stringResource(R.string.set_preset_placeholders_help))

            OutlinedTextField(
                value = prompt,
                onValueChange = { prompt = it },
                label = { Text(stringResource(R.string.set_preset_prompt)) },
                minLines = 12,
                textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Content),
                isError = prompt.text.isNotBlank() && !prompt.text.contains(TRANSCRIPT_PLACEHOLDER),
                supportingText = if (prompt.text.isNotBlank() && !prompt.text.contains(TRANSCRIPT_PLACEHOLDER)) {
                    { Text(stringResource(R.string.set_preset_missing_transcript)) }
                } else {
                    null
                },
                modifier = FieldModifier.focusRequester(promptFocus),
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Button(enabled = canSave, onClick = { vm.save(current(), onClose) }) {
                    Text(stringResource(R.string.set_save))
                }
                OutlinedButton(
                    enabled = canSave,
                    onClick = {
                        vm.save(
                            PromptPreset("custom_" + UUID.randomUUID(), copyName, prompt.text, builtIn = false),
                            onClose,
                        )
                    },
                ) { Text(stringResource(R.string.set_preset_duplicate)) }
            }
            if (!isNew) {
                OutlinedButton(
                    onClick = { confirmDelete = true },
                    modifier = Modifier.padding(horizontal = 16.dp),
                ) {
                    Text(stringResource(if (initial.builtIn) R.string.set_preset_reset else R.string.set_delete))
                }
            }
        }
    }

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text(stringResource(R.string.set_preset_discard_title)) },
            text = { Text(stringResource(R.string.set_preset_discard_body)) },
            confirmButton = {
                TextButton(onClick = { confirmDiscard = false; onClose() }) { Text(stringResource(R.string.set_preset_discard)) }
            },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text(stringResource(R.string.set_cancel)) } },
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = {
                Text(stringResource(if (initial.builtIn) R.string.set_preset_reset_title else R.string.set_preset_delete_title))
            },
            text = {
                Text(stringResource(if (initial.builtIn) R.string.set_preset_reset_body else R.string.set_preset_delete_body, initial.name))
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    vm.deleteOrReset(initial, onClose)
                }) { Text(stringResource(if (initial.builtIn) R.string.set_preset_reset else R.string.set_delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.set_cancel)) } },
        )
    }
}
