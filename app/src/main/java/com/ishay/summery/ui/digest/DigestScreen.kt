package com.ishay.summery.ui.digest

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ishay.summery.R
import com.ishay.summery.domain.Digest
import com.ishay.summery.domain.DigestChanges
import com.ishay.summery.domain.DigestKind
import com.ishay.summery.domain.DigestResult
import com.ishay.summery.domain.DigestSource
import com.ishay.summery.domain.digestChanges
import com.ishay.summery.ui.detail.MarkdownView
import com.ishay.summery.ui.library.components.formatDate

/** A day or person summary: the saved result with its sources, progress while it runs, and the actions. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DigestScreen(
    kind: DigestKind,
    key: String,
    onBack: () -> Unit,
    onOpenRecording: (Long) -> Unit,
) {
    val viewModel: DigestViewModel = hiltViewModel()
    LaunchedEffect(kind, key) { viewModel.open(kind, key) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(viewModel) {
        viewModel.added.collect { count ->
            snackbar.showSnackbar(context.resources.getQuantityString(R.plurals.digest_tasks_added, count, count))
        }
    }
    var sheetOpen by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }

    val s = state
    val digest = s?.digest
    val result = digest?.result
    val lines = remember(result) { result?.let { digestLines(it.markdown, it.request.cited.size) } ?: emptyList() }
    var checked by remember(result) { mutableStateOf(emptySet<Int>()) }
    var added by remember(result) { mutableStateOf(emptySet<Int>()) }
    val changes = result?.let { r -> s?.let { digestChanges(r.request, summarizedSources(it.members)) } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(s?.title ?: "", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (result != null) {
                            val count = result.request.cited.size
                            Text(
                                stringResource(
                                    R.string.digest_subtitle_saved,
                                    context.resources.getQuantityString(R.plurals.digest_recordings, count, count),
                                    formatDate(context, result.createdAt),
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.digest_back))
                    }
                },
                actions = {
                    if (s != null && result != null) {
                        IconButton(onClick = { shareDigest(context, s.title, result) }) {
                            Icon(Icons.Filled.Share, contentDescription = stringResource(R.string.digest_share))
                        }
                        IconButton(onClick = { sheetOpen = true }) {
                            Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.digest_regenerate))
                        }
                        IconButton(onClick = { confirmDelete = true }) {
                            Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.digest_delete))
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (digest != null && digest.running) {
                item(key = "running") { RunningCard(digest, onCancel = viewModel::cancel) }
            }
            val error = digest?.error
            if (error != null) {
                item(key = "error") {
                    ErrorCard(message = error, onRetry = viewModel::retry, onDismiss = viewModel::dismissError)
                }
            }
            if (s != null && result == null && digest?.pending == null) {
                item(key = "empty") { EmptyCard(onSummarize = { sheetOpen = true }) }
            }
            if (changes != null && changes.any && digest?.running != true) {
                item(key = "outdated") { OutdatedCard(changes, onUpdate = { sheetOpen = true }) }
            }
            if (result != null) {
                resultItems(
                    result = result,
                    lines = lines,
                    checked = checked,
                    added = added,
                    onCheck = { index, on -> checked = if (on) checked + index else checked - index },
                    onAddTasks = {
                        viewModel.addTasks(checked.sorted().map { lines[it] })
                        added = added + checked
                        checked = emptySet()
                    },
                    onOpenRecording = onOpenRecording,
                )
            }
        }
    }

    if (sheetOpen && s != null) {
        DigestConfirmSheet(
            kind = kind,
            key = key,
            onDismiss = { sheetOpen = false },
            onStarted = { sheetOpen = false },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.digest_delete_title)) },
            text = { Text(stringResource(R.string.digest_delete_text)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    viewModel.delete()
                }) { Text(stringResource(R.string.digest_delete_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.digest_cancel)) }
            },
        )
    }
}

private fun LazyListScope.resultItems(
    result: DigestResult,
    lines: List<DigestLine>,
    checked: Set<Int>,
    added: Set<Int>,
    onCheck: (Int, Boolean) -> Unit,
    onAddTasks: () -> Unit,
    onOpenRecording: (Long) -> Unit,
) {
    lines.forEachIndexed { index, line ->
        item(key = "line$index") {
            ResultLine(
                line = line,
                result = result,
                done = index in added,
                checked = index in checked || index in added,
                onCheck = { onCheck(index, it) },
                onOpenRecording = onOpenRecording,
            )
        }
    }
    if (lines.any { it.task }) {
        item(key = "add-tasks") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Button(enabled = checked.isNotEmpty(), onClick = onAddTasks) {
                    Text(stringResource(R.string.digest_add_tasks))
                }
            }
        }
    }
    val sources = result.request.cited
    if (sources.isNotEmpty()) {
        item(key = "recordings-title") {
            Text(stringResource(R.string.digest_section_recordings), style = MaterialTheme.typography.titleSmall)
        }
        sources.forEachIndexed { index, source ->
            item(key = "source$index") {
                SourceRow(number = index + 1, source = source, onClick = { onOpenRecording(source.recordingId) })
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ResultLine(
    line: DigestLine,
    result: DigestResult,
    done: Boolean,
    checked: Boolean,
    onCheck: (Boolean) -> Unit,
    onOpenRecording: (Long) -> Unit,
) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (line.task) {
            Row(verticalAlignment = Alignment.Top) {
                Checkbox(checked = checked, onCheckedChange = onCheck, enabled = !done)
                Column(Modifier.weight(1f)) { MarkdownView(line.markdown) }
            }
        } else {
            MarkdownView(line.markdown)
        }
        if (line.cites.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                line.cites.forEach { number ->
                    result.request.cited.getOrNull(number - 1)?.let { source ->
                        AssistChip(
                            onClick = { onOpenRecording(source.recordingId) },
                            label = {
                                Text(sourceLabel(context, source), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceRow(number: Int, source: DigestSource, onClick: () -> Unit) {
    val context = LocalContext.current
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("[$number]", style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.width(8.dp))
        Text(
            sourceLabel(context, source),
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun RunningCard(digest: Digest, onCancel: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.digest_running_title), style = MaterialTheme.typography.titleMedium)
            if (digest.callsTotal > 1) {
                val fraction = (digest.callsDone.toFloat() / digest.callsTotal).coerceIn(0f, 1f)
                LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                Text(
                    stringResource(
                        R.string.digest_running_progress,
                        (digest.callsDone + 1).coerceAtMost(digest.callsTotal),
                        digest.callsTotal,
                    ),
                    style = MaterialTheme.typography.labelMedium,
                )
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            Text(stringResource(R.string.digest_running_hint), style = MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onCancel) { Text(stringResource(R.string.digest_running_cancel)) }
            }
        }
    }
}

@Composable
private fun ErrorCard(message: String, onRetry: () -> Unit, onDismiss: () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.digest_error_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.digest_dismiss)) }
                Button(onClick = onRetry) { Text(stringResource(R.string.digest_retry)) }
            }
        }
    }
}

@Composable
private fun EmptyCard(onSummarize: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.digest_empty_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.digest_empty_text), style = MaterialTheme.typography.bodyMedium)
            Button(onClick = onSummarize) { Text(stringResource(R.string.digest_button_summarize)) }
        }
    }
}

@Composable
private fun OutdatedCard(changes: DigestChanges, onUpdate: () -> Unit) {
    val resources = LocalContext.current.resources
    val parts = buildList {
        if (changes.added > 0) add(resources.getQuantityString(R.plurals.digest_changes_added, changes.added, changes.added))
        if (changes.changed > 0) add(resources.getQuantityString(R.plurals.digest_changes_changed, changes.changed, changes.changed))
        if (changes.removed > 0) add(resources.getQuantityString(R.plurals.digest_changes_removed, changes.removed, changes.removed))
    }
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
    ) {
        Row(
            Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.digest_outdated, parts.joinToString(", ")),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
            )
            TextButton(onClick = onUpdate) { Text(stringResource(R.string.digest_update)) }
        }
    }
}

/** The summarized recordings now, as the digest would see them: every one is current. */
private fun summarizedSources(members: List<DigestMember>): List<DigestSource> =
    members.mapNotNull { member ->
        member.stamp?.let { DigestSource(member.id, member.title, member.startMs, it.createdAt, included = true) }
    }

private fun sourceLabel(context: Context, source: DigestSource): String =
    context.getString(R.string.digest_source_label, digestStampLabel(source.startMs), source.title)

/** Plain text: the title, the Markdown, then the numbered sources so that [n] in the text still points at something. */
private fun shareDigest(context: Context, title: String, result: DigestResult) {
    val text = buildString {
        appendLine(title)
        appendLine()
        appendLine(result.markdown.trim())
        appendLine()
        appendLine(context.getString(R.string.digest_share_sources))
        result.request.cited.forEachIndexed { index, source ->
            appendLine("[${index + 1}] ${sourceLabel(context, source)}")
        }
    }.trim()
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
        putExtra(Intent.EXTRA_SUBJECT, title)
    }
    context.startActivity(Intent.createChooser(send, context.getString(R.string.digest_share_chooser)))
}
