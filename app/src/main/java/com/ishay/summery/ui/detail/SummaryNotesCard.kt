package com.ishay.summery.ui.detail

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ishay.summery.R
import com.ishay.summery.domain.DictationState
import com.ishay.summery.domain.SummaryNote
import com.ishay.summery.ui.app.Permissions

/**
 * Notes that steer or correct the summary. Typed or dictated on-device; "Add and regenerate" saves the note
 * and rebuilds the summary from the transcript plus all notes.
 */
@Composable
fun SummaryNotesCard(
    notes: List<SummaryNote>,
    summarizing: Boolean,
    dictationState: DictationState,
    onAdd: (text: String, viaVoice: Boolean, regenerate: Boolean) -> Unit,
    onDelete: (Long) -> Unit,
    onRegenerate: () -> Unit,
    onMicStart: () -> Unit,
    onMicStop: () -> Unit,
    onDictationConsumed: () -> Unit,
    onCancelDictation: () -> Unit,
    onOpenHistory: (() -> Unit)?,
) {
    val context = LocalContext.current
    var draft by rememberSaveable { mutableStateOf("") }
    var draftFromVoice by rememberSaveable { mutableStateOf(false) }
    var dictationError by rememberSaveable { mutableStateOf<String?>(null) }

    val currentCancel by rememberUpdatedState(onCancelDictation)
    DisposableEffect(Unit) { onDispose { currentCancel() } }

    LaunchedEffect(dictationState) {
        when (val state = dictationState) {
            is DictationState.Done -> {
                if (state.text.isNotBlank()) {
                    draft = appendSpoken(draft, state.text)
                    draftFromVoice = true
                }
                onDictationConsumed()
            }
            is DictationState.Error -> {
                dictationError = state.message
                onDictationConsumed()
            }
            else -> Unit
        }
    }

    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            dictationError = null
            onMicStart()
        }
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.sn_title), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.sn_helper),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            val listening = dictationState as? DictationState.Listening
            val transcribing = dictationState == DictationState.Transcribing
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                modifier = Modifier.fillMaxWidth(),
                minLines = 2,
                trailingIcon = {
                    IconButton(
                        enabled = !transcribing,
                        onClick = {
                            when {
                                listening != null -> onMicStop()
                                Permissions.hasRecordAudio(context) -> {
                                    dictationError = null
                                    onMicStart()
                                }
                                else -> micPermission.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        },
                    ) {
                        if (listening != null) {
                            Icon(
                                Icons.Filled.Stop,
                                contentDescription = stringResource(R.string.sn_voice_stop),
                                tint = MaterialTheme.colorScheme.error,
                            )
                        } else {
                            Icon(Icons.Filled.Mic, contentDescription = stringResource(R.string.sn_voice_start))
                        }
                    }
                },
            )
            if (listening != null) {
                Text(
                    stringResource(R.string.sn_voice_listening, formatTimestamp(listening.elapsedMs)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (transcribing) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text(
                        stringResource(R.string.sn_voice_transcribing),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            dictationError?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        onAdd(draft.trim(), draftFromVoice, false)
                        draft = ""
                        draftFromVoice = false
                    },
                    enabled = draft.isNotBlank(),
                ) {
                    Text(stringResource(R.string.sn_add))
                }
                Button(
                    onClick = {
                        onAdd(draft.trim(), draftFromVoice, true)
                        draft = ""
                        draftFromVoice = false
                    },
                    enabled = draft.isNotBlank() && !summarizing,
                ) {
                    Text(stringResource(R.string.sn_add_regenerate))
                }
            }

            if (notes.isNotEmpty()) {
                HorizontalDivider()
                Text(stringResource(R.string.sn_notes_header), style = MaterialTheme.typography.titleSmall)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    notes.forEachIndexed { index, note ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "${index + 1}. ${note.text}",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            if (note.viaVoice) {
                                Icon(
                                    Icons.Filled.Mic,
                                    contentDescription = stringResource(R.string.sn_voice_note),
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = { onDelete(note.id) }) {
                                Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.sn_delete_note))
                            }
                        }
                    }
                }
                OutlinedButton(
                    onClick = onRegenerate,
                    enabled = !summarizing,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.detail_regenerate_summary))
                }
            }

            if (onOpenHistory != null) {
                TextButton(onClick = onOpenHistory) {
                    Icon(Icons.Filled.History, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(stringResource(R.string.sn_history), modifier = Modifier.padding(start = 8.dp))
                }
            }
        }
    }
}

private fun appendSpoken(draft: String, spoken: String): String =
    if (draft.isBlank()) spoken.trim() else "${draft.trimEnd()} ${spoken.trim()}"
