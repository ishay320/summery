package com.ishay.summery.ui.detail

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ishay.summery.R
import com.ishay.summery.domain.Segment
import com.ishay.summery.domain.SpeakerProgressState
import com.ishay.summery.domain.StageStatus
import kotlinx.coroutines.flow.StateFlow

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TranscriptTab(
    state: DetailUiState,
    playerState: StateFlow<PlayerUiState>,
    onSeek: (Long) -> Unit,
    onSaveSegment: (startMs: Long, text: String) -> Unit,
    onCancelTranscribe: () -> Unit,
    onRenameSpeaker: (index: Int, name: String, saveVoice: Boolean) -> Unit,
    onMergeWithName: (from: Int, into: Int, name: String, saveVoice: Boolean) -> Unit,
    savedPersonNames: List<String>,
    onSavedVoiceMatch: suspend (index: Int, name: String) -> SavedVoiceMatch?,
    onIdentifySpeakers: () -> Unit,
    onCancelSpeakers: () -> Unit,
    onDismissSpeakersError: () -> Unit,
    speakerProgress: StateFlow<SpeakerProgressState?>,
    onPlaySample: (startMs: Long, endMs: Long) -> Unit,
    onMergeSpeakers: (from: Int, into: Int) -> Unit,
    onChangeSpeaker: (startMs: Long, speaker: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val recording = state.recording ?: return
    val segments = state.transcript?.segments.orEmpty()
    val transcribing = recording.transcriptStatus == StageStatus.RUNNING ||
        recording.transcriptStatus == StageStatus.QUEUED
    val withHours = recording.durationMs >= 3_600_000

    var query by rememberSaveable { mutableStateOf("") }
    var editing by remember { mutableStateOf<Segment?>(null) }
    var renamingSpeaker by remember { mutableStateOf<Int?>(null) }
    var pendingMerge by remember { mutableStateOf<PendingMerge?>(null) }
    var showPanel by remember { mutableStateOf(false) }
    var lineMenu by remember { mutableStateOf<Segment?>(null) }
    var changingSpeaker by remember { mutableStateOf<Segment?>(null) }
    val speakerStats = remember(segments) { computeSpeakerStats(segments) }
    val partStarts = remember(segments, state.parts) { partHeaderStarts(segments, state.parts) }
    val progress by speakerProgress.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val playing = playerState.collectAsStateWithLifecycle()

    val visible = remember(segments, query) {
        val q = query.trim()
        if (q.isEmpty()) segments.withIndex().toList() else segments.withIndex().filter { it.value.text.contains(q, ignoreCase = true) }
    }
    val currentSegments by rememberUpdatedState(segments)
    val activeIndex by remember {
        derivedStateOf {
            val p = playing.value
            if (!p.available || (!p.isPlaying && p.positionMs == 0L)) -1 else activeSegmentIndex(currentSegments, p.positionMs)
        }
    }
    val currentVisible by rememberUpdatedState(visible)
    val searching = query.isNotBlank()

    LaunchedEffect(activeIndex) {
        if (activeIndex < 0 || !playing.value.isPlaying || listState.isScrollInProgress) return@LaunchedEffect
        val target = currentVisible.indexOfFirst { it.index == activeIndex }
        if (target >= 0) listState.animateScrollToItem(target)
    }

    var previousCount by remember { mutableStateOf(segments.size) }
    LaunchedEffect(segments.size) {
        val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
        val wasAtEnd = lastVisible >= previousCount - 2
        previousCount = segments.size
        if (transcribing && !searching && segments.isNotEmpty() && wasAtEnd && !listState.isScrollInProgress) {
            listState.animateScrollToItem(segments.lastIndex)
        }
    }

    Column(modifier.fillMaxSize()) {
        if (transcribing) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (recording.transcriptProgress > 0f) {
                            stringResource(R.string.detail_transcribing_pct, (recording.transcriptProgress * 100).toInt().coerceIn(0, 100))
                        } else {
                            stringResource(R.string.detail_transcribing)
                        },
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onCancelTranscribe) { Text(stringResource(R.string.detail_cancel)) }
                }
                if (recording.transcriptProgress > 0f) {
                    LinearProgressIndicator(progress = { recording.transcriptProgress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        }

        SpeakersStatusCard(
            status = recording.speakersStatus,
            progress = progress,
            error = recording.error,
            canRetry = state.audioAvailable && segments.isNotEmpty() && !state.isGroup,
            onCancel = onCancelSpeakers,
            onRetry = onIdentifySpeakers,
            onDismiss = onDismissSpeakersError,
        )

        if (speakerStats.isNotEmpty() && !state.isGroup) {
            AssistChip(
                onClick = { showPanel = true },
                label = { Text(stringResource(R.string.detail_speakers_button, speakerStats.size)) },
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }

        if (state.isGroup) {
            Text(
                text = stringResource(R.string.mergedet_transcript_readonly),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }

        if (segments.isNotEmpty()) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                placeholder = { Text(stringResource(R.string.detail_search_hint)) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.detail_search_clear))
                        }
                    }
                },
                textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Content),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }

        if (segments.isEmpty()) {
            if (!transcribing) {
                Text(
                    text = stringResource(R.string.detail_transcript_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(16.dp),
                )
            }
        } else if (visible.isEmpty()) {
            Text(
                text = stringResource(R.string.detail_search_no_results),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(16.dp),
            )
        } else {
            val highlight = MaterialTheme.colorScheme.tertiaryContainer
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                itemsIndexed(visible) { position, item ->
                    val segment = item.value
                    partStarts
                        .filter { (start, _) -> item.index >= start && (position == 0 || visible[position - 1].index < start) }
                        .forEach { (_, number) ->
                            PartHeader(number = number + 1, title = state.parts[number].title, modifier = Modifier.padding(top = 10.dp))
                        }
                    val speaker = segment.speaker
                    val previous = segments.getOrNull(item.index - 1)?.speaker
                    val contiguous = position > 0 && visible[position - 1].index == item.index - 1
                    if (speaker != null && (item.index == 0 || previous != speaker || (searching && !contiguous))) {
                        SpeakerLabel(
                            index = speaker,
                            name = state.speakerNames[speaker]?.takeIf { it.isNotBlank() }
                                ?: stringResource(R.string.detail_speaker_default, speaker + 1),
                            onClick = { if (!state.isGroup) renamingSpeaker = speaker },
                            modifier = Modifier.padding(start = 16.dp, top = 10.dp),
                        )
                    }
                    val active = item.index == activeIndex
                    val rowColor by animateColorAsState(
                        if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                        label = "segmentBackground",
                    )
                    Box {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .combinedClickable(
                                onClick = { onSeek(segment.startMs) },
                                onLongClick = { if (!state.isGroup) if (speakerStats.isEmpty()) editing = segment else lineMenu = segment },
                            )
                            .background(rowColor)
                            .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "[" + formatTimestamp(segment.startMs, withHours) + "]",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontFamily = FontFamily.Monospace,
                                textDirection = TextDirection.Ltr,
                            ),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .widthIn(min = 58.dp)
                                .padding(top = 3.dp),
                        )
                        Text(
                            text = highlightMatches(segment.text.trim(), query.trim(), highlight),
                            style = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content),
                            modifier = Modifier.weight(1f),
                        )
                        if (!state.isGroup) {
                            IconButton(onClick = { editing = segment }) {
                                Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.detail_edit_segment))
                            }
                        }
                    }
                    DropdownMenu(expanded = lineMenu == segment, onDismissRequest = { lineMenu = null }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.detail_line_edit_text)) },
                            onClick = {
                                lineMenu = null
                                editing = segment
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.detail_line_change_speaker)) },
                            onClick = {
                                lineMenu = null
                                changingSpeaker = segment
                            },
                        )
                    }
                    }
                }
            }
        }
    }

    renamingSpeaker?.let { index ->
        RenameSpeakerDialog(
            initial = state.speakerNames[index].orEmpty(),
            suggestions = speakerNameSuggestions(
                savedNames = savedPersonNames,
                otherSpeakerNames = state.speakerNames.filterKeys { it != index }.values.toList(),
            ),
            onDismiss = { renamingSpeaker = null },
            onOpenAll = {
                renamingSpeaker = null
                showPanel = true
            },
            onSave = { name, saveVoice ->
                renamingSpeaker = null
                val other = speakerWithName(state.speakerNames, name, index)
                if (other == null) {
                    onRenameSpeaker(index, name, saveVoice)
                } else {
                    pendingMerge = PendingMerge(
                        index = index,
                        other = other,
                        otherName = state.speakerNames.getValue(other),
                        typedName = name,
                        saveVoice = saveVoice,
                    )
                }
            },
            onSavedVoiceMatch = { name -> onSavedVoiceMatch(index, name) },
        )
    }

    pendingMerge?.let { merge ->
        MergeSpeakersDialog(
            name = merge.otherName,
            otherIndex = merge.other,
            onMerge = {
                pendingMerge = null
                onMergeWithName(merge.index, merge.other, merge.otherName, merge.saveVoice)
            },
            onKeepSeparate = {
                pendingMerge = null
                onRenameSpeaker(merge.index, merge.typedName, merge.saveVoice)
            },
            onDismiss = { pendingMerge = null },
        )
    }

    if (showPanel && speakerStats.isNotEmpty()) {
        SpeakersPanel(
            stats = speakerStats,
            names = state.speakerNames,
            canPlay = state.audioAvailable,
            onRename = { index, name -> onRenameSpeaker(index, name, false) },
            onPlaySample = { onPlaySample(it.startMs, it.endMs) },
            onMerge = onMergeSpeakers,
            onDismiss = { showPanel = false },
        )
    }

    changingSpeaker?.let { segment ->
        ChangeSpeakerDialog(
            current = segment.speaker,
            speakers = speakerStats.map { it.index },
            names = state.speakerNames,
            onPick = {
                changingSpeaker = null
                if (it != segment.speaker) onChangeSpeaker(segment.startMs, it)
            },
            onDismiss = { changingSpeaker = null },
        )
    }

    editing?.let { segment ->
        EditSegmentDialog(
            initial = segment.text.trim(),
            onDismiss = { editing = null },
            onSave = { text ->
                editing = null
                onSaveSegment(segment.startMs, text)
            },
        )
    }
}

@Composable
private fun EditSegmentDialog(initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.detail_edit_title)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(stringResource(R.string.detail_edit_label)) },
                textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Content),
                minLines = 2,
                maxLines = 8,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(text) }, enabled = text.isNotBlank() && text.trim() != initial) {
                Text(stringResource(R.string.detail_save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.detail_cancel)) } },
    )
}

/** A rename that would give a speaker the name of another speaker of the talk; waits for the user's merge choice. */
private data class PendingMerge(
    val index: Int,
    val other: Int,
    val otherName: String,
    val typedName: String,
    val saveVoice: Boolean,
)
