package com.ishay.summery.ui.settings

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Compare
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Merge
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.RowScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ishay.summery.R
import com.ishay.summery.domain.EnrollState
import com.ishay.summery.domain.SpeakerPerson
import com.ishay.summery.domain.SpeakerPersonDetail
import com.ishay.summery.domain.VoiceSample
import com.ishay.summery.ui.app.Permissions
import com.ishay.summery.ui.common.NameSuggestion
import com.ishay.summery.ui.common.NameSuggestionField
import com.ishay.summery.ui.common.NameSuggestionSource
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToLong
import kotlinx.coroutines.delay

private const val DONE_CLOSE_DELAY_MS = 1_500L

/** Hop between the speaker embedding windows, in seconds. */
private const val EMBEDDING_HOP_SECONDS = 0.5

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PeopleSettingsScreen(onBack: () -> Unit) {
    val vm: PeopleViewModel = hiltViewModel()
    val people by vm.people.collectAsStateWithLifecycle()
    val ready by vm.embeddingReady.collectAsStateWithLifecycle()
    val enroll by vm.enrollState.collectAsStateWithLifecycle()
    val enrollMergedInto by vm.enrollMergedInto.collectAsStateWithLifecycle()
    val selection by vm.selection.collectAsStateWithLifecycle()
    val playingSample by vm.playingSample.collectAsStateWithLifecycle()
    val playerState by vm.playerState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val list = people.orEmpty()
    val selecting = selection.isNotEmpty()
    val loadDetails: suspend (List<Long>) -> List<SpeakerPersonDetail> = { vm.details(it) }

    var showNameDialog by rememberSaveable { mutableStateOf(false) }
    var enrollName by rememberSaveable { mutableStateOf<String?>(null) }
    var enrolling by rememberSaveable { mutableStateOf(false) }
    var micDenied by rememberSaveable { mutableStateOf(false) }
    var detailId by rememberSaveable { mutableStateOf<Long?>(null) }
    var renameId by rememberSaveable { mutableStateOf<Long?>(null) }
    var deleteId by rememberSaveable { mutableStateOf<Long?>(null) }
    var mergeId by rememberSaveable { mutableStateOf<Long?>(null) }
    var showDeleteSelected by rememberSaveable { mutableStateOf(false) }
    var showMergeSelected by rememberSaveable { mutableStateOf(false) }
    var mergeSurvivor by rememberSaveable { mutableStateOf<Long?>(null) }
    var mergeInto by rememberSaveable { mutableStateOf<Long?>(null) }
    var showCompare by rememberSaveable { mutableStateOf(false) }
    var compareAll by rememberSaveable { mutableStateOf(false) }
    var pendingMerge by remember { mutableStateOf<PendingMerge?>(null) }

    BackHandler(enabled = selecting) { vm.clearSelection() }

    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val name = enrollName
        micDenied = !granted
        if (granted && name != null) {
            enrolling = true
            vm.startEnroll(name)
        } else {
            enrollName = null
        }
    }

    fun beginRegistration(name: String) {
        enrollName = name
        if (Permissions.hasRecordAudio(context)) {
            micDenied = false
            enrolling = true
            vm.startEnroll(name)
        } else {
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun closeSheet() {
        when (vm.enrollState.value) {
            is EnrollState.Done, is EnrollState.Failed -> vm.resetEnroll()
            else -> vm.cancelEnroll()
        }
        enrolling = false
        enrollName = null
    }

    val title = if (selecting) {
        context.resources.getQuantityString(R.plurals.ppl_ui_selected, selection.size, selection.size)
    } else {
        stringResource(R.string.ppl_ui_title)
    }

    SettingsScaffold(
        title = title,
        onBack = { if (selecting) vm.clearSelection() else onBack() },
        actions = {
            if (selecting) {
                SelectionActions(
                    count = selection.size,
                    onSelectAll = { vm.selectAll(list.map { it.id }) },
                    onCompare = { compareAll = false; showCompare = true },
                    onMerge = { mergeSurvivor = null; showMergeSelected = true },
                    onDelete = { showDeleteSelected = true },
                    onClose = { vm.clearSelection() },
                )
            } else {
                OverflowActions(
                    canCompareAll = list.size >= 2,
                    onCompareAll = { compareAll = true; showCompare = true },
                )
            }
        },
    ) {
        if (people == null) {
            LoadingBox()
            return@SettingsScaffold
        }
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Button(
                    onClick = { showNameDialog = true },
                    enabled = ready,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Icon(Icons.Filled.Mic, contentDescription = null)
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text(stringResource(R.string.ppl_ui_register))
                }
            }
            if (!ready) {
                item { HelperText(stringResource(R.string.ppl_ui_need_model)) }
            }
            if (micDenied) {
                item { HelperText(stringResource(R.string.ppl_ui_mic_needed)) }
            }
            if (list.isEmpty()) {
                item {
                    HelperText(stringResource(R.string.ppl_ui_empty), Modifier.padding(top = 24.dp))
                }
            } else {
                items(list, key = { it.id }) { person ->
                    PersonRow(
                        person = person,
                        selecting = selecting,
                        selected = person.id in selection,
                        onTap = { if (selecting) vm.toggleSelected(person.id) else detailId = person.id },
                        onLongPress = { vm.toggleSelected(person.id) },
                    )
                }
            }
        }
    }

    if (showNameDialog) {
        NameDialog(
            title = stringResource(R.string.ppl_ui_name_title),
            initial = "",
            confirmLabel = stringResource(R.string.ppl_ui_continue),
            suggestions = list.map { NameSuggestion(it.name, NameSuggestionSource.SAVED_VOICE) },
            onConfirm = { name ->
                showNameDialog = false
                beginRegistration(name.trim())
            },
            onDismiss = { showNameDialog = false },
        )
    }

    val detailPerson = detailId?.let { id -> list.firstOrNull { it.id == id } }
    if (detailPerson != null) {
        PersonDetailSheet(
            person = detailPerson,
            people = list,
            loadDetails = loadDetails,
            onDismiss = { detailId = null },
            onRename = { detailId = null; renameId = detailPerson.id },
            onMerge = { detailId = null; mergeId = detailPerson.id },
            onDelete = { detailId = null; deleteId = detailPerson.id },
            playingSample = playingSample.takeIf { playerState.isPlaying },
            onToggleSample = vm::toggleSample,
            onRemoveSample = vm::removeVoice,
            onStopSample = vm::stopSample,
        )
    }

    renameId?.let { id ->
        val person = findPerson(vm, id)
        if (person != null) {
            NameDialog(
                title = stringResource(R.string.ppl_ui_rename),
                initial = person.name,
                confirmLabel = stringResource(R.string.ppl_ui_save),
                suggestions = list.filter { it.id != id }.map { NameSuggestion(it.name, NameSuggestionSource.SAVED_VOICE) },
                onConfirm = { name ->
                    renameId = null
                    val other = findPersonNamed(vm, name, exceptId = id)
                    if (other == null) vm.rename(id, name) else pendingMerge = PendingMerge(from = person, into = other)
                },
                onDismiss = { renameId = null },
            )
        } else {
            renameId = null
        }
    }

    pendingMerge?.let { merge ->
        AlertDialog(
            onDismissRequest = { pendingMerge = null },
            title = { Text(stringResource(R.string.ppl_ui_rename_merge_title)) },
            text = { Text(stringResource(R.string.ppl_ui_rename_merge_body, merge.into.name, merge.from.name)) },
            confirmButton = {
                TextButton(onClick = { pendingMerge = null; vm.merge(merge.from.id, merge.into.id) }) {
                    Text(stringResource(R.string.ppl_ui_rename_merge_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingMerge = null }) { Text(stringResource(R.string.ppl_ui_cancel)) }
            },
        )
    }

    deleteId?.let { id ->
        AlertDialog(
            onDismissRequest = { deleteId = null },
            title = { Text(stringResource(R.string.ppl_ui_delete_title)) },
            text = { Text(stringResource(R.string.ppl_ui_delete_body)) },
            confirmButton = {
                TextButton(onClick = { deleteId = null; vm.delete(id) }) {
                    Text(stringResource(R.string.ppl_ui_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteId = null }) { Text(stringResource(R.string.ppl_ui_cancel)) }
            },
        )
    }

    mergeId?.let { id ->
        val source = findPerson(vm, id)
        if (source != null) {
            MergeDialog(
                body = stringResource(R.string.ppl_ui_merge_body, source.name),
                candidates = list.filter { it.id != source.id },
                onPick = { target ->
                    mergeId = null
                    vm.merge(source.id, target.id)
                },
                onDismiss = { mergeId = null },
            )
        } else {
            mergeId = null
        }
    }

    if (showDeleteSelected) {
        AlertDialog(
            onDismissRequest = { showDeleteSelected = false },
            title = { Text(stringResource(R.string.ppl_ui_delete_selected_title)) },
            text = { Text(stringResource(R.string.ppl_ui_delete_selected_body)) },
            confirmButton = {
                TextButton(onClick = { showDeleteSelected = false; vm.deleteSelected() }) {
                    Text(stringResource(R.string.ppl_ui_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteSelected = false }) { Text(stringResource(R.string.ppl_ui_cancel)) }
            },
        )
    }

    val picked = list.filter { it.id in selection }.sortedByDescending { it.seconds }
    if (showMergeSelected && picked.size >= 2) {
        val chosen = mergeSurvivor?.takeIf { id -> picked.any { it.id == id } } ?: picked.first().id
        AlertDialog(
            onDismissRequest = { showMergeSelected = false },
            title = { Text(stringResource(R.string.ppl_ui_merge_selected_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(stringResource(R.string.ppl_ui_merge_selected_body), style = MaterialTheme.typography.bodyMedium)
                    picked.forEach { p ->
                        ListItem(
                            headlineContent = { Text(p.name) },
                            leadingContent = { RadioButton(selected = p.id == chosen, onClick = null) },
                            modifier = Modifier.selectable(
                                selected = p.id == chosen,
                                role = Role.RadioButton,
                                onClick = { mergeSurvivor = p.id },
                            ),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showMergeSelected = false; mergeInto = chosen }) {
                    Text(stringResource(R.string.ppl_ui_merge_action))
                }
            },
            dismissButton = {
                TextButton(onClick = { showMergeSelected = false }) { Text(stringResource(R.string.ppl_ui_cancel)) }
            },
        )
    }

    mergeInto?.let { into ->
        val target = list.firstOrNull { it.id == into }
        if (target != null) {
            AlertDialog(
                onDismissRequest = { mergeInto = null },
                title = { Text(stringResource(R.string.ppl_ui_merge_confirm_title, target.name)) },
                text = { Text(stringResource(R.string.ppl_ui_merge_confirm_body)) },
                confirmButton = {
                    TextButton(onClick = { mergeInto = null; vm.mergeSelected(into) }) {
                        Text(stringResource(R.string.ppl_ui_merge_action))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { mergeInto = null }) { Text(stringResource(R.string.ppl_ui_cancel)) }
                },
            )
        }
    }

    if (showCompare) {
        val ids = (if (compareAll) list else picked).sortedByDescending { it.seconds }.map { it.id }
        PeopleCompareDialog(
            personIds = ids,
            loadDetails = loadDetails,
            onDismiss = { showCompare = false; compareAll = false },
        )
    }

    if (enrolling) {
        EnrollSheet(
            name = enrollName.orEmpty(),
            state = enroll,
            mergedInto = enrollMergedInto,
            onDismiss = ::closeSheet,
            onRetry = { enrollName?.let(::beginRegistration) },
        )
    }
}

/** Live person from the list, or null when it was deleted meanwhile. */
private fun findPerson(vm: PeopleViewModel, id: Long): SpeakerPerson? = vm.people.value?.firstOrNull { it.id == id }

/** Saved person with this name (case-insensitive) other than [exceptId], or null: a rename to it merges the two. */
private fun findPersonNamed(vm: PeopleViewModel, name: String, exceptId: Long): SpeakerPerson? =
    vm.people.value?.firstOrNull { it.id != exceptId && it.name.equals(name.trim(), ignoreCase = true) }

/** A rename that would duplicate another saved person: [from] is merged into [into] after the user confirms. */
private class PendingMerge(val from: SpeakerPerson, val into: SpeakerPerson)

internal fun minutesText(seconds: Double): String = String.format(Locale.getDefault(), "%.1f", seconds / 60.0)

/** Embeddings are computed on 2 s windows every 0.5 s, so one embedding is about 0.5 s of new speech. */
private fun embeddingCount(seconds: Double): Long = (seconds / EMBEDDING_HOP_SECONDS).roundToLong()

private fun countText(count: Long): String = String.format(Locale.getDefault(), "%,d", count)

@Composable
private fun SelectionActions(
    count: Int,
    onSelectAll: () -> Unit,
    onCompare: () -> Unit,
    onMerge: () -> Unit,
    onDelete: () -> Unit,
    onClose: () -> Unit,
) {
    IconButton(onClick = onSelectAll) {
        Icon(Icons.Filled.SelectAll, contentDescription = stringResource(R.string.ppl_ui_select_all))
    }
    if (count >= 2) {
        IconButton(onClick = onCompare) {
            Icon(Icons.Filled.Compare, contentDescription = stringResource(R.string.ppl_ui_compare))
        }
        IconButton(onClick = onMerge) {
            Icon(Icons.Filled.Merge, contentDescription = stringResource(R.string.ppl_ui_merge_action))
        }
    }
    IconButton(onClick = onDelete) {
        Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.ppl_ui_delete))
    }
    IconButton(onClick = onClose) {
        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.ppl_ui_close))
    }
}

