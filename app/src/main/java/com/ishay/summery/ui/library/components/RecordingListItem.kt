package com.ishay.summery.ui.library.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ishay.summery.R
import com.ishay.summery.domain.Recording
import com.ishay.summery.domain.RecordingSource
import com.ishay.summery.domain.StageStatus
import com.ishay.summery.domain.Tag
import com.ishay.summery.ui.common.TagChip
import com.ishay.summery.ui.library.LibraryEntry

class RecordingActions(
    val onOpen: (Recording) -> Unit,
    val onRename: (Recording) -> Unit,
    val onRetranscribe: (Recording) -> Unit,
    val onSummarize: (Recording) -> Unit,
    val onCancel: (Recording) -> Unit,
    val onDelete: (Recording) -> Unit,
    /** Long-press starts batch selection; in selection mode taps and long-presses toggle. */
    val onToggleSelect: (Recording) -> Unit,
)

private fun StageStatus.busy() = this == StageStatus.QUEUED || this == StageStatus.RUNNING

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordingListItem(
    entry: LibraryEntry,
    actions: RecordingActions,
    selectionMode: Boolean,
    selected: Boolean,
    speakersEnabled: Boolean = false,
    speakerProgress: Float? = null,
    modifier: Modifier = Modifier,
    tags: List<Tag> = emptyList(),
    onTagClick: (Tag) -> Unit = {},
    partCount: Int? = null,
    /** False under a day header, where only the time is needed. */
    showDate: Boolean = true,
) {
    val recording = entry.recording
    val requestDelete by rememberUpdatedState { actions.onDelete(recording) }
    val dismissState = rememberSwipeToDismissBoxState(
        confirmValueChange = { target ->
            if (target != SwipeToDismissBoxValue.Settled) requestDelete()
            // Never settle on a dismissed value: the row is removed only after the user confirms.
            false
        },
    )
    SwipeToDismissBox(
        state = dismissState,
        modifier = modifier,
        enableDismissFromStartToEnd = !selectionMode,
        enableDismissFromEndToStart = !selectionMode,
        backgroundContent = {
            val direction = dismissState.dismissDirection
            if (direction != SwipeToDismissBoxValue.Settled) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(MaterialTheme.shapes.medium)
                        .background(MaterialTheme.colorScheme.errorContainer)
                        .padding(horizontal = 24.dp),
                    contentAlignment = if (direction == SwipeToDismissBoxValue.StartToEnd) {
                        Alignment.CenterStart
                    } else {
                        Alignment.CenterEnd
                    },
                ) {
                    Icon(
                        Icons.Filled.Delete,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
        },
        content = {
            RecordingCard(entry, actions, selectionMode, selected, speakersEnabled, speakerProgress, tags, onTagClick, partCount, showDate)
        },
    )
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun RecordingCard(
    entry: LibraryEntry,
    actions: RecordingActions,
    selectionMode: Boolean,
    selected: Boolean,
    speakersEnabled: Boolean,
    speakerProgress: Float?,
    tags: List<Tag>,
    onTagClick: (Tag) -> Unit,
    partCount: Int?,
    showDate: Boolean,
) {
    val context = LocalContext.current
    val recording = entry.recording
    val checkboxDescription = stringResource(
        if (selected) R.string.lib_item_selected else R.string.lib_item_not_selected,
        entry.name ?: stringResource(R.string.lib_recording),
    )
    var menuOpen by remember { mutableStateOf(false) }
    val transcriptBusy = recording.transcriptStatus.busy()
    val summaryBusy = recording.summaryStatus.busy()
    val summarizable = if (recording.source == RecordingSource.GROUP) {
        !transcriptBusy
    } else {
        recording.transcriptStatus == StageStatus.DONE
    }
    val failed = recording.transcriptStatus == StageStatus.FAILED || recording.summaryStatus == StageStatus.FAILED

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) { this.selected = selected },
        colors = CardDefaults.cardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                Color.Unspecified
            },
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(
                    onClick = {
                        if (selectionMode) actions.onToggleSelect(recording) else actions.onOpen(recording)
                    },
                    onLongClick = { actions.onToggleSelect(recording) },
                )
                .padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = if (selectionMode) 16.dp else 4.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            if (selectionMode) {
                Box(
                    modifier = Modifier.size(40.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Checkbox(
                        checked = selected,
                        onCheckedChange = null,
                        modifier = Modifier.semantics {
                            contentDescription = checkboxDescription
                        },
                    )
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val time = if (showDate) {
                    formatDate(context, entry.startMs)
                } else {
                    android.text.format.DateUtils.formatDateTime(context, entry.startMs, android.text.format.DateUtils.FORMAT_SHOW_TIME)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = entry.name ?: stringResource(R.string.lib_recording),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = time + "  ·  " + formatDuration(recording.durationMs),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                if (!recording.subtitle.isNullOrBlank()) {
                    Text(
                        text = recording.subtitle,
                        style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content),
                        color = MaterialTheme.colorScheme.secondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (recording.transcriptStatus != StageStatus.DONE) {
                        TranscriptChip(recording.transcriptStatus, recording.transcriptProgress)
                    }
                    if (recording.summaryStatus != StageStatus.DONE) {
                        SummaryChip(recording.summaryStatus)
                    }
                    if (recording.speakersStatus != StageStatus.DONE &&
                        (recording.speakersStatus != StageStatus.NONE || (speakersEnabled && recording.transcriptStatus == StageStatus.DONE))
                    ) {
                        SpeakersChip(recording.speakersStatus, speakerProgress)
                    }
                    if (partCount != null) {
                        Text(
                            text = context.resources.getQuantityString(R.plurals.merge_parts_badge, partCount, partCount),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier
                                .background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.small)
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
                if (entry.voices.isNotEmpty() || entry.namedByVoice || entry.duplicate) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        entry.voices.forEach { VoiceChip(it) }
                        if (entry.namedByVoice) VoiceChip(stringResource(R.string.order_named_by_voice))
                        if (entry.duplicate) VoiceChip(stringResource(R.string.order_possible_duplicate))
                    }
                }
                if (tags.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        tags.take(3).forEach { tag ->
                            TagChip(tag, onClick = { onTagClick(tag) })
                        }
                        if (tags.size > 3) {
                            Text(
                                text = stringResource(R.string.taglib_more, tags.size - 3),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (recording.transcriptStatus == StageStatus.RUNNING) {
                    LinearProgressIndicator(
                        progress = { recording.transcriptProgress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (recording.speakersStatus == StageStatus.RUNNING && speakerProgress != null) {
                    LinearProgressIndicator(
                        progress = { speakerProgress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (failed && !recording.error.isNullOrBlank()) {
                    Text(
                        text = recording.error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (!selectionMode) Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.lib_menu_more))
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.lib_menu_rename)) },
                        leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            actions.onRename(recording)
                        },
                    )
                    if (recording.source != RecordingSource.GROUP) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.lib_menu_retranscribe)) },
                            leadingIcon = { Icon(Icons.Filled.Refresh, contentDescription = null) },
                            enabled = !transcriptBusy && !summaryBusy,
                            onClick = {
                                menuOpen = false
                                actions.onRetranscribe(recording)
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.lib_menu_summarize)) },
                        leadingIcon = { Icon(LibraryIcons.Notes, contentDescription = null) },
                        enabled = summarizable && !summaryBusy,
                        onClick = {
                            menuOpen = false
                            actions.onSummarize(recording)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.lib_menu_cancel)) },
                        leadingIcon = { Icon(Icons.Filled.Close, contentDescription = null) },
                        enabled = transcriptBusy || summaryBusy,
                        onClick = {
                            menuOpen = false
                            actions.onCancel(recording)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.lib_menu_delete)) },
                        leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            actions.onDelete(recording)
                        },
                    )
                }
            }
        }
    }
}
@Composable
private fun VoiceChip(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .background(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.shapes.small)
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}
