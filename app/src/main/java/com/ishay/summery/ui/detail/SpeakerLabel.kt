package com.ishay.summery.ui.detail

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.ishay.summery.R
import com.ishay.summery.domain.SpeakerProgressState
import com.ishay.summery.domain.SpeakerStage
import com.ishay.summery.domain.StageStatus
import kotlinx.coroutines.delay

private val SPEAKER_COLORS = listOf(
    Color(0xFF1E88E5), Color(0xFFE53935), Color(0xFF43A047), Color(0xFF8E24AA),
    Color(0xFFF57C00), Color(0xFF00897B), Color(0xFFD81B60), Color(0xFF6D4C41),
)

fun speakerColor(index: Int): Color = SPEAKER_COLORS[index.mod(SPEAKER_COLORS.size)]

@Composable
fun SpeakerAvatar(index: Int, name: String, modifier: Modifier = Modifier) {
    Box(modifier.size(24.dp).background(speakerColor(index), CircleShape), contentAlignment = Alignment.Center) {
        Text(
            text = name.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: (index + 1).toString(),
            style = MaterialTheme.typography.labelMedium,
            color = Color.White,
        )
    }
}

@Composable
fun SpeakerLabel(index: Int, name: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val color = speakerColor(index)
    Row(
        modifier
            .clickable(onClick = onClick)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SpeakerAvatar(index, name)
        Text(
            text = name,
            style = MaterialTheme.typography.labelLarge.copy(textDirection = TextDirection.Content),
            color = color,
        )
    }
}

@Composable
fun SpeakersStatusCard(
    status: StageStatus,
    progress: SpeakerProgressState?,
    error: String?,
    canRetry: Boolean,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    when (status) {
        StageStatus.QUEUED, StageStatus.RUNNING -> {
            val waiting = status == StageStatus.QUEUED
            // The start time lives in SpeakerProgress (not in this composable), so leaving and re-opening the tab keeps counting.
            val fallbackStart = remember { System.currentTimeMillis() }
            var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
            LaunchedEffect(waiting) {
                if (waiting) return@LaunchedEffect
                while (true) {
                    nowMs = System.currentTimeMillis()
                    delay(1000)
                }
            }
            val startedAt = progress?.startedAtMs?.takeIf { it > 0 } ?: fallbackStart
            val elapsedSeconds = ((nowMs - startedAt).coerceAtLeast(0)) / 1000
            val fraction = progress?.fraction?.coerceIn(0f, 1f)
            Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                Row(
                    Modifier.padding(start = 16.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                        Text(
                            text = if (!waiting && fraction != null) {
                                stringResource(R.string.detail_speakers_identifying_pct, (fraction * 100).toInt())
                            } else {
                                stringResource(R.string.detail_speakers_identifying)
                            },
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Text(
                            text = if (waiting) {
                                stringResource(R.string.detail_speakers_waiting)
                            } else {
                                val stage = progress?.stage?.let { stringResource(speakerStageLabel(it)) }
                                val elapsed = stringResource(R.string.detail_summary_elapsed, formatTimestamp(elapsedSeconds * 1000))
                                if (stage != null) "$stage \u00B7 $elapsed" else elapsed
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = onCancel) { Text(stringResource(R.string.detail_cancel)) }
                }
                if (!waiting && fraction != null) {
                    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        }

        StageStatus.FAILED -> Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Row(
                Modifier.padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.detail_speakers_failed) + ": " +
                        (error?.takeIf { it.isNotBlank() } ?: stringResource(R.string.detail_unknown_error)),
                    style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f).padding(vertical = 8.dp),
                )
                if (canRetry) TextButton(onClick = onRetry) { Text(stringResource(R.string.detail_retry)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.detail_speakers_dismiss)) }
            }
        }

        else -> Unit
    }
}

private fun speakerStageLabel(stage: SpeakerStage): Int = when (stage) {
    SpeakerStage.DECODING -> R.string.detail_speakers_stage_decoding
    SpeakerStage.ANALYZING -> R.string.detail_speakers_stage_analyzing
    SpeakerStage.GROUPING -> R.string.detail_speakers_stage_grouping
    SpeakerStage.SAVING -> R.string.detail_speakers_stage_saving
}

@Composable
fun RenameSpeakerDialog(
    initial: String,
    defaultName: String,
    onDismiss: () -> Unit,
    onOpenAll: () -> Unit,
    onSave: (String) -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.detail_speaker_rename_title)) },
        text = {
            Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.detail_speaker_rename_label)) },
                    placeholder = { Text(defaultName) },
                    supportingText = { Text(stringResource(R.string.detail_speaker_rename_hint)) },
                    textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Content),
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(onClick = onOpenAll) { Text(stringResource(R.string.detail_speaker_all)) }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(text) }) { Text(stringResource(R.string.detail_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.detail_cancel)) } },
    )
}
