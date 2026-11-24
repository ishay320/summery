package com.ishay.summery.ui.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.ishay.summery.R
import com.ishay.summery.domain.Segment

data class SpeakerStat(
    val index: Int,
    val talkMs: Long,
    /** 0f..1f of all attributed talk time. */
    val share: Float,
    val lines: Int,
    /** The speaker's longest segment, used for the play-sample button. */
    val sample: Segment,
)

fun computeSpeakerStats(segments: List<Segment>): List<SpeakerStat> {
    val grouped = segments.filter { it.speaker != null }.groupBy { it.speaker!! }
    val total = grouped.values.sumOf { list -> list.sumOf { (it.endMs - it.startMs).coerceAtLeast(0) } }
    return grouped.toSortedMap().map { (index, list) ->
        val talk = list.sumOf { (it.endMs - it.startMs).coerceAtLeast(0) }
        SpeakerStat(
            index = index,
            talkMs = talk,
            share = if (total > 0) talk.toFloat() / total else 0f,
            lines = list.size,
            sample = list.maxBy { it.endMs - it.startMs },
        )
    }
}

@Composable
fun speakerDisplayName(index: Int, names: Map<Int, String>): String =
    names[index]?.takeIf { it.isNotBlank() } ?: stringResource(R.string.detail_speaker_default, index + 1)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpeakersPanel(
    stats: List<SpeakerStat>,
    names: Map<Int, String>,
    canPlay: Boolean,
    onRename: (Int, String) -> Unit,
    onPlaySample: (Segment) -> Unit,
    onMerge: (from: Int, into: Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var merging by remember { mutableStateOf<Pair<Int, Int>?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.padding(horizontal = 24.dp)) {
            Text(stringResource(R.string.detail_speakers_panel_title), style = MaterialTheme.typography.titleLarge)
            Text(
                stringResource(R.string.detail_speakers_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            LazyColumn(Modifier.weight(1f, fill = false)) {
                items(stats, key = { it.index }) { stat ->
                    SpeakerRow(
                        stat = stat,
                        names = names,
                        others = stats.filter { it.index != stat.index },
                        canPlay = canPlay,
                        onRename = { onRename(stat.index, it) },
                        onPlaySample = { onPlaySample(stat.sample) },
                        onRequestMerge = { into -> merging = stat.index to into },
                    )
                    HorizontalDivider()
                }
            }
            TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
                Text(stringResource(R.string.detail_done))
            }
        }
    }

    merging?.let { (from, into) ->
        AlertDialog(
            onDismissRequest = { merging = null },
            title = { Text(stringResource(R.string.detail_speaker_merge_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.detail_speaker_merge_message,
                        speakerDisplayName(from, names),
                        speakerDisplayName(into, names),
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    merging = null
                    onMerge(from, into)
                }) { Text(stringResource(R.string.detail_speaker_merge_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { merging = null }) { Text(stringResource(R.string.detail_cancel)) }
            },
        )
    }
}

@Composable
private fun SpeakerRow(
    stat: SpeakerStat,
    names: Map<Int, String>,
    others: List<SpeakerStat>,
    canPlay: Boolean,
    onRename: (String) -> Unit,
    onPlaySample: () -> Unit,
    onRequestMerge: (Int) -> Unit,
) {
    val custom = names[stat.index].orEmpty()
    val defaultName = stringResource(R.string.detail_speaker_default, stat.index + 1)
    var text by remember(stat.index, custom) { mutableStateOf(custom) }
    var focused by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current

    fun commit() {
        if (text.trim() != custom.trim()) onRename(text)
    }

    Column(Modifier.padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SpeakerAvatar(stat.index, text.ifBlank { defaultName })
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                placeholder = { Text(defaultName) },
                textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Content),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = {
                    commit()
                    focusManager.clearFocus()
                }),
                modifier = Modifier
                    .weight(1f)
                    .onFocusChanged {
                        if (focused && !it.isFocused) commit()
                        focused = it.isFocused
                    },
            )
        }
        Text(
            text = stringResource(
                R.string.detail_speaker_stats,
                formatTimestamp(stat.talkMs),
                (stat.share * 100).toInt(),
                stat.lines,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onPlaySample, enabled = canPlay) {
                Text(stringResource(R.string.detail_speaker_play_sample))
            }
            Box {
                TextButton(onClick = { menuOpen = true }, enabled = others.isNotEmpty()) {
                    Text(stringResource(R.string.detail_speaker_merge))
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    for (other in others) {
                        DropdownMenuItem(
                            text = { Text(speakerDisplayName(other.index, names)) },
                            onClick = {
                                menuOpen = false
                                onRequestMerge(other.index)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ChangeSpeakerDialog(
    current: Int?,
    speakers: List<Int>,
    names: Map<Int, String>,
    onPick: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val newIndex = (speakers.maxOrNull() ?: -1) + 1
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.detail_change_speaker_title)) },
        text = {
            Column {
                for (index in speakers + newIndex) {
                    val label = if (index == newIndex) {
                        stringResource(R.string.detail_new_speaker)
                    } else {
                        speakerDisplayName(index, names)
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .selectable(selected = index == current, role = Role.RadioButton) { onPick(index) },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        RadioButton(selected = index == current, onClick = null, modifier = Modifier.padding(vertical = 12.dp))
                        if (index != newIndex) SpeakerAvatar(index, label)
                        Text(label, style = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content))
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.detail_cancel)) } },
    )
}
