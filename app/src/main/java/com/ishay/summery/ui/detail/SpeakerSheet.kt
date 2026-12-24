package com.ishay.summery.ui.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ishay.summery.R
import com.ishay.summery.domain.SpeakerGalleryState
import com.ishay.summery.ui.common.NameSuggestion
import com.ishay.summery.ui.common.NameSuggestionField
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Below this similarity a voice does not look like the saved person it would merge into. */
private const val LOW_SIMILARITY = 0.30f

/** A save that would merge into a saved person the voice does not resemble; waits for the user to confirm. */
private class LowSimilarity(val name: String, val savedName: String, val percent: Int)

/** How a speaker's name relates to the saved-people gallery. */
enum class SpeakerStatus { UNNAMED, SAVED, RECOGNISED, LOCAL }

/**
 * [name] is the speaker's name in this recording; [gallery] is its stored link (null when not linked).
 * SAVED: the linked person holds a sample of this speaker. RECOGNISED: linked to a saved person of that name, from elsewhere.
 * LOCAL: named here only.
 */
fun speakerStatus(name: String?, gallery: SpeakerGalleryState?): SpeakerStatus {
    if (name.isNullOrBlank()) return SpeakerStatus.UNNAMED
    val g = gallery ?: return SpeakerStatus.LOCAL
    if (g.personId == null || !g.personName.equals(name.trim(), ignoreCase = true)) return SpeakerStatus.LOCAL
    return if (g.savedHere) SpeakerStatus.SAVED else SpeakerStatus.RECOGNISED
}

private fun statusColor(status: SpeakerStatus): Color = when (status) {
    SpeakerStatus.UNNAMED -> Color(0xFF9E9E9E)
    SpeakerStatus.SAVED -> Color(0xFF2E7D32)
    SpeakerStatus.RECOGNISED -> Color(0xFF1565C0)
    SpeakerStatus.LOCAL -> Color(0xFFEF8F00)
}

@Composable
fun speakerStatusLabel(status: SpeakerStatus): String = stringResource(
    when (status) {
        SpeakerStatus.UNNAMED -> R.string.detail_speaker_status_unnamed
        SpeakerStatus.SAVED -> R.string.detail_speaker_status_saved
        SpeakerStatus.RECOGNISED -> R.string.detail_speaker_status_recognised
        SpeakerStatus.LOCAL -> R.string.detail_speaker_status_local
    },
)

/**
 * Icon marking a speaker's gallery status: check = saved from this recording, refresh = recognised from the gallery,
 * small dot = named here only, "?" = not named. Accessibility reads the status label.
 */
@Composable
fun SpeakerStatusDot(status: SpeakerStatus, modifier: Modifier = Modifier) {
    val label = speakerStatusLabel(status)
    val color = statusColor(status)
    val sized = modifier.size(14.dp).semantics { contentDescription = label }
    when (status) {
        SpeakerStatus.SAVED -> Icon(Icons.Filled.Check, contentDescription = null, modifier = sized, tint = color)
        SpeakerStatus.RECOGNISED -> Icon(Icons.Filled.Refresh, contentDescription = null, modifier = sized, tint = color)
        SpeakerStatus.LOCAL -> Box(sized, contentAlignment = Alignment.Center) {
            Box(Modifier.size(6.dp).background(color, CircleShape))
        }
        SpeakerStatus.UNNAMED -> Box(sized, contentAlignment = Alignment.Center) {
            Text("?", style = MaterialTheme.typography.labelSmall, color = color, fontWeight = FontWeight.Bold)
        }
    }
}

