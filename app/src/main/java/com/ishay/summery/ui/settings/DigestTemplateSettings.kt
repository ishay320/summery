package com.ishay.summery.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.ishay.summery.R
import com.ishay.summery.domain.DigestKind
import com.ishay.summery.domain.defaultDigestTemplate

internal fun digestTemplateTitle(kind: DigestKind): Int = when (kind) {
    DigestKind.DAY -> R.string.digest_template_day
    DigestKind.PERSON -> R.string.digest_template_person
}

/** Edits the user's part of the digest prompt; citation and task-line rules are added by the app. */
@Composable
fun DigestTemplateScreen(kind: DigestKind, onClose: () -> Unit) {
    val vm: PresetsViewModel = hiltViewModel()
    val title = stringResource(digestTemplateTitle(kind))
    val loaded by produceState<String?>(null, kind) { value = vm.digestTemplate(kind) }
    val initial = loaded
    if (initial == null) {
        SettingsScaffold(title, onClose) { LoadingBox() }
        return
    }

    var text by rememberSaveable(kind) { mutableStateOf(initial) }
    var confirmDiscard by remember { mutableStateOf(false) }
    val canSave = text.isNotBlank()
    val save = { vm.saveDigestTemplate(kind, text, onClose) }

    fun attemptClose() {
        if (text != initial) confirmDiscard = true else onClose()
    }

    BackHandler { attemptClose() }

    SettingsScaffold(
        title = title,
        onBack = ::attemptClose,
        actions = { TextButton(enabled = canSave, onClick = save) { Text(stringResource(R.string.set_save)) } },
    ) {
        ScrollColumn {
            HelperText(stringResource(R.string.digest_template_help))
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(stringResource(R.string.set_preset_prompt)) },
                minLines = 12,
                textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Content),
                modifier = FieldModifier,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                // Only fills the field, so it can still be undone by leaving without saving.
                OutlinedButton(
                    enabled = text != defaultDigestTemplate(kind),
                    onClick = { text = defaultDigestTemplate(kind) },
                ) { Text(stringResource(R.string.set_preset_reset)) }
            }
        }
    }

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            text = { Text(stringResource(R.string.digest_template_discard)) },
            confirmButton = {
                TextButton(onClick = onClose) { Text(stringResource(R.string.digest_template_discard_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscard = false }) { Text(stringResource(R.string.digest_cancel)) }
            },
        )
    }
}
