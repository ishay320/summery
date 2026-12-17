package com.ishay.summery.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.documentfile.provider.DocumentFile
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ishay.summery.R
import com.ishay.summery.domain.AutoProcess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Well-known call-recording folders, relative to primary external storage. */
private val SUGGESTED_FOLDERS = listOf("Recordings/Call", "Call", "Recordings/Voice Recorder", "Music/Recordings")

@Composable
fun ImportSettingsScreen(onBack: () -> Unit) {
    val vm: SettingsViewModel = hiltViewModel()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val addFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            vm.update { s ->
                if (uri.toString() in s.watchedFolderUris) s else s.copy(watchedFolderUris = s.watchedFolderUris + uri.toString())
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
                WatchedFolderItem(folder, onRemove = {
                    releasePermission(context, folder)
                    vm.update { it.copy(watchedFolderUris = it.watchedFolderUris - folder) }
                })
            }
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
private fun WatchedFolderItem(uriString: String, onRemove: () -> Unit) {
    val context = LocalContext.current
    val folderName by produceState<String?>(null, uriString) {
        value = folderDisplayName(context, uriString)
    }
    ListItem(
        headlineContent = { Text(folderName ?: uriString) },
        trailingContent = {
            IconButton(onClick = onRemove) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.imp_folder_remove))
            }
        },
    )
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
