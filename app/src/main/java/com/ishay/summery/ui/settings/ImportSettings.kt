package com.ishay.summery.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDirection
import androidx.documentfile.provider.DocumentFile
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ishay.summery.R
import com.ishay.summery.domain.DEFAULT_CALL_NAME_PATTERN
import com.ishay.summery.domain.AutoProcess
import com.ishay.summery.domain.PromptPreset
import com.ishay.summery.domain.PromptPresetRepository
import com.ishay.summery.domain.Tag
import com.ishay.summery.ui.common.TagChip
import com.ishay.summery.ui.library.LibraryOrganizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

/** Well-known call-recording folders, relative to primary external storage. */
private val SUGGESTED_FOLDERS = listOf("Recordings/Call", "Call", "Recordings/Voice Recorder", "Music/Recordings")

@HiltViewModel
class FolderPresetsViewModel @Inject constructor(presets: PromptPresetRepository) : ViewModel() {
    val presets: StateFlow<List<PromptPreset>> =
        presets.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
}

@Composable
fun ImportSettingsScreen(onBack: () -> Unit) {
    val vm: SettingsViewModel = hiltViewModel()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val tagsVm: TagsViewModel = hiltViewModel()
    val tags by tagsVm.tags.collectAsStateWithLifecycle()
    val presetsVm: FolderPresetsViewModel = hiltViewModel()
    val presets by presetsVm.presets.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val addFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            vm.update { s ->
                val uriString = uri.toString()
                val callTag = tags.firstOrNull { it.name.equals("Call", ignoreCase = true) || it.name.equals("\u05e9\u05d9\u05d7\u05d4", ignoreCase = true) }
                if (uriString in s.watchedFolderUris) s
                else if (callTag != null && uriString !in s.watchedFolderTags) {
                    val callPreset = presets.any { it.id == "phone_call" }
                    s.copy(
                        watchedFolderUris = s.watchedFolderUris + uriString,
                        watchedFolderTags = s.watchedFolderTags + (uriString to callTag.id),
                        watchedFolderPresets = if (callPreset) s.watchedFolderPresets + (uriString to "phone_call") else s.watchedFolderPresets,
                    )
                } else s.copy(watchedFolderUris = s.watchedFolderUris + uriString)
            }
        }
    }

    SettingsScaffold(title = stringResource(R.string.set_import_title), onBack = onBack) {
        val s = settings
        if (s == null) {
            LoadingBox()
            return@SettingsScaffold
        }
        val rules = s.importRules
        val suggestions = SUGGESTED_FOLDERS.filter { path ->
            s.watchedFolderUris.none { treeDocumentId(it) == primaryDocumentId(path) }
        }
        ScrollColumn {
            SectionHeader(stringResource(R.string.imp_folders_header))
            HelperText(stringResource(R.string.imp_folders_explain))
            if (s.watchedFolderUris.isEmpty()) {
                HelperText(stringResource(R.string.imp_folders_empty))
            }
            s.watchedFolderUris.forEach { folder ->
                val tagId = s.watchedFolderTags[folder]
                val presetId = s.watchedFolderPresets[folder]
                val preset = presets.firstOrNull { it.id == presetId }
                WatchedFolderItem(
                    uriString = folder,
                    tag = tags.firstOrNull { it.id == tagId },
                    tags = tags,
                    onPickTag = { tag ->
                        vm.update { st ->
                            st.copy(watchedFolderTags = if (tag == null) st.watchedFolderTags - folder else st.watchedFolderTags + (folder to tag.id))
                        }
                    },
                    preset = preset,
                    presets = presets,
                    onPickPreset = { picked ->
                        vm.update { st ->
                            st.copy(watchedFolderPresets = if (picked == null) st.watchedFolderPresets - folder else st.watchedFolderPresets + (folder to picked.id))
                        }
                    },
                    onRemove = {
                        releasePermission(context, folder)
                        vm.update { st ->
                            st.copy(
                                watchedFolderUris = st.watchedFolderUris - folder,
                                watchedFolderTags = st.watchedFolderTags - folder,
                                watchedFolderPresets = st.watchedFolderPresets - folder,
                            )
                        }
                    },
                )
            }
            HelperText(stringResource(R.string.tagset_folder_tag_explain))
            Button(onClick = { addFolder.launch(null) }, modifier = FieldModifier) {
                Text(stringResource(R.string.imp_folder_add))
            }

            if (suggestions.isNotEmpty()) {
                SectionHeader(stringResource(R.string.imp_suggested_header))
                HelperText(stringResource(R.string.imp_suggested_hint))
                suggestions.forEach { path ->
                    ListItem(
                        headlineContent = { Text(path) },
                        modifier = Modifier.clickable { addFolder.launch(primaryFolderUri(path)) },
                    )
                }
            }

            SectionHeader(stringResource(R.string.imp_name_header))
            HelperText(stringResource(R.string.imp_name_explain))
            val invalidPattern = remember(s.callNamePattern) {
                s.callNamePattern.isNotBlank() && LibraryOrganizer.callRegex(s.callNamePattern) == null
            }
            DebouncedTextField(
                value = s.callNamePattern,
                onCommit = { pattern -> vm.update { it.copy(callNamePattern = pattern) } },
                label = stringResource(R.string.imp_name_pattern),
                modifier = FieldModifier,
                singleLine = false,
                supportingText = if (invalidPattern) stringResource(R.string.imp_name_invalid) else null,
                textDirection = TextDirection.Ltr,
            )
            if (s.callNamePattern != DEFAULT_CALL_NAME_PATTERN) {
                TextButton(
                    onClick = { vm.update { it.copy(callNamePattern = DEFAULT_CALL_NAME_PATTERN) } },
                    modifier = FieldModifier,
                ) {
                    Text(stringResource(R.string.imp_name_reset))
                }
            }

            SectionHeader(stringResource(R.string.imp_rules_header))
            HelperText(stringResource(R.string.imp_rules_explain))
            DebouncedTextField(
                value = rules.minDurationSec.toString(),
                onCommit = { text ->
                    text.toIntOrNull()?.let { seconds ->
                        vm.update { it.copy(importRules = it.importRules.copy(minDurationSec = seconds.coerceAtLeast(0))) }
                    }
                },
                label = stringResource(R.string.imp_min_duration),
                modifier = FieldModifier,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            CallerField(
                label = stringResource(R.string.imp_only_callers),
                names = rules.onlyCallers,
                onCommit = { names -> vm.update { it.copy(importRules = it.importRules.copy(onlyCallers = names)) } },
            )
            CallerField(
                label = stringResource(R.string.imp_ignore_callers),
                names = rules.ignoreCallers,
                onCommit = { names -> vm.update { it.copy(importRules = it.importRules.copy(ignoreCallers = names)) } },
            )

            SectionHeader(stringResource(R.string.imp_mode_header))
            AutoProcess.entries.forEach { mode ->
                val selected = rules.processing == mode
                ListItem(
                    headlineContent = { Text(stringResource(mode.labelRes())) },
                    trailingContent = { RadioButton(selected = selected, onClick = null) },
                    modifier = Modifier.selectable(
                        selected = selected,
                        role = Role.RadioButton,
                        onClick = { vm.update { it.copy(importRules = it.importRules.copy(processing = mode)) } },
                    ),
                )
            }
        }
    }
}

