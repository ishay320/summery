package com.ishay.summery.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.ishay.summery.R
import com.ishay.summery.domain.SpeakerPersonDetail
import com.ishay.summery.domain.VoiceSample
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** How one saved sample compares: with the person's other samples, and with the other saved people. */
private class SampleNumbers(
    /** Mean cosine to the person's other samples; null with a single sample. */
    val alike: Float?,
    /** Name and cosine of another person with a sample closer to this one than any of its own siblings; null when none. */
    val closer: Pair<String, Float>?,
)

private fun sampleNumbers(all: List<SpeakerPersonDetail>, index: Int): List<SampleNumbers> {
    val own = all[index].voices
    return own.indices.map { v ->
        val siblings = own.indices.filter { it != v }.map { cosine(own[v], own[it]) }
        val ownBest = siblings.maxOrNull()
        val other = all.indices.filter { it != index }
            .flatMap { p -> all[p].voices.map { all[p].person.name to cosine(own[v], it) } }
            .maxByOrNull { it.second }
        SampleNumbers(
            alike = if (siblings.isEmpty()) null else siblings.average().toFloat(),
            closer = other?.takeIf { ownBest != null && it.second > ownBest },
        )
    }
}

/** Gallery vectors are unit length, so the dot product is the cosine. */
private fun cosine(a: FloatArray, b: FloatArray): Float {
    var sum = 0f
    for (i in a.indices) sum += a[i] * b[i]
    return sum
}

/** The saved voice samples of person [index]: numbers, source, playback and removal. */
@Composable
internal fun VoiceSamples(
    all: List<SpeakerPersonDetail>,
    index: Int,
    playingSample: Long?,
    onToggle: (VoiceSample) -> Unit,
    onRemove: (voiceId: Long, clearName: Boolean) -> Unit,
) {
    val self = all[index]
    val numbers = remember(all, index) { sampleNumbers(all, index) }
    // With two samples both score the same, so there is no lowest one.
    val lowest = if (numbers.size < 3) -1 else numbers.indices.minBy { numbers[it].alike ?: 1f }
    val dateFormat = DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.getDefault())
    var removing by rememberSaveable { mutableStateOf<Long?>(null) }

    self.samples.forEachIndexed { v, sample ->
        val clip = sample.clip
        val muted = MaterialTheme.colorScheme.onSurfaceVariant
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.ppl_ui_sample_title, v + 1, minutesText(self.voiceSeconds[v])),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    if (clip == null) {
                        stringResource(R.string.ppl_ui_sample_no_source)
                    } else {
                        "${clip.title} · ${dateFormat.format(Date(clip.createdAt))}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = muted,
                )
                numbers[v].alike?.let { alike ->
                    Text(
                        stringResource(
                            if (v == lowest) R.string.ppl_ui_sample_lowest else R.string.ppl_ui_sample_alike,
                            percentText(alike),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (v == lowest) MaterialTheme.colorScheme.error else muted,
                    )
                }
                numbers[v].closer?.let { (name, similarity) ->
                    Text(
                        stringResource(R.string.ppl_ui_sample_closer, name, percentText(similarity)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            if (clip != null) {
                val playing = playingSample == sample.id
                IconButton(onClick = { onToggle(sample) }) {
                    Icon(
                        if (playing) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                        contentDescription = stringResource(if (playing) R.string.ppl_ui_sample_stop else R.string.ppl_ui_sample_play),
                    )
                }
            }
            // The last sample stays: a person without one could never be recognised.
            IconButton(onClick = { removing = sample.id }, enabled = self.samples.size > 1) {
                Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.ppl_ui_sample_remove))
            }
        }
        HorizontalDivider()
    }

    val target = self.samples.indexOfFirst { it.id == removing }
    if (target >= 0) {
        val sample = self.samples[target]
        var clearName by rememberSaveable(sample.id) { mutableStateOf(true) }
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(stringResource(R.string.ppl_ui_sample_remove_title, target + 1)) },
            text = {
                Column {
                    Text(stringResource(R.string.ppl_ui_sample_remove_body, self.person.name))
                    if (sample.clip != null) {
                        Row(
                            Modifier.fillMaxWidth()
                                .toggleable(value = clearName, role = Role.Checkbox, onValueChange = { clearName = it })
                                .padding(top = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = clearName, onCheckedChange = null)
                            Text(stringResource(R.string.ppl_ui_sample_remove_name), Modifier.padding(start = 8.dp))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { removing = null; onRemove(sample.id, clearName) }) {
                    Text(stringResource(R.string.ppl_ui_sample_remove_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { removing = null }) { Text(stringResource(R.string.ppl_ui_cancel)) }
            },
        )
    }
}
