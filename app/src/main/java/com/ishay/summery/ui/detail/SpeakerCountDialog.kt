package com.ishay.summery.ui.detail

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.ishay.summery.R

private val SPEAKER_CHOICES = listOf(2, 3, 4, 5, 6)
private const val MAX_SPEAKERS = 20

/** Asks how many speakers this recording has. 0 = detect automatically. [onConfirm] receives the chosen count. */
@Composable
fun SpeakerCountDialog(initial: Int, onDismiss: () -> Unit, onConfirm: (Int) -> Unit) {
    var count by remember { mutableIntStateOf(initial) }
    var customMode by remember { mutableStateOf(initial != 0 && initial !in SPEAKER_CHOICES) }
    var customText by remember { mutableStateOf(if (customMode) initial.toString() else "") }
    val canConfirm = !customMode || count > 0

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.set_dia_speakers)) },
        text = {
            Column {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                ) {
                    FilterChip(
                        selected = !customMode && count == 0,
                        onClick = { customMode = false; count = 0 },
                        label = { Text(stringResource(R.string.set_dia_speakers_auto)) },
                    )
                    SPEAKER_CHOICES.forEach { n ->
                        FilterChip(
                            selected = !customMode && count == n,
                            onClick = { customMode = false; count = n },
                            label = { Text(n.toString()) },
                        )
                    }
                    FilterChip(
                        selected = customMode,
                        onClick = {
                            customMode = true
                            count = customText.toIntOrNull()?.coerceIn(1, MAX_SPEAKERS) ?: 0
                        },
                        label = { Text(stringResource(R.string.set_dia_speakers_custom)) },
                    )
                }
                if (customMode) {
                    OutlinedTextField(
                        value = customText,
                        onValueChange = { text ->
                            customText = text.filter(Char::isDigit).take(2)
                            count = customText.toIntOrNull()?.coerceIn(1, MAX_SPEAKERS) ?: 0
                        },
                        label = { Text(stringResource(R.string.set_dia_speakers_custom_field)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                Text(
                    stringResource(R.string.set_dia_speakers_help),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            TextButton(enabled = canConfirm, onClick = { onConfirm(count) }) {
                Text(stringResource(R.string.detail_speakers_identify_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.set_cancel)) }
        },
    )
}
