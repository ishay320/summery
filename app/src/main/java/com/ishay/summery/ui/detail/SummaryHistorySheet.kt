package com.ishay.summery.ui.detail

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ishay.summery.R
import com.ishay.summery.domain.SummaryNote
import com.ishay.summery.domain.SummaryVersion

private sealed interface HistoryEntry {
    val at: Long

    data class Note(val note: SummaryNote) : HistoryEntry {
        override val at: Long get() = note.createdAt
    }

    data class Version(val version: SummaryVersion) : HistoryEntry {
        override val at: Long get() = version.createdAt
    }
}

/** Timeline of the user's notes and every generated summary, newest first. [currentMarkdown] hides the restore action for the live version. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SummaryHistorySheet(
    notes: List<SummaryNote>,
    versions: List<SummaryVersion>,
    currentMarkdown: String?,
    onRestore: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val entries = remember(notes, versions) {
        (notes.map { HistoryEntry.Note(it) } + versions.map { HistoryEntry.Version(it) })
            .sortedByDescending { it.at }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.sn_history_title), style = MaterialTheme.typography.titleLarge)
            if (entries.isEmpty()) {
                Text(stringResource(R.string.sn_history_empty), style = MaterialTheme.typography.bodyMedium)
            }
            entries.forEach { entry ->
                HorizontalDivider()
                when (entry) {
                    is HistoryEntry.Note -> NoteEntry(entry.note)
                    is HistoryEntry.Version -> VersionEntry(
                        version = entry.version,
                        isCurrent = entry.version.markdown == currentMarkdown,
                        onRestore = { onRestore(entry.version.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun NoteEntry(note: SummaryNote) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        TimestampLine(note.createdAt, showVoice = note.viaVoice)
        Text(stringResource(R.string.sn_note_entry, note.text), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun VersionEntry(version: SummaryVersion, isCurrent: Boolean, onRestore: () -> Unit) {
    var expanded by rememberSaveable(version.id) { mutableStateOf(false) }
    val lines = remember(version.markdown) { version.markdown.lines() }
    val shown = if (expanded || lines.size <= PREVIEW_LINES) version.markdown else lines.take(PREVIEW_LINES).joinToString("\n")

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TimestampLine(version.createdAt, showVoice = false)
        Text(
            stringResource(R.string.sn_version_entry, version.model, version.notesCount),
            style = MaterialTheme.typography.bodyMedium,
        )
        MarkdownView(shown)
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (lines.size > PREVIEW_LINES) {
                TextButton(onClick = { expanded = !expanded }) {
                    Text(stringResource(if (expanded) R.string.sn_show_less else R.string.sn_show_more))
                }
            }
        }
        if (!isCurrent) {
            OutlinedButton(onClick = onRestore, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.sn_restore))
            }
        }
    }
}

@Composable
private fun TimestampLine(at: Long, showVoice: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            DateUtils.formatDateTime(
                LocalContext.current,
                at,
                DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (showVoice) {
            Icon(
                Icons.Filled.Mic,
                contentDescription = stringResource(R.string.sn_voice_note),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private const val PREVIEW_LINES = 6