@Composable
private fun WatchedFolderItem(
    uriString: String,
    tag: Tag?,
    tags: List<Tag>,
    onPickTag: (Tag?) -> Unit,
    preset: PromptPreset?,
    presets: List<PromptPreset>,
    onPickPreset: (PromptPreset?) -> Unit,
    onRemove: () -> Unit,
) {
    val context = LocalContext.current
    val folderName by produceState<String?>(null, uriString) {
        value = folderDisplayName(context, uriString)
    }
    ListItem(
        headlineContent = { Text(folderName ?: uriString) },
        supportingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.tagset_folder_tag_label))
                FolderTagPicker(tag = tag, tags = tags, onPick = onPickTag)
                FolderPresetPicker(preset = preset, presets = presets, onPick = onPickPreset)
            }
        },
        trailingContent = {
            IconButton(onClick = onRemove) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.imp_folder_remove))
            }
        },
    )
}

@Composable
private fun FolderTagPicker(tag: Tag?, tags: List<Tag>, onPick: (Tag?) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { expanded = true }) {
            if (tag != null) TagChip(tag) else Text(stringResource(R.string.tagset_no_tag))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.tagset_no_tag)) },
                onClick = {
                    expanded = false
                    onPick(null)
                },
            )
            tags.forEach { option ->
                DropdownMenuItem(
                    text = { TagChip(option) },
                    onClick = {
                        expanded = false
                        onPick(option)
                    },
                )
            }
        }
    }
}

