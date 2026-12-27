package com.ishay.summery.ui.digest

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ishay.summery.R
import com.ishay.summery.domain.DigestKind
import com.ishay.summery.domain.DigestRange
import com.ishay.summery.domain.RecordingSource
import com.ishay.summery.domain.StageStatus
import java.text.NumberFormat

/** Picks the recordings of a day or person and starts its digest. Only saved summaries are sent to the LLM. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DigestConfirmSheet(
    kind: DigestKind,
    key: String,
    onDismiss: () -> Unit,
    onStarted: () -> Unit,
) {
    val viewModel: DigestViewModel = hiltViewModel()
    LaunchedEffect(kind, key) { viewModel.open(kind, key) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    // Until the model has switched, it still holds the previously opened day or person.
    val s = state?.takeIf { it.kind == kind && it.key == key } ?: return
    val context = LocalContext.current

    val since = digestSinceMs(s.range, System.currentTimeMillis())
    val withSummary = s.members.filter { it.stamp != null && it.startMs >= since }
    val chosen = withSummary.filter { it.id !in s.unchecked }
    val missing = s.members.filter { it.stamp == null && it.startMs >= since }
    val estimate = viewModel.estimate(chosen.sumOf { it.stamp?.chars ?: 0 })
    val tokens = NumberFormat.getIntegerInstance().format(estimate.tokens)
    val calls = context.resources.getQuantityString(R.plurals.digest_llm_calls, estimate.calls, estimate.calls)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(R.string.digest_sheet_title, s.title), style = MaterialTheme.typography.titleLarge)
            Text(
                stringResource(R.string.digest_sheet_lead),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (s.kind == DigestKind.PERSON) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DigestRange.entries.forEach { range ->
                        FilterChip(
                            selected = s.range == range,
                            onClick = { viewModel.setRange(range) },
                            label = { Text(stringResource(rangeLabelRes(range))) },
                        )
                    }
                }
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                if (withSummary.isEmpty() && missing.isEmpty()) {
                    Text(stringResource(R.string.digest_sheet_none), style = MaterialTheme.typography.bodyMedium)
                }
                if (withSummary.isNotEmpty()) {
                    Text(
                        context.resources.getQuantityString(R.plurals.digest_included, chosen.size, chosen.size),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    withSummary.forEach { member ->
                        IncludedRow(
                            member = member,
                            included = member.id !in s.unchecked,
                            onToggle = { viewModel.toggleIncluded(member.id) },
                        )
                    }
                }
                if (missing.isNotEmpty()) {
                    Text(
                        context.resources.getQuantityString(R.plurals.digest_not_included, missing.size, missing.size),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    missing.forEach { member ->
                        MissingRow(member = member, onSummarize = { viewModel.summarize(member.recording) })
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.digest_estimate, tokens, calls),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.digest_cancel)) }
                Button(
                    enabled = chosen.isNotEmpty(),
                    onClick = {
                        viewModel.generate()
                        onStarted()
                    },
                ) { Text(stringResource(R.string.digest_generate)) }
            }
        }
    }
}

@Composable
private fun IncludedRow(member: DigestMember, included: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = included, onCheckedChange = null)
        Column(Modifier.weight(1f).padding(start = 8.dp)) {
            Text(member.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                digestStampLabel(member.startMs),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun MissingRow(member: DigestMember, onSummarize: () -> Unit) {
    val recording = member.recording
    val busy = recording.summaryStatus == StageStatus.QUEUED || recording.summaryStatus == StageStatus.RUNNING
    val canSummarize = recording.transcriptStatus == StageStatus.DONE || recording.source == RecordingSource.GROUP
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(member.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                digestStampLabel(member.startMs),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        when {
            busy -> Text(
                stringResource(R.string.digest_button_running),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            canSummarize -> TextButton(onClick = onSummarize) { Text(stringResource(R.string.digest_summarize_first)) }
            else -> Text(
                stringResource(R.string.digest_not_transcribed),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun rangeLabelRes(range: DigestRange): Int = when (range) {
    DigestRange.WEEK -> R.string.digest_range_week
    DigestRange.MONTH -> R.string.digest_range_month
    DigestRange.ALL -> R.string.digest_range_all
}
