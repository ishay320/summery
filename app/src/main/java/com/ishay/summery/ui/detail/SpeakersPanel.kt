package com.ishay.summery.ui.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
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
