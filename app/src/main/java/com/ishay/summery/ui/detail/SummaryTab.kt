package com.ishay.summery.ui.detail

import android.os.SystemClock
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.ishay.summery.R
import com.ishay.summery.domain.DictationState
import com.ishay.summery.domain.ProviderType
import com.ishay.summery.domain.PromptPreset
import com.ishay.summery.domain.Recording
import com.ishay.summery.domain.StageStatus
import com.ishay.summery.domain.Summary
import com.ishay.summery.domain.SummaryNote
import com.ishay.summery.domain.SummaryVersion
import com.ishay.summery.domain.UsageTotals
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable
fun SummaryTab(
    state: DetailUiState,
    onSelectPreset: (String) -> Unit,
    onSummarize: (String?) -> Unit,
    onTranscribe: () -> Unit,
    onTranscribeOnly: () -> Unit,
    onCancelTranscribe: () -> Unit,
    progressLog: List<String>,
    summaryStartedAt: Long?,
    onCancelSummary: () -> Unit,
    onCreateTasks: () -> Unit,
    notes: List<SummaryNote>,
    versions: List<SummaryVersion>,
    dictation: DictationState,
    onAddNote: (text: String, viaVoice: Boolean, regenerate: Boolean) -> Unit,
    onDeleteNote: (Long) -> Unit,
    onRegenerate: () -> Unit,
    onMicStart: () -> Unit,
    onMicStop: () -> Unit,
    onDictationConsumed: () -> Unit,
    onCancelDictation: () -> Unit,
    onOpenHistory: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val recording = state.recording ?: return
    val summary = state.summary
    val transcribing = recording.transcriptStatus == StageStatus.RUNNING ||
        recording.transcriptStatus == StageStatus.QUEUED
    val summarizing = recording.summaryStatus == StageStatus.RUNNING ||
        recording.summaryStatus == StageStatus.QUEUED
    val hasTranscript = state.transcript?.segments?.isNotEmpty() == true
    val transcriptFailed = recording.transcriptStatus == StageStatus.FAILED
    val summaryFailed = recording.summaryStatus == StageStatus.FAILED

    Column(
        modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (transcribing) {
            TranscribingCard(recording, onCancelTranscribe)
        } else if (transcriptFailed) {
            StatusCard(
                title = stringResource(R.string.detail_transcribe_failed),
                message = recording.error,
                isError = true,
            ) {
                if (state.audioAvailable && !state.isGroup) {
                    Button(onClick = onTranscribe) { Text(stringResource(R.string.detail_retry)) }
                }
            }
        } else if (!hasTranscript && summary == null) {
            StatusCard(
                title = stringResource(R.string.detail_no_transcript_title),
                message = stringResource(
                    when {
                        !state.audioAvailable -> R.string.detail_audio_missing
                        state.isGroup -> R.string.mergedet_group_no_transcript_body
                        else -> R.string.detail_no_transcript_body
                    },
                ),
            ) {
                if (state.audioAvailable && !state.isGroup) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onTranscribe) { Text(stringResource(R.string.detail_transcribe)) }
                        OutlinedButton(onClick = onTranscribeOnly) { Text(stringResource(R.string.imp_transcribe_only)) }
                    }
                }
            }
        }

        if (summarizing) {
            SummarizingCard(recording, transcribing, progressLog, summaryStartedAt, onCancelSummary)
        } else if (summaryFailed && hasTranscript) {
            StatusCard(
                title = stringResource(R.string.detail_summarize_failed),
                message = recording.error,
                isError = true,
            ) {
                PresetPicker(state.presets, state.selectedPresetId, onSelectPreset)
                Button(onClick = { onSummarize(state.selectedPresetId) }) {
                    Text(stringResource(R.string.detail_retry))
                }
                LogDetails(progressLog)
            }
        } else if (summary == null && (hasTranscript || state.isGroup) && !transcribing) {
            ReadyToSummarize(state, onSelectPreset, onSummarize)
        }

        if (summary != null) {
            SummaryContent(state, summary, summarizing, onSelectPreset, onSummarize, onCreateTasks)
        }

        if (hasTranscript && !transcribing) {
            SummaryNotesCard(
                notes = notes,
                summarizing = summarizing,
                dictationState = dictation,
                onAdd = onAddNote,
                onDelete = onDeleteNote,
                onRegenerate = onRegenerate,
                onMicStart = onMicStart,
                onMicStop = onMicStop,
                onDictationConsumed = onDictationConsumed,
                onCancelDictation = onCancelDictation,
                onOpenHistory = onOpenHistory.takeIf { notes.isNotEmpty() || versions.size > 1 },
            )
        }
    }
}

@Composable
private fun SummarizingCard(
    recording: Recording,
    transcribing: Boolean,
    log: List<String>,
    startedAtMs: Long?,
    onCancel: () -> Unit,
) {
    val queued = recording.summaryStatus == StageStatus.QUEUED
    val waiting = queued && transcribing
    val fallbackStart = remember { System.currentTimeMillis() }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(waiting) {
        if (waiting) return@LaunchedEffect
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(1000)
        }
    }
    val elapsedSeconds = ((nowMs - (startedAtMs ?: fallbackStart)).coerceAtLeast(0)) / 1000
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        stringResource(
                            when {
                                !queued -> R.string.detail_summarizing
                                transcribing -> R.string.detail_summary_waiting
                                recording.error != null -> R.string.detail_summary_retrying
                                else -> R.string.detail_summary_starting
                            },
                        ),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    if (!waiting) {
                        Text(
                            stringResource(R.string.detail_summary_elapsed, formatTimestamp(elapsedSeconds * 1000)),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (queued && !transcribing && recording.error != null) {
                        Text(recording.error!!, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (!waiting) {
                LogLines(log.takeLast(SUMMARY_LOG_PREVIEW_LINES))
                TextButton(onClick = onCancel) { Text(stringResource(R.string.detail_cancel)) }
            }
        }
    }
}

@Composable
private fun LogDetails(log: List<String>) {
    if (log.isEmpty()) return
    var expanded by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { expanded = !expanded }) {
        Text(stringResource(if (expanded) R.string.detail_log_hide else R.string.detail_log_show))
    }
    if (expanded) LogLines(log)
}

