package com.ishay.summery.ui.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ishay.summery.R

@Composable
fun AutomationSettingsScreen(onBack: () -> Unit) {
    val vm: SettingsViewModel = hiltViewModel()
    val settings by vm.settings.collectAsStateWithLifecycle()

    SettingsScaffold(title = stringResource(R.string.set_auto_title), onBack = onBack) {
        val s = settings
        if (s == null) {
            LoadingBox()
            return@SettingsScaffold
        }
        ScrollColumn {
            Card(Modifier.fillMaxWidth().padding(16.dp)) {
                Text(
                    stringResource(R.string.set_auto_pipeline),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(16.dp),
                )
            }
            SwitchRow(
                title = stringResource(R.string.set_auto_transcribe),
                supporting = stringResource(R.string.set_auto_transcribe_desc),
                checked = s.autoTranscribe,
                onCheckedChange = { value -> vm.update { it.copy(autoTranscribe = value) } },
            )
            SwitchRow(
                title = stringResource(R.string.set_auto_summarize),
                supporting = stringResource(R.string.set_auto_summarize_desc),
                checked = s.autoSummarize,
                onCheckedChange = { value -> vm.update { it.copy(autoSummarize = value) } },
            )
            SwitchRow(
                title = stringResource(R.string.set_subtitle_title),
                supporting = stringResource(R.string.set_subtitle_desc),
                checked = s.autoSubtitle,
                onCheckedChange = { value -> vm.update { it.copy(autoSubtitle = value) } },
            )
            SwitchRow(
                title = stringResource(R.string.set_auto_notify),
                supporting = stringResource(R.string.set_auto_notify_desc),
                checked = s.notifyOnDone,
                onCheckedChange = { value -> vm.update { it.copy(notifyOnDone = value) } },
            )
            HelperText(stringResource(R.string.set_auto_manual_hint))
        }
    }
}