@Composable
private fun OverflowActions(canCompareAll: Boolean, onCompareAll: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.ppl_ui_more))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.ppl_ui_compare_all)) },
                enabled = canCompareAll,
                onClick = { open = false; onCompareAll() },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PersonRow(
    person: SpeakerPerson,
    selecting: Boolean,
    selected: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
) {
    val context = LocalContext.current
    val voices = context.resources.getQuantityString(R.plurals.ppl_ui_voices, person.voices, person.voices)
    val embeddings = stringResource(R.string.ppl_ui_embeddings, countText(embeddingCount(person.seconds)))
    val recordings = context.resources.getQuantityString(R.plurals.ppl_ui_recordings, person.recordings, person.recordings)

    ListItem(
        modifier = Modifier.combinedClickable(onClick = onTap, onLongClick = onLongPress),
        headlineContent = { Text(person.name) },
        supportingContent = {
            Text(stringResource(R.string.ppl_ui_stats, voices, embeddings, minutesText(person.seconds), recordings))
        },
        leadingContent = {
            if (selecting) {
                Checkbox(checked = selected, onCheckedChange = null)
            } else {
                Icon(Icons.Filled.Person, contentDescription = null)
            }
        },
        colors = if (selected) {
            ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
        } else {
            ListItemDefaults.colors()
        },
    )
    HorizontalDivider()
}

