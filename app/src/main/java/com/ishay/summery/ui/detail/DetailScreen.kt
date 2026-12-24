package com.ishay.summery.ui.detail

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ishay.summery.R
import com.ishay.summery.domain.StageStatus
import com.ishay.summery.domain.Recording
import com.ishay.summery.ui.common.TagChip
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

private const val ASK_TAB = 2

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DetailScreen(recordingId: Long, onBack: () -> Unit, onOpenRecording: (Long) -> Unit) {
    val viewModel: DetailViewModel = hiltViewModel()
    LaunchedEffect(recordingId) { viewModel.bind(recordingId) }

    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val progressLog by viewModel.progressLog.collectAsStateWithLifecycle()
    val summaryStartedAt by viewModel.summaryStartedAt.collectAsStateWithLifecycle()
    val chat by viewModel.chat.collectAsStateWithLifecycle()
    val generatingSubtitle by viewModel.generatingSubtitle.collectAsStateWithLifecycle()
    val notes by viewModel.notes.collectAsStateWithLifecycle()
    val versions by viewModel.versions.collectAsStateWithLifecycle()
    val dictation by viewModel.dictation.collectAsStateWithLifecycle()
    val savedNames by viewModel.savedPersonNames.collectAsStateWithLifecycle()
    val speakerGallery by viewModel.speakerGallery.collectAsStateWithLifecycle()
    val allTags by viewModel.allTags.collectAsStateWithLifecycle()
    val recordingTags by viewModel.recordingTags.collectAsStateWithLifecycle()
    val tagAi by viewModel.tagAi.collectAsStateWithLifecycle()
    val speakersMerged = stringResource(R.string.ns_speakers_merged)
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    var tab by rememberSaveable { mutableStateOf(0) }
    var menuOpen by remember { mutableStateOf(false) }
    var showShare by remember { mutableStateOf(false) }
    var showRename by remember { mutableStateOf(false) }
    var showSubtitle by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }
    var showRetranscribe by remember { mutableStateOf(false) }
    var showSpeakerCount by remember { mutableStateOf(false) }
    var showTasks by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }
    var showTagSheet by rememberSaveable { mutableStateOf(false) }
    var showSeparate by remember { mutableStateOf(false) }
    var showDeleteAll by remember { mutableStateOf(false) }
    var removingPart by remember { mutableStateOf<Recording?>(null) }

    val currentOnBack by rememberUpdatedState(onBack)
    LaunchedEffect(state.notFound) { if (state.notFound) currentOnBack() }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> viewModel.recheckAudio()
                Lifecycle.Event.ON_STOP -> viewModel.pausePlayback()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val chooserTitle = stringResource(R.string.detail_share_chooser)
    val shareFailed = stringResource(R.string.detail_share_failed)
    val copied = stringResource(R.string.detail_copied)
    val transcriptUpdated = stringResource(R.string.detail_transcript_updated)
    val summaryRestored = stringResource(R.string.sn_restored)
    val regenerateLabel = stringResource(R.string.detail_regenerate_summary)
    val clipLabel = stringResource(R.string.detail_clip_label)

    val saveAudioLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/*")) { uri ->
        if (uri != null) viewModel.saveAudio(uri)
    }
    val audioSaved = stringResource(R.string.detail_audio_saved)
    val subtitleDone = stringResource(R.string.detail_subtitle_generated)
    val subtitleFailedFmt = stringResource(R.string.detail_subtitle_failed)
    val unknownError = stringResource(R.string.detail_unknown_error)
    val audioSaveFailed = stringResource(R.string.detail_audio_save_failed)
    val voiceSavedFmt = stringResource(R.string.detail_speaker_voice_saved)
    val voiceMergedFmt = stringResource(R.string.detail_speaker_voice_merged)
    val undoLabel = stringResource(R.string.detail_speaker_undo)
    val noVoice = stringResource(R.string.detail_speaker_no_voice)
    val voiceRemoved = stringResource(R.string.detail_speaker_voice_removed)
    val partsChanged = stringResource(R.string.mergedet_parts_changed)

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            if (event !is DetailEvent.PickAudioDestination) showShare = false
            when (event) {
                is DetailEvent.PickAudioDestination -> saveAudioLauncher.launch(event.fileName)
                DetailEvent.AudioSaved -> launchSnackbar(scope, snackbar, audioSaved)
                is DetailEvent.SpeakerVoiceSaved -> scope.launch {
                    val result = snackbar.showSnackbar(
                        message = (if (event.merged) voiceMergedFmt else voiceSavedFmt).format(event.name),
                        actionLabel = undoLabel,
                        duration = SnackbarDuration.Long,
                    )
                    if (result == SnackbarResult.ActionPerformed) viewModel.undoSpeakerChange()
                }
                DetailEvent.SpeakerNoVoiceData -> launchSnackbar(scope, snackbar, noVoice)
                DetailEvent.SpeakerVoiceRemoved -> launchSnackbar(scope, snackbar, voiceRemoved)
                DetailEvent.SpeakersMerged -> launchSnackbar(scope, snackbar, speakersMerged)
                DetailEvent.SubtitleGenerated -> launchSnackbar(scope, snackbar, subtitleDone)
                is DetailEvent.SubtitleFailed -> launchSnackbar(
                    scope,
                    snackbar,
                    subtitleFailedFmt.format(event.message?.takeIf { it.isNotBlank() } ?: unknownError),
                )
                DetailEvent.AudioSaveFailed -> launchSnackbar(scope, snackbar, audioSaveFailed)
                is DetailEvent.ShareText -> {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, event.text)
                        putExtra(Intent.EXTRA_SUBJECT, event.subject)
                    }
                    context.startActivity(Intent.createChooser(send, chooserTitle))
                }

                is DetailEvent.ShareFile -> {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = event.mimeType
                        putExtra(Intent.EXTRA_STREAM, event.uri)
                        clipData = ClipData.newRawUri(null, event.uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    val chooser = Intent.createChooser(send, chooserTitle)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    context.startActivity(chooser)
                }

                is DetailEvent.CopyText -> {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText(clipLabel, event.text))
                    launchSnackbar(scope, snackbar, copied)
                }

                DetailEvent.ShareFailed -> launchSnackbar(scope, snackbar, shareFailed)
                DetailEvent.PartsChanged -> scope.launch {
                    val result = snackbar.showSnackbar(
                        message = partsChanged,
                        actionLabel = regenerateLabel,
                        duration = SnackbarDuration.Long,
                    )
                    if (result == SnackbarResult.ActionPerformed) viewModel.regenerate()
                }
                DetailEvent.GroupDissolved -> currentOnBack()
            }
        }
    }

    val speakerRenamed = stringResource(R.string.detail_speaker_renamed)
    val speakersUpdated = stringResource(R.string.detail_speakers_updated)

    fun offerRegenerate(message: String) {
        if (state.summary == null) return
        val presetId = state.selectedPresetId
        scope.launch {
            val result = snackbar.showSnackbar(
                message = message,
                actionLabel = regenerateLabel,
                duration = SnackbarDuration.Long,
            )
            if (result == SnackbarResult.ActionPerformed) viewModel.summarize(presetId)
        }
    }

    val recording = state.recording
    val hasSegments = state.transcript?.segments?.isNotEmpty() == true
    val hasSpeakers = remember(state.transcript) { state.transcript?.segments?.any { it.speaker != null } == true }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {
                    Column(Modifier.clickable(enabled = recording != null) { showRename = true }) {
                        Text(
                            text = recording?.title.orEmpty(),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleLarge.copy(textDirection = TextDirection.Content),
                        )
                        val subtitle = recording?.subtitle?.takeIf { it.isNotBlank() }
                        if (generatingSubtitle || subtitle != null) {
                            Text(
                                text = if (generatingSubtitle) stringResource(R.string.detail_subtitle_generating) else subtitle.orEmpty(),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.detail_back))
                    }
                },
                actions = {
                    IconButton(onClick = { showShare = true }, enabled = recording != null) {
                        Icon(Icons.Filled.Share, contentDescription = stringResource(R.string.detail_share_action))
                    }
                    IconButton(onClick = { menuOpen = true }, enabled = recording != null) {
                        Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.detail_more))
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.detail_menu_rename)) },
                            onClick = {
                                menuOpen = false
                                showRename = true
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.detail_menu_generate_subtitle)) },
                            enabled = !generatingSubtitle && (state.summary != null || hasSegments),
                            onClick = {
                                menuOpen = false
                                viewModel.generateSubtitle()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.detail_menu_edit_subtitle)) },
                            onClick = {
                                menuOpen = false
                                showSubtitle = true
                            },
                        )
                        if (!state.isGroup) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.detail_menu_retranscribe)) },
                                enabled = state.audioAvailable,
                                onClick = {
                                    menuOpen = false
                                    showRetranscribe = true
                                },
                            )
                        }
                        val speakersBusy = recording?.speakersStatus == StageStatus.QUEUED ||
                            recording?.speakersStatus == StageStatus.RUNNING
                        if (state.diarizationEnabled && hasSegments && state.audioAvailable && !state.isGroup) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.detail_menu_identify_speakers)) },
                                enabled = !speakersBusy,
                                onClick = {
                                    menuOpen = false
                                    showSpeakerCount = true
                                },
                            )
                        }
                        if (hasSpeakers && !state.isGroup) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.detail_menu_remove_speakers)) },
                                enabled = !speakersBusy,
                                onClick = {
                                    menuOpen = false
                                    viewModel.removeSpeakers()
                                },
                            )
                        }
                        if (state.isGroup) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.mergedet_menu_separate)) },
                                onClick = {
                                    menuOpen = false
                                    showSeparate = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.mergedet_menu_delete_all), color = MaterialTheme.colorScheme.error) },
                                onClick = {
                                    menuOpen = false
                                    showDeleteAll = true
                                },
                            )
                        } else {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.detail_menu_delete), color = MaterialTheme.colorScheme.error) },
                                onClick = {
                                    menuOpen = false
                                    showDelete = true
                                },
                            )
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (recording != null && !(tab == ASK_TAB && imeVisible)) {
                if (state.audioAvailable) {
                    PlayerBar(
                        playerState = viewModel.playerState,
                        onTogglePlay = viewModel::togglePlay,
                        onSeek = viewModel::seekTo,
                        onSkip = viewModel::skipBy,
                        onSpeed = viewModel::setSpeed,
                        partStartsMs = remember(state.parts) {
                            state.parts.runningFold(0L) { start, part -> start + part.durationMs }.dropLast(1)
                        },
                    )
                } else {
                    Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = stringResource(R.string.detail_audio_missing),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .navigationBarsPadding()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                        )
                    }
                }
            }
        },
    ) { padding ->
        if (recording == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                if (!state.notFound) CircularProgressIndicator()
            }
        } else {
            Column(Modifier.padding(padding).consumeWindowInsets(padding).fillMaxSize()) {
                if (state.isGroup) {
                    GroupParts(
                        parts = state.parts,
                        onOpen = onOpenRecording,
                        onRemove = { removingPart = it },
                    )
                }
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    recordingTags.forEach { tag ->
                        TagChip(tag, onClick = { showTagSheet = true })
                    }
                    AddTagChip(onClick = { showTagSheet = true })
                }
                TabRow(selectedTabIndex = tab) {
                    Tab(
                        selected = tab == 0,
                        onClick = { tab = 0 },
                        text = { Text(stringResource(R.string.detail_tab_summary)) },
                    )
                    Tab(
                        selected = tab == 1,
                        onClick = { tab = 1 },
                        text = { Text(stringResource(R.string.detail_tab_transcript)) },
                    )
                    Tab(
                        selected = tab == ASK_TAB,
                        onClick = { tab = ASK_TAB },
                        text = { Text(stringResource(R.string.detail_tab_ask)) },
                    )
                }
                if (tab == 0) {
                    SummaryTab(
                        state = state,
                        onSelectPreset = viewModel::selectPreset,
                        onSummarize = viewModel::summarize,
                        onTranscribe = viewModel::transcribe,
                        onTranscribeOnly = viewModel::transcribeOnly,
                        onCancelTranscribe = viewModel::cancelTranscription,
                        progressLog = progressLog,
                        summaryStartedAt = summaryStartedAt,
                        onCancelSummary = viewModel::cancelSummary,
                        onCreateTasks = { showTasks = true },
                        notes = notes,
                        versions = versions,
                        dictation = dictation,
                        onAddNote = viewModel::addNote,
                        onDeleteNote = viewModel::deleteNote,
                        onRegenerate = viewModel::regenerate,
                        onMicStart = viewModel::startDictation,
                        onMicStop = viewModel::stopDictation,
                        onDictationConsumed = viewModel::consumeDictation,
                        onCancelDictation = viewModel::cancelDictation,
                        onOpenHistory = { showHistory = true },
                        modifier = Modifier.fillMaxSize(),
                    )
                } else if (tab == ASK_TAB) {
                    AskTab(
                        chat = chat,
                        hasTranscript = state.transcript?.segments?.isNotEmpty() == true &&
                            recording.transcriptStatus != StageStatus.RUNNING,
                        onAsk = viewModel::ask,
                        onRetry = viewModel::retryAsk,
                        onClear = viewModel::clearChat,
                        onSeek = { if (state.audioAvailable) viewModel.seekAndPlay(it) },
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    TranscriptTab(
                        state = state,
                        playerState = viewModel.playerState,
                        onSeek = { if (state.audioAvailable) viewModel.seekAndPlay(it) },
                        onSaveSegment = { startMs, text ->
                            viewModel.updateSegmentText(startMs, text)
                            offerRegenerate(transcriptUpdated)
                        },
                        onCancelTranscribe = viewModel::cancelTranscription,
                        onAssignSpeaker = viewModel::assignSpeaker,
                        onNameHereOnly = { index, name ->
                            viewModel.nameHereOnly(index, name)
                            offerRegenerate(speakerRenamed)
                        },
                        onMergeWithName = { from, into, name, saveVoice ->
                            viewModel.mergeSpeakersWithName(from, into, name, saveVoice)
                        },
                        savedPersonNames = savedNames,
                        onSavedVoiceMatch = viewModel::savedVoiceMatch,
                        onRankSavedNames = viewModel::rankedSavedNames,
                        onIdentifySpeakers = { viewModel.identifySpeakers() },
                        onCancelSpeakers = viewModel::cancelTranscription,
                        onDismissSpeakersError = viewModel::dismissSpeakersError,
                        speakerProgress = viewModel.speakerProgress,
                        speakerGallery = speakerGallery,
                        onRemoveSpeakerVoice = viewModel::removeSpeakerVoice,
                        onPlaySample = viewModel::playSample,
                        onStopSample = viewModel::stopSample,
                        onDeletePerson = viewModel::deleteSavedPerson,
                        onChangeSpeaker = { startMs, speaker ->
                            viewModel.setSegmentSpeaker(startMs, speaker)
                            offerRegenerate(speakersUpdated)
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }

    if (showShare && recording != null) {
        val format by viewModel.shareFormat.collectAsStateWithLifecycle()
        val exporting by viewModel.exporting.collectAsStateWithLifecycle()
        ShareSheet(
            format = format,
            hasSummary = state.summary != null,
            audioAvailable = state.audioAvailable && !state.isGroup,
            exporting = exporting,
            onFormat = viewModel::setShareFormat,
            onShare = viewModel::share,
            onCopy = viewModel::copy,
            onShareAudio = viewModel::shareAudio,
            onSaveAudio = viewModel::requestSaveAudio,
            onDismiss = { showShare = false },
        )
    }
    if (showSubtitle && recording != null) {
        SubtitleDialog(
            initial = recording.subtitle.orEmpty(),
            onDismiss = { showSubtitle = false },
            onConfirm = {
                showSubtitle = false
                viewModel.setSubtitle(it)
            },
        )
    }
    if (showRename && recording != null) {
        RenameDialog(
            initial = recording.title,
            onDismiss = { showRename = false },
            onConfirm = {
                showRename = false
                viewModel.rename(it)
            },
        )
    }
    if (showDelete) {
        ConfirmDialog(
            title = stringResource(R.string.detail_delete_title),
            message = stringResource(R.string.detail_delete_message),
            confirmLabel = stringResource(R.string.detail_menu_delete),
            onDismiss = { showDelete = false },
            onConfirm = {
                showDelete = false
                viewModel.delete()
            },
        )
    }
    if (showSeparate) {
        ConfirmDialog(
            title = stringResource(R.string.mergedet_separate_title),
            message = stringResource(R.string.mergedet_separate_message),
            confirmLabel = stringResource(R.string.mergedet_menu_separate),
            onDismiss = { showSeparate = false },
            onConfirm = {
                showSeparate = false
                viewModel.delete()
            },
        )
    }
    if (showDeleteAll) {
        ConfirmDialog(
            title = stringResource(R.string.mergedet_delete_all_title),
            message = stringResource(R.string.mergedet_delete_all_message),
            confirmLabel = stringResource(R.string.mergedet_menu_delete_all),
            onDismiss = { showDeleteAll = false },
            onConfirm = {
                showDeleteAll = false
                viewModel.deleteWithParts()
            },
        )
    }
    removingPart?.let { part ->
        ConfirmDialog(
            title = stringResource(R.string.mergedet_part_remove_title),
            message = stringResource(R.string.mergedet_part_remove_message),
            confirmLabel = stringResource(R.string.mergedet_part_remove_confirm),
            onDismiss = { removingPart = null },
            onConfirm = {
                removingPart = null
                viewModel.removePart(part.id)
            },
        )
    }
    if (showRetranscribe) {
        ConfirmDialog(
            title = stringResource(R.string.detail_retranscribe_title),
            message = stringResource(R.string.detail_retranscribe_message),
            confirmLabel = stringResource(R.string.detail_menu_retranscribe),
            onDismiss = { showRetranscribe = false },
            onConfirm = {
                showRetranscribe = false
                viewModel.retranscribe()
            },
        )
    }
    if (showSpeakerCount) {
        SpeakerCountDialog(
            initial = recording?.numSpeakers ?: 0,
            onDismiss = { showSpeakerCount = false },
            onConfirm = { count ->
                showSpeakerCount = false
                viewModel.identifySpeakers(count)
            },
        )
    }
    if (showTasks) {
        SummaryToTasksSheet(
            recordingId = recordingId,
            onDismiss = { showTasks = false },
            onSaved = { count ->
                showTasks = false
                launchSnackbar(scope, snackbar, context.resources.getQuantityString(R.plurals.s2t_added, count, count))
            },
        )
    }
    if (showHistory && recording != null) {
        SummaryHistorySheet(
            notes = notes,
            versions = versions,
            currentMarkdown = state.summary?.markdown,
            onRestore = { id ->
                showHistory = false
                viewModel.restoreVersion(id)
                launchSnackbar(scope, snackbar, summaryRestored)
            },
            onDismiss = { showHistory = false },
        )
    }

    if (showTagSheet && recording != null) {
        TagPickerSheet(
            allTags = allTags,
            selected = recordingTags,
            onToggle = { tag, on -> if (on) viewModel.addTag(tag.id) else viewModel.removeTag(tag.id) },
            onCreate = { n, c -> viewModel.createAndAddTag(n, c) },
            onDismiss = { showTagSheet = false; viewModel.clearTagAi() },
            ai = tagAi,
            canUseAi = recording.summaryStatus == StageStatus.DONE || recording.transcriptStatus == StageStatus.DONE,
            onAutoTag = viewModel::autoTag,
            onSuggest = viewModel::suggestTags,
            onAddSuggestions = viewModel::addSuggestions,
        )
    }
}

private fun launchSnackbar(scope: CoroutineScope, host: SnackbarHostState, message: String) {
    scope.launch { host.showSnackbar(message) }
}

@Composable
private fun AddTagChip(onClick: () -> Unit) {
    val shape = CircleShape
    Surface(
        modifier = Modifier.clip(shape).clickable(onClick = onClick),
        shape = shape,
        color = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        Text(
            text = stringResource(R.string.tagdet_add),
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun SubtitleDialog(initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.detail_subtitle_title)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(stringResource(R.string.detail_subtitle_label)) },
                supportingText = { Text(stringResource(R.string.detail_subtitle_hint)) },
                maxLines = 3,
                textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Content),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = { TextButton(onClick = { onConfirm(text) }) { Text(stringResource(R.string.detail_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.detail_cancel)) } },
    )
}

@Composable
private fun RenameDialog(initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.detail_rename_title)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(stringResource(R.string.detail_rename_label)) },
                singleLine = true,
                textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Content),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(text) }, enabled = text.isNotBlank()) {
                Text(stringResource(R.string.detail_save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.detail_cancel)) } },
    )
}

@Composable
private fun ConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirmLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.detail_cancel)) } },
    )
}