@Composable
private fun FolderPresetPicker(preset: PromptPreset?, presets: List<PromptPreset>, onPick: (PromptPreset?) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { expanded = true }) {
            Text(stringResource(R.string.foldertpl_label, preset?.name ?: stringResource(R.string.foldertpl_default)))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.foldertpl_default)) },
                onClick = {
                    expanded = false
                    onPick(null)
                },
            )
            presets.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.name) },
                    onClick = {
                        expanded = false
                        onPick(option)
                    },
                )
            }
        }
    }
}

@Composable
private fun CallerField(label: String, names: List<String>, onCommit: (List<String>) -> Unit) {
    var pickingContacts by remember { mutableStateOf(false) }
    DebouncedTextField(
        value = names.joinToString("\n"),
        onCommit = { text -> onCommit(text.split('\n')) },
        label = label,
        modifier = FieldModifier,
        singleLine = false,
        minLines = 2,
        supportingText = stringResource(R.string.imp_callers_helper),
    )
    Row(FieldModifier, horizontalArrangement = Arrangement.End) {
        TextButton(onClick = { pickingContacts = true }) {
            Text(stringResource(R.string.imp_contacts_choose))
        }
    }
    if (pickingContacts) {
        ContactPickerDialog(
            onDismiss = { pickingContacts = false },
            onPicked = { picked ->
                pickingContacts = false
                val existing = names.filter { it.isNotBlank() }
                val known = existing.mapTo(mutableSetOf()) { it.lowercase() }
                val added = picked.map { it.trim() }.filter { it.isNotEmpty() && known.add(it.lowercase()) }
                if (added.isNotEmpty()) onCommit(existing + added)
            },
        )
    }
}

private fun AutoProcess.labelRes(): Int = when (this) {
    AutoProcess.FULL -> R.string.imp_mode_full
    AutoProcess.TRANSCRIPT_ONLY -> R.string.imp_mode_transcript
    AutoProcess.NONE -> R.string.imp_mode_none
}

private fun primaryDocumentId(path: String): String = "primary:$path"

private fun primaryFolderUri(path: String): Uri =
    DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", primaryDocumentId(path))

private fun treeDocumentId(uriString: String): String? =
    runCatching { DocumentsContract.getTreeDocumentId(Uri.parse(uriString)) }.getOrNull()

private fun releasePermission(context: Context, uriString: String) {
    runCatching {
        context.contentResolver.releasePersistableUriPermission(
            Uri.parse(uriString),
            Intent.FLAG_GRANT_READ_URI_PERMISSION,
        )
    }
}

private suspend fun folderDisplayName(context: Context, uriString: String): String? = withContext(Dispatchers.IO) {
    runCatching { DocumentFile.fromTreeUri(context, Uri.parse(uriString))?.name }.getOrNull()
        ?: Uri.parse(uriString).lastPathSegment?.substringAfterLast(':')
}
