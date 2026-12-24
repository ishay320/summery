package com.ishay.summery.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ishay.summery.R
import com.ishay.summery.domain.PromptPreset
import com.ishay.summery.domain.Recording
import com.ishay.summery.ui.library.components.formatDate

/** Picks the order, title and summary template for merging [recordings] into one group. */
@Composable
internal fun MergeDialog(
    recordings: List<Recording>,
    presets: List<PromptPreset>,
    defaultPresetId: String,
    onDismiss: () -> Unit,
    onConfirm: (orderedIds: List<Long>, title: String, presetId: String) -> Unit,
) {
    val context = LocalContext.current
    val byId = remember(recordings) { recordings.associateBy { it.id } }
    val sorted = remember(recordings) { recordings.sortedBy { it.createdAt } }
    var order by remember(recordings) { mutableStateOf(sorted.map { it.id }) }
    var title by remember(recordings) { mutableStateOf(sorted.firstOrNull()?.title.orEmpty()) }
    var presetId by remember(presets, defaultPresetId) {
        mutableStateOf(presets.firstOrNull { it.id == defaultPresetId }?.id ?: presets.firstOrNull()?.id)
    }
    var presetMenuOpen by remember { mutableStateOf(false) }

    fun move(from: Int, to: Int) {
        order = order.toMutableList().also { it.add(to, it.removeAt(from)) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.merge_dialog_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text(stringResource(R.string.merge_title_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(stringResource(R.string.merge_order_label), style = MaterialTheme.typography.labelLarge)
                order.forEachIndexed { index, id ->
                    val recording = byId[id] ?: return@forEachIndexed
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                recording.title,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                formatDate(context, recording.createdAt),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        IconButton(enabled = index > 0, onClick = { move(index, index - 1) }) {
                            Icon(
                                Icons.Filled.KeyboardArrowUp,
                                contentDescription = stringResource(R.string.merge_move_up),
                            )
                        }
                        IconButton(enabled = index < order.lastIndex, onClick = { move(index, index + 1) }) {
                            Icon(
                                Icons.Filled.KeyboardArrowDown,
                                contentDescription = stringResource(R.string.merge_move_down),
                            )
                        }
                    }
                }
                Text(stringResource(R.string.merge_template_label), style = MaterialTheme.typography.labelLarge)
                Column {
                    OutlinedButton(onClick = { presetMenuOpen = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(presets.firstOrNull { it.id == presetId }?.name.orEmpty())
                    }
                    DropdownMenu(expanded = presetMenuOpen, onDismissRequest = { presetMenuOpen = false }) {
                        presets.forEach { preset ->
                            DropdownMenuItem(
                                text = { Text(preset.name) },
                                onClick = {
                                    presetId = preset.id
                                    presetMenuOpen = false
                                },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = title.isNotBlank() && order.size >= 2 && presetId != null,
                onClick = { presetId?.let { onConfirm(order, title.trim(), it) } },
            ) { Text(stringResource(R.string.merge_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.lib_dialog_cancel)) }
        },
    )
}
