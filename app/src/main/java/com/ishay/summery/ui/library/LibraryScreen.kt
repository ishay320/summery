package com.ishay.summery.ui.library

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Feedback
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ishay.summery.R
import com.ishay.summery.domain.AppUpdate
import com.ishay.summery.domain.RecorderState
import com.ishay.summery.domain.Recording
import com.ishay.summery.domain.RecordingSource
import com.ishay.summery.ui.app.Permissions
import com.ishay.summery.ui.app.UpdateDialog
import com.ishay.summery.ui.app.UpdateUiState
import com.ishay.summery.ui.app.UpdateViewModel
import com.ishay.summery.ui.common.TagChip
import com.ishay.summery.ui.feedback.FeedbackDialog
import com.ishay.summery.ui.library.components.InfoBanner
import com.ishay.summery.ui.library.components.LibraryIcons
import com.ishay.summery.ui.library.components.RecorderBar
import com.ishay.summery.ui.library.components.RecordingActions
import com.ishay.summery.ui.library.components.RecordingListItem
import com.ishay.summery.ui.library.components.DayHeader
import com.ishay.summery.ui.library.components.LibraryView
import com.ishay.summery.ui.library.components.PersonHeader
import com.ishay.summery.ui.library.components.SectionHeader
import com.ishay.summery.ui.library.components.dayKeyOf
import com.ishay.summery.domain.DigestKind
import com.ishay.summery.domain.digestDayKey
import com.ishay.summery.ui.digest.DigestConfirmSheet
import com.ishay.summery.ui.library.components.DigestButton
import com.ishay.summery.ui.library.components.DigestButtonState
import com.ishay.summery.ui.library.components.digestButtonStateOf
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    onOpenRecording: (Long) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDigest: (DigestKind, String) -> Unit,
    viewModel: LibraryViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    val recordings by viewModel.recordingList.collectAsStateWithLifecycle()
    val query by viewModel.query.collectAsStateWithLifecycle()
    val recorderState by viewModel.recorderState.collectAsStateWithLifecycle()
    val liveState by viewModel.liveState.collectAsStateWithLifecycle()
    val importing by viewModel.importing.collectAsStateWithLifecycle()
    val needsModel by viewModel.needsModel.collectAsStateWithLifecycle()
    val speakersEnabled by viewModel.speakersEnabled.collectAsStateWithLifecycle()
    val speakerProgress by viewModel.speakerProgress.collectAsStateWithLifecycle()
    val needsLlm by viewModel.needsLlm.collectAsStateWithLifecycle()
    val presets by viewModel.presets.collectAsStateWithLifecycle()
    val defaultPresetId by viewModel.defaultPresetId.collectAsStateWithLifecycle()
    val selectedPresetId by viewModel.selectedPresetId.collectAsStateWithLifecycle()
    val updateViewModel: UpdateViewModel = hiltViewModel()
    val updateState by updateViewModel.state.collectAsStateWithLifecycle()
    val updateSaved by updateViewModel.saved.collectAsStateWithLifecycle()
    val tags by viewModel.tags.collectAsStateWithLifecycle()
    val tagAssignments by viewModel.tagAssignments.collectAsStateWithLifecycle()
    val tagFilter by viewModel.tagFilter.collectAsStateWithLifecycle()
    val organized by viewModel.organizedLibrary.collectAsStateWithLifecycle()
    val watchedTagIds by viewModel.watchedTagIds.collectAsStateWithLifecycle()
    var view by rememberSaveable { mutableStateOf(LibraryView.DATE) }
    val expandedPeople = rememberSaveable(
        saver = listSaver<SnapshotStateList<String>, String>(save = { it.toList() }, restore = { it.toMutableStateList() }),
    ) { mutableStateListOf<String>() }
    val partCounts by viewModel.partCounts.collectAsStateWithLifecycle()
    val mergeReady by viewModel.mergeReady.collectAsStateWithLifecycle()
    val digests by viewModel.digests.collectAsStateWithLifecycle()

    val selection by viewModel.selection.collectAsStateWithLifecycle()
    val selecting = selection.isNotEmpty()

    var searching by rememberSaveable { mutableStateOf(false) }
    var batchConfirm by remember { mutableStateOf<BatchConfirm?>(null) }
    var pendingDelete by remember { mutableStateOf<Recording?>(null) }
    var renaming by remember { mutableStateOf<Recording?>(null) }
    var showFeedback by rememberSaveable { mutableStateOf(false) }
    var showUpdateDialog by rememberSaveable { mutableStateOf(false) }
    var merging by remember { mutableStateOf<List<Recording>?>(null) }
    var summarizing by remember { mutableStateOf<Pair<DigestKind, String>?>(null) }
    val onDigestClick: (DigestKind, String) -> Unit = { kind, key ->
        if (digestButtonStateOf(digests[kind to key]) == DigestButtonState.SUMMARIZE) {
            summarizing = kind to key
        } else {
            onOpenDigest(kind, key)
        }
    }
    val digestSlot: (DigestKind, String) -> @Composable () -> Unit = { kind, key ->
        val state = digestButtonStateOf(digests[kind to key])
        val slot: @Composable () -> Unit = { DigestButton(state = state, onClick = { onDigestClick(kind, key) }) }
        slot
    }

    BackHandler(enabled = selecting) { viewModel.clearSelection() }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.recheckCredentials() }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            val unknown = context.getString(R.string.lib_unknown_error)
            val message: String? = when (event) {
                is LibraryEvent.ImportSucceeded -> context.getString(R.string.lib_import_done, event.count)
                is LibraryEvent.ImportFailed -> context.getString(R.string.lib_import_failed, event.message ?: unknown)
                is LibraryEvent.StartFailed -> context.getString(R.string.lib_start_failed, event.message ?: unknown)
                is LibraryEvent.BatchSummarize -> joinParts(
                    context.getString(R.string.lib_batch_summarize_started, event.started),
                    event.skippedNoTranscript.takeIf { it > 0 }
                        ?.let { context.getString(R.string.lib_batch_skipped_no_transcript, it) },
                    event.skippedBusy.takeIf { it > 0 }
                        ?.let { context.getString(R.string.lib_batch_skipped_busy, it) },
                )
                is LibraryEvent.BatchTranscribe -> joinParts(
                    context.getString(R.string.lib_batch_transcribe_started, event.started),
                    event.skippedBusy.takeIf { it > 0 }
                        ?.let { context.getString(R.string.lib_batch_skipped_busy, it) },
                )
                is LibraryEvent.BatchCancelled -> context.getString(R.string.lib_batch_cancelled, event.count)
                is LibraryEvent.BatchDeleted -> context.getString(R.string.lib_batch_deleted, event.count)
                is LibraryEvent.BatchRetag -> {
                    val parts = listOf(
                        event.done.takeIf { it > 0 }?.let { context.getString(R.string.batchtag_done, it) },
                        event.failed.takeIf { it > 0 }?.let { context.getString(R.string.batchtag_failed, it) },
                        event.skipped.takeIf { it > 0 }?.let { context.getString(R.string.batchtag_skipped, it) },
                    )
                    if (parts.all { it == null }) context.getString(R.string.batchtag_nothing)
                    else joinParts(*parts.toTypedArray())
                }
                is LibraryEvent.ShareNothing -> context.getString(R.string.lib_batch_share_nothing)
                is LibraryEvent.ShareFailed -> context.getString(R.string.lib_batch_share_failed, event.message ?: unknown)
                is LibraryEvent.MergeFailed -> context.getString(R.string.merge_failed, event.message ?: unknown)
                is LibraryEvent.ShareReady -> {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/markdown"
                        putExtra(Intent.EXTRA_STREAM, event.uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    try {
                        context.startActivity(
                            Intent.createChooser(send, context.getString(R.string.lib_batch_share_chooser))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                        event.skippedNoSummary.takeIf { it > 0 }
                            ?.let { context.getString(R.string.lib_batch_skipped_no_summary, it) }
                    } catch (e: ActivityNotFoundException) {
                        unknown
                    }
                }
            }
            if (message != null) snackbar.showSnackbar(message)
        }
    }

    LaunchedEffect(recorderState) {
        val state = recorderState
        if (state is RecorderState.Error) {
            snackbar.showSnackbar(context.getString(R.string.lib_recording_error, state.message))
        }
    }

    LaunchedEffect(updateSaved) {
        val name = updateSaved ?: return@LaunchedEffect
        showUpdateDialog = false
        updateViewModel.dismissSaved()
        snackbar.showSnackbar(context.getString(R.string.upd_saved, name))
    }

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            viewModel.startRecording()
        } else {
            scope.launch {
                val result = snackbar.showSnackbar(
                    message = context.getString(R.string.lib_mic_denied),
                    actionLabel = context.getString(R.string.lib_open_app_settings),
                )
                if (result == SnackbarResult.ActionPerformed) {
                    try {
                        context.startActivity(Permissions.appDetailsIntent(context))
                    } catch (e: ActivityNotFoundException) {
                        snackbar.showSnackbar(context.getString(R.string.lib_unknown_error))
                    }
                }
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        viewModel.importUris(uris)
    }

    val onRecord = {
        // Just-in-time: the permission must be granted before RecorderController.start().
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            viewModel.startRecording()
        } else {
            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val actions = remember(viewModel, onOpenRecording) {
        RecordingActions(
            onOpen = { onOpenRecording(it.id) },
            onRename = { renaming = it },
            onRetranscribe = { viewModel.retranscribe(it.id) },
            onSummarize = { viewModel.summarize(it) },
            onCancel = { viewModel.cancel(it.id) },
            onDelete = { pendingDelete = it },
            onToggleSelect = { viewModel.toggleSelected(it.id) },
        )
    }

    Scaffold(
        topBar = {
            if (selecting) {
                SelectionTopBar(
                    count = selection.size,
                    onClose = viewModel::clearSelection,
                    onSelectAll = { viewModel.selectAll(recordings.orEmpty().map { it.id }) },
                    onSummarize = viewModel::summarizeSelected,
                    onMerge = { merging = viewModel.selectedForMerge() },
                    mergeEnabled = mergeReady,
                    onRetag = viewModel::retagSelected,
                    onShare = viewModel::shareSelected,
                    onTranscribe = { batchConfirm = BatchConfirm.TRANSCRIBE },
                    onCancel = viewModel::cancelSelected,
                    onDelete = { batchConfirm = BatchConfirm.DELETE },
                )
            } else LibraryTopBar(
                searching = searching,
                query = query,
                onQueryChange = viewModel::setQuery,
                onStartSearch = { searching = true },
                onStopSearch = {
                    searching = false
                    viewModel.setQuery("")
                },
                onOpenSettings = onOpenSettings,
                onOpenFeedback = { showFeedback = true },
                updateState = updateState,
                onOpenUpdate = { showUpdateDialog = true },
            )
        },
        bottomBar = {
            RecorderBar(
                state = recorderState,
                live = liveState,
                importing = importing,
                showImport = !selecting,
                onRecord = onRecord,
                onPause = viewModel::pauseRecording,
                onResume = viewModel::resumeRecording,
                onStop = viewModel::stopRecording,
                onImport = { importLauncher.launch(arrayOf("audio/*")) },
                presets = presets,
                selectedPresetId = selectedPresetId,
                defaultPresetId = defaultPresetId,
                onSelectPreset = viewModel::selectPreset,
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(modifier = Modifier.padding(padding).fillMaxSize()) {
            if (importing) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            if (tags.isNotEmpty()) {
                LazyRow(
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        horizontal = 16.dp,
                        vertical = 4.dp,
                    ),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (tagFilter.isNotEmpty()) {
                        item(key = "clear_filter") {
                            TextButton(onClick = viewModel::clearTagFilter) {
                                Text(stringResource(R.string.taglib_clear_filter))
                            }
                        }
                    }
                    items(tags, key = { it.id }) { tag ->
                        TagChip(
                            tag = tag,
                            selected = tag.id in tagFilter,
                            onClick = { viewModel.toggleTagFilter(tag.id) },
                        )
                    }
                }
            }
            val list = recordings
            if (list != null) {
                TabRow(selectedTabIndex = view.ordinal) {
                    Tab(
                        selected = view == LibraryView.DATE,
                        onClick = { view = LibraryView.DATE },
                        text = { Text(stringResource(R.string.order_view_date)) },
                    )
                    Tab(
                        selected = view == LibraryView.PERSON,
                        onClick = { view = LibraryView.PERSON },
                        text = { Text(stringResource(R.string.order_view_person)) },
                    )
                }
                val renderEntry: @Composable (LibraryEntry, Boolean) -> Unit = { entry, showDate ->
                    val recording = entry.recording
                    RecordingListItem(
                        entry = entry,
                        actions = actions,
                        selectionMode = selecting,
                        selected = recording.id in selection,
                        speakersEnabled = speakersEnabled,
                        speakerProgress = speakerProgress[recording.id]?.fraction,
                        tags = tagAssignments[recording.id].orEmpty()
                            .let { assigned -> if (entry.isCall) assigned.filterNot { it.id in watchedTagIds } else assigned },
                        onTagClick = { viewModel.toggleTagFilter(it.id) },
                        partCount = partCounts[recording.id],
                        showDate = showDate,
                    )
                }
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        horizontal = 16.dp,
                        vertical = 8.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (!searching) {
                        if (needsModel) {
                            item(key = "banner_model") {
                                InfoBanner(
                                    text = stringResource(R.string.lib_banner_model),
                                    actionLabel = stringResource(R.string.lib_banner_open_settings),
                                    onAction = onOpenSettings,
                                )
                            }
                        }
                        if (needsLlm) {
                            item(key = "banner_llm") {
                                InfoBanner(
                                    text = stringResource(R.string.lib_banner_llm),
                                    actionLabel = stringResource(R.string.lib_banner_open_settings),
                                    onAction = onOpenSettings,
                                )
                            }
                        }
                    }
                    if (list.isEmpty()) {
                        item(key = "empty") {
                            EmptyState(
                                query = query.trim(),
                                filtered = tagFilter.isNotEmpty(),
                                onClearFilter = viewModel::clearTagFilter,
                            )
                        }
                    } else {
                        val org = organized
                        if (org != null && view == LibraryView.DATE) {
                            org.entries.groupBy { dayKeyOf(it.startMs) }.forEach { (day, dayEntries) ->
                                item(key = "day_$day") {
                                    DayHeader(
                                        dayEntries.first().startMs,
                                        trailing = digestSlot(DigestKind.DAY, digestDayKey(dayEntries.first().startMs)),
                                    )
                                }
                                items(dayEntries, key = { "d_${it.recording.id}" }) { entry -> renderEntry(entry, false) }
                            }
                        } else if (org != null) {
                            org.people.forEach { person ->
                                val isOpen = person.key in expandedPeople
                                item(key = "person_${person.key}") {
                                    PersonHeader(
                                        person = person,
                                        expanded = isOpen,
                                        onToggle = {
                                            if (isOpen) expandedPeople.remove(person.key) else expandedPeople.add(person.key)
                                        },
                                        action = digestSlot(DigestKind.PERSON, person.key),
                                    )
                                }
                                if (isOpen) {
                                    items(person.entries, key = { "p_${person.key}_${it.recording.id}" }) { entry -> renderEntry(entry, true) }
                                }
                            }
                            if (org.unidentified.isNotEmpty()) {
                                item(key = "unidentified") { SectionHeader(stringResource(R.string.order_no_one)) }
                                items(org.unidentified, key = { "u_${it.recording.id}" }) { entry -> renderEntry(entry, true) }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showFeedback) {
        FeedbackDialog(onDismiss = { showFeedback = false })
    }

    summarizing?.let { (kind, key) ->
        DigestConfirmSheet(
            kind = kind,
            key = key,
            onDismiss = { summarizing = null },
            onStarted = {
                summarizing = null
                onOpenDigest(kind, key)
            },
        )
    }

    if (showUpdateDialog) {
        UpdateDialog(
            state = updateState,
            onDownloadInstall = updateViewModel::downloadAndInstall,
            onSave = updateViewModel::saveToDownloads,
            onCancel = updateViewModel::cancel,
            onDismiss = { showUpdateDialog = false },
        )
    }

    batchConfirm?.let { kind ->
        val count = selection.size
        val resources = context.resources
        AlertDialog(
            onDismissRequest = { batchConfirm = null },
            title = {
                Text(
                    if (kind == BatchConfirm.DELETE) {
                        resources.getQuantityString(R.plurals.lib_batch_delete_title, count, count)
                    } else {
                        stringResource(R.string.lib_batch_transcribe_title)
                    },
                )
            },
            text = {
                Text(
                    if (kind == BatchConfirm.DELETE) {
                        if (viewModel.selectedForMerge().any { it.source == RecordingSource.GROUP }) {
                            stringResource(R.string.merge_batch_delete_group_body, count)
                        } else {
                            stringResource(R.string.lib_batch_delete_body, count)
                        }
                    } else {
                        stringResource(R.string.lib_batch_transcribe_body, count)
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    batchConfirm = null
                    if (kind == BatchConfirm.DELETE) viewModel.deleteSelected() else viewModel.transcribeSelected()
                }) {
                    Text(
                        stringResource(
                            if (kind == BatchConfirm.DELETE) R.string.lib_menu_delete else R.string.lib_menu_retranscribe,
                        ),
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { batchConfirm = null }) { Text(stringResource(R.string.lib_dialog_cancel)) }
            },
        )
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.lib_delete_title)) },
            text = {
                Text(
                    if (target.source == RecordingSource.GROUP) {
                        stringResource(R.string.merge_delete_group_body, target.title)
                    } else {
                        stringResource(R.string.lib_delete_body, target.title)
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.delete(target.id)
                    pendingDelete = null
                }) { Text(stringResource(R.string.lib_menu_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text(stringResource(R.string.lib_dialog_cancel)) }
            },
        )
    }

    renaming?.let { target ->
        var title by remember(target.id) { mutableStateOf(target.title) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text(stringResource(R.string.lib_rename_title)) },
            text = {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text(stringResource(R.string.lib_rename_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = title.isNotBlank(),
                    onClick = {
                        viewModel.rename(target.id, title)
                        renaming = null
                    },
                ) { Text(stringResource(R.string.lib_save)) }
            },
            dismissButton = {
                TextButton(onClick = { renaming = null }) { Text(stringResource(R.string.lib_dialog_cancel)) }
            },
        )
    }

    merging?.let { targets ->
        MergeDialog(
            recordings = targets,
            presets = presets,
            defaultPresetId = defaultPresetId,
            onDismiss = { merging = null },
            onConfirm = { ids, title, presetId ->
                merging = null
                viewModel.mergeSelected(ids, title, presetId)
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LibraryTopBar(
    searching: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    onStartSearch: () -> Unit,
    onStopSearch: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenFeedback: () -> Unit,
    updateState: UpdateUiState,
    onOpenUpdate: () -> Unit,
) {
    if (searching) {
        var text by rememberSaveable { mutableStateOf(query) }
        val focusRequester = remember { FocusRequester() }
        LaunchedEffect(Unit) { focusRequester.requestFocus() }
        TopAppBar(
            navigationIcon = {
                IconButton(onClick = onStopSearch) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.lib_search_close))
                }
            },
            title = {
                TextField(
                    value = text,
                    onValueChange = {
                        text = it
                        onQueryChange(it)
                    },
                    placeholder = { Text(stringResource(R.string.lib_search_hint)) },
                    singleLine = true,
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                        unfocusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                        focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                        unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                    ),
                    modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                )
            },
            actions = {
                if (text.isNotEmpty()) {
                    IconButton(onClick = {
                        text = ""
                        onQueryChange("")
                    }) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.lib_search_clear))
                    }
                }
            },
        )
    } else {
        TopAppBar(
            title = { Text(stringResource(R.string.lib_title)) },
            actions = {
                IconButton(onClick = onStartSearch) {
                    Icon(Icons.Filled.Search, contentDescription = stringResource(R.string.lib_search))
                }
                IconButton(onClick = onOpenSettings) {
                    Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.lib_settings))
                }
                when (updateState) {
                    UpdateUiState.None -> Unit
                    is UpdateUiState.Downloading -> UpdateProgressButton(updateState, onOpenUpdate)
                    is UpdateUiState.Available -> UpdateButton(updateState.update, onOpenUpdate)
                    is UpdateUiState.Downloaded -> UpdateButton(updateState.update, onOpenUpdate)
                    is UpdateUiState.Failed -> UpdateButton(updateState.update, onOpenUpdate)
                }
                IconButton(onClick = onOpenFeedback) {
                    Icon(Icons.Filled.Feedback, contentDescription = stringResource(R.string.fb_button_desc))
                }
            },
        )
    }
}

@Composable
private fun UpdateButton(update: AppUpdate, onClick: () -> Unit) {
    val description = stringResource(R.string.upd_available, update.version)
    TextButton(
        onClick = onClick,
        modifier = Modifier.semantics { contentDescription = description },
    ) { Text(stringResource(R.string.upd_button)) }
}

@Composable
private fun UpdateProgressButton(state: UpdateUiState.Downloading, onClick: () -> Unit) {
    val description = stringResource(R.string.upd_available, state.update.version)
    IconButton(onClick = onClick, modifier = Modifier.semantics { contentDescription = description }) {
        if (state.total > 0) {
            CircularProgressIndicator(
                progress = { (state.bytes.toFloat() / state.total).coerceIn(0f, 1f) },
                modifier = Modifier.size(24.dp),
                strokeWidth = 2.dp,
            )
        } else {
            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
        }
    }
}

@Composable
private fun EmptyState(query: String, filtered: Boolean, onClearFilter: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when {
            query.isNotEmpty() -> Text(
                stringResource(R.string.lib_empty_search, query),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            filtered -> {
                Text(
                    stringResource(R.string.taglib_empty_filter),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                TextButton(onClick = onClearFilter) { Text(stringResource(R.string.taglib_clear_filter)) }
            }
            else -> {
                Icon(
                    LibraryIcons.Mic,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(56.dp),
                )
                Text(
                    stringResource(R.string.lib_empty_title),
                    style = MaterialTheme.typography.titleLarge,
                    textAlign = TextAlign.Center,
                )
                Text(
                    stringResource(R.string.lib_empty_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

private enum class BatchConfirm { TRANSCRIBE, DELETE }

private fun joinParts(vararg parts: String?): String = parts.filterNotNull().joinToString("  ·  ")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectionTopBar(
    count: Int,
    onClose: () -> Unit,
    onSelectAll: () -> Unit,
    onSummarize: () -> Unit,
    onRetag: () -> Unit,
    onShare: () -> Unit,
    onTranscribe: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    onMerge: () -> Unit,
    mergeEnabled: Boolean,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val resources = LocalContext.current.resources
    TopAppBar(
        navigationIcon = {
            IconButton(onClick = onClose) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.lib_batch_exit))
            }
        },
        title = { Text(resources.getQuantityString(R.plurals.lib_selected_count, count, count)) },
        actions = {
            IconButton(onClick = onSelectAll) {
                Icon(LibraryIcons.SelectAll, contentDescription = stringResource(R.string.lib_batch_select_all))
            }
            IconButton(onClick = onShare) {
                Icon(Icons.Filled.Share, contentDescription = stringResource(R.string.lib_batch_share))
            }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.lib_menu_more))
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.batchtag_summarize)) },
                        onClick = {
                            menuOpen = false
                            onSummarize()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.merge_menu)) },
                        enabled = mergeEnabled,
                        onClick = {
                            menuOpen = false
                            onMerge()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.batchtag_retag)) },
                        onClick = {
                            menuOpen = false
                            onRetag()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.lib_menu_retranscribe)) },
                        onClick = {
                            menuOpen = false
                            onTranscribe()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.lib_menu_cancel)) },
                        onClick = {
                            menuOpen = false
                            onCancel()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.lib_menu_delete)) },
                        onClick = {
                            menuOpen = false
                            onDelete()
                        },
                    )
                }
            }
        },
    )
}