@Composable
private fun LogLines(lines: List<String>) {
    if (lines.isEmpty()) return
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        for (line in lines) {
            Text(
                text = line,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = FontFamily.Monospace,
                    textDirection = TextDirection.Ltr,
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private const val SUMMARY_LOG_PREVIEW_LINES = 6

@Composable
private fun TranscribingCard(recording: Recording, onCancel: () -> Unit) {
    val running = recording.transcriptStatus == StageStatus.RUNNING && recording.transcriptProgress > 0f
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = if (running) {
                    stringResource(
                        R.string.detail_transcribing_pct,
                        (recording.transcriptProgress * 100).roundToInt().coerceIn(0, 100),
                    )
                } else {
                    stringResource(R.string.detail_transcribing)
                },
                style = MaterialTheme.typography.titleMedium,
            )
            if (running) {
                LinearProgressIndicator(
                    progress = { recording.transcriptProgress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            TextButton(onClick = onCancel) { Text(stringResource(R.string.detail_cancel)) }
        }
    }
}

@Composable
private fun StatusCard(
    title: String,
    message: String?,
    isError: Boolean = false,
    actions: @Composable () -> Unit,
) {
    Card(
        Modifier.fillMaxWidth(),
        colors = if (isError) {
            CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
        } else {
            CardDefaults.cardColors()
        },
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (isError) {
                Text(
                    text = message?.takeIf { it.isNotBlank() } ?: stringResource(R.string.detail_unknown_error),
                    style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content),
                    modifier = Modifier.fillMaxWidth(),
                )
            } else if (message != null) {
                Text(message, style = MaterialTheme.typography.bodyMedium)
            }
            actions()
        }
    }
}

@Composable
private fun ReadyToSummarize(
    state: DetailUiState,
    onSelectPreset: (String) -> Unit,
    onSummarize: (String?) -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(R.string.detail_ready_title), style = MaterialTheme.typography.titleMedium)
            PresetPicker(state.presets, state.selectedPresetId, onSelectPreset)
            Button(
                onClick = { onSummarize(state.selectedPresetId) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
            ) {
                Text(stringResource(R.string.detail_summarize), style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@Composable
private fun SummaryContent(
    state: DetailUiState,
    summary: Summary,
    summarizing: Boolean,
    onSelectPreset: (String) -> Unit,
    onSummarize: (String?) -> Unit,
    onCreateTasks: () -> Unit,
) {
    if (summary.markdown.isBlank()) {
        Text(stringResource(R.string.detail_summary_empty), style = MaterialTheme.typography.bodyMedium)
    } else {
        MarkdownView(summary.markdown)
    }

    HorizontalDivider()

    val presetName = state.presets.firstOrNull { it.id == summary.presetId }?.name ?: summary.presetId
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(R.string.detail_meta_preset, presetName),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            stringResource(R.string.detail_meta_model, providerName(summary.provider), summary.model),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            stringResource(
                R.string.detail_meta_created,
                DateUtils.formatDateTime(
                    androidx.compose.ui.platform.LocalContext.current,
                    summary.createdAt,
                    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH,
                ),
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    CostMeter(state.usage)
    Button(
        onClick = onCreateTasks,
        enabled = !summarizing,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(R.string.s2t_entry))
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.detail_regenerate_header), style = MaterialTheme.typography.titleSmall)
        PresetPicker(state.presets, state.selectedPresetId, onSelectPreset)
        OutlinedButton(
            onClick = { onSummarize(state.selectedPresetId) },
            enabled = !summarizing,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.detail_regenerate))
        }
    }
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun CostMeter(usage: UsageTotals?) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.detail_cost_label), style = MaterialTheme.typography.titleSmall)
        if (usage == null || usage.calls == 0) {
            Text(stringResource(R.string.detail_cost_none), style = MaterialTheme.typography.bodyMedium)
        } else {
            val prefix = if (usage.hasUnpricedCalls) "~" else ""
            Text(
                text = stringResource(
                    R.string.detail_cost_line,
                    prefix + formatUsd(usage.costUsd),
                    formatCount(usage.inputTokens),
                    formatCount(usage.outputTokens),
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (usage.hasUnpricedCalls) {
                Text(
                    stringResource(R.string.detail_cost_unpriced_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PresetPicker(
    presets: List<PromptPreset>,
    selectedId: String?,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedName = presets.firstOrNull { it.id == selectedId }?.name
    Box(Modifier.fillMaxWidth()) {
        OutlinedButton(
            onClick = { expanded = true },
            enabled = presets.isNotEmpty(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = selectedName?.let { stringResource(R.string.detail_preset_label, it) }
                    ?: stringResource(R.string.detail_preset_none),
                modifier = Modifier.weight(1f),
                maxLines = 1,
            )
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            for (preset in presets) {
                DropdownMenuItem(
                    text = { Text(preset.name) },
                    onClick = {
                        expanded = false
                        onSelect(preset.id)
                    },
                )
            }
        }
    }
}

private fun providerName(type: ProviderType): String = when (type) {
    ProviderType.GEMINI -> "Gemini"
    ProviderType.OPENAI_COMPATIBLE -> "OpenAI-compatible"
    ProviderType.ANTHROPIC -> "Anthropic"
}
