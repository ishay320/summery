package com.ishay.summery.ui.library.components

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ishay.summery.R
import com.ishay.summery.domain.StageStatus

@Composable
fun TranscriptChip(status: StageStatus, progress: Float, modifier: Modifier = Modifier) {
    val label = when (status) {
        StageStatus.NONE -> stringResource(R.string.lib_chip_transcript_none)
        StageStatus.QUEUED -> stringResource(R.string.lib_chip_transcript_queued)
        StageStatus.RUNNING ->
            stringResource(R.string.lib_chip_transcript_running, (progress.coerceIn(0f, 1f) * 100).toInt())
        StageStatus.DONE -> stringResource(R.string.lib_chip_transcript_done)
        StageStatus.FAILED -> stringResource(R.string.lib_chip_transcript_failed)
    }
    StatusChip(label, status, modifier)
}

@Composable
fun SummaryChip(status: StageStatus, modifier: Modifier = Modifier) {
    val label = when (status) {
        StageStatus.NONE -> stringResource(R.string.lib_chip_summary_none)
        StageStatus.QUEUED -> stringResource(R.string.lib_chip_summary_queued)
        StageStatus.RUNNING -> stringResource(R.string.lib_chip_summary_running)
        StageStatus.DONE -> stringResource(R.string.lib_chip_summary_done)
        StageStatus.FAILED -> stringResource(R.string.lib_chip_summary_failed)
    }
    StatusChip(label, status, modifier)
}

@Composable
fun SpeakersChip(status: StageStatus, progress: Float?, modifier: Modifier = Modifier) {
    val label = when (status) {
        StageStatus.NONE -> stringResource(R.string.lib_chip_speakers_none)
        StageStatus.QUEUED -> stringResource(R.string.lib_chip_speakers_queued)
        StageStatus.RUNNING ->
            if (progress != null) stringResource(R.string.lib_chip_speakers_running_pct, (progress.coerceIn(0f, 1f) * 100).toInt())
            else stringResource(R.string.lib_chip_speakers_running)
        StageStatus.DONE -> stringResource(R.string.lib_chip_speakers_done)
        StageStatus.FAILED -> stringResource(R.string.lib_chip_speakers_failed)
    }
    StatusChip(label, status, modifier)
}

@Composable
private fun StatusChip(label: String, status: StageStatus, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    val (container: Color, content: Color) = when (status) {
        StageStatus.NONE -> scheme.surfaceVariant to scheme.onSurfaceVariant
        StageStatus.QUEUED -> scheme.secondaryContainer to scheme.onSecondaryContainer
        StageStatus.RUNNING -> scheme.primaryContainer to scheme.onPrimaryContainer
        StageStatus.DONE -> scheme.tertiaryContainer to scheme.onTertiaryContainer
        StageStatus.FAILED -> scheme.errorContainer to scheme.onErrorContainer
    }
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = container,
        contentColor = content,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}
