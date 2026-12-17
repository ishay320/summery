package com.ishay.summery.ui.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ishay.summery.R

@Composable
fun UpdateDialog(
    state: UpdateUiState,
    onDownloadInstall: () -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
) {
    val update = when (state) {
        UpdateUiState.None -> return
        is UpdateUiState.Available -> state.update
        is UpdateUiState.Downloading -> state.update
        is UpdateUiState.Downloaded -> state.update
        is UpdateUiState.Failed -> state.update
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.upd_available, update.version)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (update.sizeBytes > 0) {
                    Text(stringResource(R.string.upd_size, megabytes(update.sizeBytes)))
                }
                if (update.notes.isNotBlank()) {
                    Text(stringResource(R.string.upd_notes_title), style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = update.notes,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.heightIn(max = 180.dp).verticalScroll(rememberScrollState()),
                    )
                }
                when (state) {
                    is UpdateUiState.Downloading -> DownloadProgress(state)
                    is UpdateUiState.Failed -> Text(
                        text = state.message.ifBlank { stringResource(R.string.upd_failed) },
                        color = MaterialTheme.colorScheme.error,
                    )
                    else -> Unit
                }
            }
        },
        confirmButton = {
            when (state) {
                is UpdateUiState.Downloading -> TextButton(onClick = onCancel) {
                    Text(stringResource(R.string.lib_dialog_cancel))
                }
                is UpdateUiState.Failed -> TextButton(onClick = onDownloadInstall) {
                    Text(stringResource(R.string.upd_retry))
                }
                else -> TextButton(onClick = onDownloadInstall) {
                    Text(stringResource(R.string.upd_download_install))
                }
            }
        },
        dismissButton = if (state is UpdateUiState.Available || state is UpdateUiState.Downloaded) {
            { TextButton(onClick = onSave) { Text(stringResource(R.string.upd_save)) } }
        } else {
            null
        },
    )
}

@Composable
private fun DownloadProgress(state: UpdateUiState.Downloading) {
    if (state.total > 0) {
        LinearProgressIndicator(
            progress = { (state.bytes.toFloat() / state.total).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth(),
        )
        Text(stringResource(R.string.upd_progress, megabytes(state.bytes), megabytes(state.total)))
    } else {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        Text(stringResource(R.string.upd_progress_unknown, megabytes(state.bytes)))
    }
}

private fun megabytes(bytes: Long): String = "%.1f".format(bytes / 1_000_000.0)