/**
 * "Who is this?" sheet. Naming a speaker saves its voice to the saved people; the voice can also be used for this
 * recording only, or removed from the saved people.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpeakerSheet(
    speaker: Int,
    currentName: String?,
    gallery: SpeakerGalleryState?,
    stats: SpeakerStat?,
    canPlay: Boolean,
    suggestions: List<NameSuggestion>,
    onSavedVoiceMatch: suspend (String) -> SavedVoiceMatch?,
    onAssign: (name: String) -> Unit,
    onNameHereOnly: (name: String) -> Unit,
    onPlaySample: () -> Unit,
    onStopSample: () -> Unit,
    samplePlaying: Boolean,
    onRemoveRecordingVoice: () -> Unit,
    onDeletePerson: (personId: Long) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember(speaker) { mutableStateOf(currentName.orEmpty()) }
    val trimmed = text.trim()
    val status = speakerStatus(currentName, gallery)
    val scope = rememberCoroutineScope()
    var match by remember { mutableStateOf<SavedVoiceMatch?>(null) }
    var lowSimilarity by remember { mutableStateOf<LowSimilarity?>(null) }
    var confirmRemove by remember { mutableStateOf(false) }
    LaunchedEffect(trimmed) {
        match = null
        if (trimmed.isNotEmpty()) {
            delay(300)
            match = onSavedVoiceMatch(trimmed)
        }
    }

    /** Saves [name] with its voice, asking first when the voice looks unlike the saved person it would merge into. */
    fun requestAssign(name: String) {
        scope.launch {
            val found = onSavedVoiceMatch(name)
            val similarity = found?.similarity
            if (found != null && similarity != null && similarity < LOW_SIMILARITY) {
                lowSimilarity = LowSimilarity(name, found.name, (similarity * 100).roundToInt())
            } else {
                onAssign(name)
            }
        }
    }

    val resetting = trimmed.isEmpty() && !currentName.isNullOrBlank()
    val primaryEnabled = resetting ||
        (trimmed.isNotEmpty() && !(status == SpeakerStatus.SAVED && trimmed == currentName?.trim()))
    val primaryLabel = when {
        resetting -> R.string.detail_speaker_reset_name
        status == SpeakerStatus.RECOGNISED -> R.string.detail_speaker_confirm_add
        else -> R.string.detail_speaker_save_name
    }
    val personId = gallery?.personId

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.detail_speaker_who_is_this), style = MaterialTheme.typography.titleLarge)
            val displayName = currentName?.takeIf { it.isNotBlank() }
                ?: stringResource(R.string.detail_speaker_default, speaker + 1)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SpeakerAvatar(speaker, displayName)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(displayName, style = MaterialTheme.typography.titleMedium)
                    if (stats != null) {
                        Text(
                            stringResource(
                                R.string.detail_speaker_stats,
                                formatTimestamp(stats.talkMs),
                                (stats.share * 100).roundToInt(),
                                stats.lines,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                OutlinedButton(
                    onClick = if (samplePlaying) onStopSample else onPlaySample,
                    enabled = canPlay && stats != null,
                ) {
                    Text(stringResource(if (samplePlaying) R.string.detail_speaker_stop_sample else R.string.detail_speaker_play_sample))
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SpeakerStatusDot(status)
                Text(speakerStatusLabel(status), style = MaterialTheme.typography.bodyMedium)
            }
            NameSuggestionField(
                value = text,
                onValueChange = { text = it },
                suggestions = suggestions,
                label = stringResource(R.string.detail_speaker_rename_label),
                modifier = Modifier.fillMaxWidth(),
                onSuggestionPicked = { requestAssign(it.name) },
            )
            Text(stringResource(R.string.detail_speaker_gallery_note), style = MaterialTheme.typography.bodySmall)
            match?.takeUnless { status == SpeakerStatus.SAVED && it.name.equals(currentName?.trim(), ignoreCase = true) }?.let {
                Text(stringResource(R.string.detail_speaker_merge_notice, it.name), style = MaterialTheme.typography.bodySmall)
            }
            Button(
                onClick = { if (resetting) onNameHereOnly("") else requestAssign(trimmed) },
                enabled = primaryEnabled,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(primaryLabel))
            }
            if (trimmed.isNotEmpty()) {
                TextButton(onClick = { onNameHereOnly(trimmed) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.detail_speaker_name_here_only))
                }
            }
            if (personId != null && (status == SpeakerStatus.SAVED || status == SpeakerStatus.RECOGNISED)) {
                OutlinedButton(onClick = { confirmRemove = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.detail_speaker_remove_voice))
                }
            }
        }
    }

    lowSimilarity?.let { low ->
        AlertDialog(
            onDismissRequest = { lowSimilarity = null },
            text = { Text(stringResource(R.string.detail_speaker_merge_warning, low.savedName, low.percent)) },
            confirmButton = {
                TextButton(onClick = {
                    lowSimilarity = null
                    onAssign(low.name)
                }) { Text(stringResource(R.string.detail_speaker_merge_anyway)) }
            },
            dismissButton = {
                TextButton(onClick = { lowSimilarity = null }) { Text(stringResource(R.string.detail_cancel)) }
            },
        )
    }

    if (confirmRemove && personId != null) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text(stringResource(R.string.detail_speaker_remove_voice)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (status == SpeakerStatus.SAVED) {
                        Text(stringResource(R.string.detail_speaker_remove_recording_voice_note))
                    }
                    Text(stringResource(R.string.detail_speaker_delete_person_note))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmRemove = false
                        onDeletePerson(personId)
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    Text(stringResource(R.string.detail_speaker_delete_person, gallery?.personName.orEmpty()))
                }
            },
            dismissButton = {
                Row {
                    if (status == SpeakerStatus.SAVED) {
                        TextButton(onClick = {
                            confirmRemove = false
                            onRemoveRecordingVoice()
                        }) { Text(stringResource(R.string.detail_speaker_remove_recording_voice)) }
                    }
                    TextButton(onClick = { confirmRemove = false }) { Text(stringResource(R.string.detail_cancel)) }
                }
            },
        )
    }
}
