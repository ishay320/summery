package com.ishay.summery.ui.detail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.ishay.summery.R

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareSheet(
    format: ShareFormat,
    hasSummary: Boolean,
    audioAvailable: Boolean,
    exporting: Boolean,
    onFormat: (ShareFormat) -> Unit,
    onShare: (ShareFormat, Boolean) -> Unit,
    onCopy: (ShareFormat, Boolean) -> Unit,
    onShareAudio: () -> Unit,
    onSaveAudio: () -> Unit,
    onDismiss: () -> Unit,
) {
    var withTranscript by rememberSaveable { mutableStateOf(false) }
    val includeTranscript = withTranscript || !hasSummary

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(stringResource(R.string.detail_share_format), style = MaterialTheme.typography.titleSmall)
            ChoiceRow(format == ShareFormat.TEXT, true, stringResource(R.string.detail_share_format_text)) {
                onFormat(ShareFormat.TEXT)
            }
            ChoiceRow(format == ShareFormat.MARKDOWN, true, stringResource(R.string.detail_share_format_md)) {
                onFormat(ShareFormat.MARKDOWN)
            }
            ChoiceRow(format == ShareFormat.DOCX, true, stringResource(R.string.detail_share_format_docx)) {
                onFormat(ShareFormat.DOCX)
            }

            Text(
                stringResource(R.string.detail_share_content),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(top = 12.dp),
            )
            ChoiceRow(
                selected = !includeTranscript,
                enabled = hasSummary,
                label = stringResource(R.string.detail_share_content_summary),
                hint = if (hasSummary) null else stringResource(R.string.detail_share_no_summary_hint),
            ) { withTranscript = false }
            ChoiceRow(includeTranscript, true, stringResource(R.string.detail_share_content_full)) {
                withTranscript = true
            }

            if (exporting) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp))
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedButton(
                    onClick = { onCopy(format, includeTranscript) },
                    enabled = !exporting,
                    modifier = Modifier.weight(1f),
                ) { Text(stringResource(R.string.detail_share_copy)) }
                Button(
                    onClick = { onShare(format, includeTranscript) },
                    enabled = !exporting,
                    modifier = Modifier.weight(1f),
                ) { Text(stringResource(R.string.detail_share_button)) }
            }

            if (audioAvailable) {
                HorizontalDivider()
                Text(
                    stringResource(R.string.detail_share_audio_section),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(top = 12.dp),
                )
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp, bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedButton(onClick = onShareAudio, enabled = !exporting, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.detail_share_audio))
                    }
                    OutlinedButton(onClick = onSaveAudio, enabled = !exporting, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.detail_save_audio))
                    }
                }
            }
        }
    }
}

@Composable
private fun ChoiceRow(
    selected: Boolean,
    enabled: Boolean,
    label: String,
    hint: String? = null,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled, modifier = Modifier.padding(vertical = 12.dp, horizontal = 4.dp))
        Column(Modifier.padding(start = 8.dp)) {
            Text(
                label,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
            )
            if (hint != null) {
                Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