/** Bottom sheet with one person's voices, recordings, and how close they are to the others. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PersonDetailSheet(
    person: SpeakerPerson,
    people: List<SpeakerPerson>,
    loadDetails: suspend (List<Long>) -> List<SpeakerPersonDetail>,
    onDismiss: () -> Unit,
    onRename: () -> Unit,
    onMerge: () -> Unit,
    onDelete: () -> Unit,
    playingSample: Long?,
    onToggleSample: (VoiceSample) -> Unit,
    onRemoveSample: (Long, Boolean) -> Unit,
    onStopSample: () -> Unit,
) {
    val loaded by produceState<List<SpeakerPersonDetail>?>(null, people) {
        value = loadDetails(people.map { it.id })
    }
    DisposableEffect(Unit) { onDispose(onStopSample) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(person.name, style = MaterialTheme.typography.titleLarge)
            val all = loaded
            val index = all?.indexOfFirst { it.person.id == person.id } ?: -1
            if (all == null) {
                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else if (index >= 0) {
                DetailBody(all, index, onMerge, playingSample, onToggleSample, onRemoveSample)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onRename) { Text(stringResource(R.string.ppl_ui_rename)) }
                TextButton(onClick = onMerge) { Text(stringResource(R.string.ppl_ui_merge)) }
                TextButton(onClick = onDelete) { Text(stringResource(R.string.ppl_ui_delete)) }
            }
        }
    }
}

@Composable
private fun DetailBody(
    all: List<SpeakerPersonDetail>,
    index: Int,
    onMerge: () -> Unit,
    playingSample: Long?,
    onToggleSample: (VoiceSample) -> Unit,
    onRemoveSample: (Long, Boolean) -> Unit,
) {
    val context = LocalContext.current
    val self = all[index]
    val matrix = remember(all) { VoiceMap.matrix(all.map { it.voices }) }
    val closest = all.indices.filter { it != index }.maxByOrNull { matrix[index][it] }

    Text(
        context.resources.getQuantityString(R.plurals.ppl_ui_voices, self.voices.size, self.voices.size),
        style = MaterialTheme.typography.titleSmall,
    )
    VoiceSamples(all, index, playingSample, onToggleSample, onRemoveSample)
    Text(
        stringResource(R.string.ppl_ui_detail_total, countText(embeddingCount(self.person.seconds)), minutesText(self.person.seconds)),
        style = MaterialTheme.typography.bodyMedium,
    )
    Text(
        stringResource(R.string.ppl_ui_profile_info),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    Text(stringResource(R.string.ppl_ui_consistency), style = MaterialTheme.typography.titleSmall)
    val consistency = VoiceMap.consistency(self.voices)
    if (consistency == null) {
        Text(stringResource(R.string.ppl_ui_consistency_none), style = MaterialTheme.typography.bodySmall)
    } else {
        Text(percentText(consistency), style = MaterialTheme.typography.bodyMedium)
        Text(
            stringResource(R.string.ppl_ui_consistency_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    if (closest != null) {
        val sim = matrix[index][closest]
        val risk = VoiceMap.risk(sim)
        Text(stringResource(R.string.ppl_ui_closest), style = MaterialTheme.typography.titleSmall)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(all[closest].person.name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text(percentText(sim), style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.width(8.dp))
            RiskChip(risk)
        }
        if (risk == SimilarityRisk.HIGH) {
            Text(
                stringResource(R.string.ppl_ui_very_similar),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            Button(onClick = onMerge) { Text(stringResource(R.string.ppl_ui_merge_action)) }
        }
    }

    Text(stringResource(R.string.ppl_ui_detail_recordings), style = MaterialTheme.typography.titleSmall)
    if (self.recordings.isEmpty()) {
        Text(stringResource(R.string.ppl_ui_detail_no_recordings), style = MaterialTheme.typography.bodySmall)
    }
    val dateFormat = DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.getDefault())
    self.recordings.forEach { recording ->
        Column {
            Text(recording.title, style = MaterialTheme.typography.bodyMedium)
            Text(
                "${dateFormat.format(Date(recording.createdAt))} · " +
                    stringResource(R.string.ppl_ui_detail_minutes, minutesText(recording.seconds)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        HorizontalDivider()
    }
}

@Composable
private fun NameDialog(
    title: String,
    initial: String,
    confirmLabel: String,
    suggestions: List<NameSuggestion>,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            NameSuggestionField(
                value = text,
                onValueChange = { text = it },
                suggestions = suggestions,
                label = stringResource(R.string.ppl_ui_name_label),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(enabled = text.isNotBlank(), onClick = { onConfirm(text.trim()) }) { Text(confirmLabel) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.ppl_ui_cancel)) }
        },
    )
}

@Composable
private fun MergeDialog(
    body: String,
    candidates: List<SpeakerPerson>,
    onPick: (SpeakerPerson) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ppl_ui_merge_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(body, style = MaterialTheme.typography.bodyMedium)
                if (candidates.isEmpty()) {
                    HelperText(stringResource(R.string.ppl_ui_merge_none))
                }
                candidates.forEach { candidate ->
                    ListItem(
                        headlineContent = { Text(candidate.name) },
                        leadingContent = { Icon(Icons.Filled.Person, contentDescription = null) },
                        modifier = Modifier.clickable { onPick(candidate) },
                    )
                    HorizontalDivider()
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.ppl_ui_cancel)) }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EnrollSheet(
    name: String,
    mergedInto: String?,
    state: EnrollState,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
) {
    if (state is EnrollState.Done) {
        LaunchedEffect(state) {
            delay(DONE_CLOSE_DELAY_MS)
            onDismiss()
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.ppl_ui_record_title, name),
                style = MaterialTheme.typography.titleMedium,
            )
            when (state) {
                is EnrollState.Recording -> {
                    Text(stringResource(R.string.ppl_ui_read_prompt), style = MaterialTheme.typography.bodyLarge)
                    LinearProgressIndicator(
                        progress = { (state.speechSeconds / state.targetSeconds.coerceAtLeast(1)).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        stringResource(R.string.ppl_ui_record_progress, state.speechSeconds.toInt(), state.targetSeconds),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = onDismiss) { Text(stringResource(R.string.ppl_ui_cancel)) }
                    }
                }
                EnrollState.Idle -> {
                    Text(stringResource(R.string.ppl_ui_read_prompt), style = MaterialTheme.typography.bodyLarge)
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = onDismiss) { Text(stringResource(R.string.ppl_ui_cancel)) }
                    }
                }
                EnrollState.Processing -> {
                    Text(stringResource(R.string.ppl_ui_processing), style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                is EnrollState.Done -> {
                    Text(
                        if (mergedInto != null) stringResource(R.string.ppl_ui_done_merged, mergedInto) else stringResource(R.string.ppl_ui_done),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = onDismiss) { Text(stringResource(R.string.ppl_ui_close)) }
                    }
                }
                is EnrollState.Failed -> {
                    Text(
                        stringResource(R.string.ppl_ui_failed),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Text(state.message, style = MaterialTheme.typography.bodyMedium)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = onDismiss) { Text(stringResource(R.string.ppl_ui_close)) }
                        Spacer(Modifier.width(8.dp))
                        Button(onClick = onRetry) { Text(stringResource(R.string.ppl_ui_retry)) }
                    }
                }
            }
        }
    }
}
