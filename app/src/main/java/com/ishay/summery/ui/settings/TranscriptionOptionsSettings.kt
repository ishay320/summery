package com.ishay.summery.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ishay.summery.R
import com.ishay.summery.domain.TranscriptionEngine

private const val MAX_THREADS = 8

@Composable
fun TranscriptionOptionsScreen(onBack: () -> Unit) {
    val vm: SettingsViewModel = hiltViewModel()
    val settings by vm.settings.collectAsStateWithLifecycle()

    SettingsScaffold(title = stringResource(R.string.set_options_title), onBack = onBack) {
        val s = settings
        if (s == null) {
            LoadingBox()
            return@SettingsScaffold
        }
        ScrollColumn {
            SectionHeader(stringResource(R.string.set_options_language))
            var menuOpen by remember { mutableStateOf(false) }
            DebouncedTextField(
                value = s.language,
                onCommit = { value -> vm.update { it.copy(language = value.trim().ifEmpty { "he" }) } },
                label = stringResource(R.string.set_options_language_field),
                supportingText = stringResource(R.string.set_options_language_help),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None),
                textDirection = TextDirection.Ltr,
                modifier = FieldModifier,
                trailingIcon = {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Filled.ArrowDropDown, contentDescription = stringResource(R.string.set_options_language_pick))
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        LANGUAGES.forEach { (code, nameRes) ->
                            DropdownMenuItem(
                                text = { Text("$code · ${stringResource(nameRes)}") },
                                onClick = {
                                    menuOpen = false
                                    vm.update { it.copy(language = code) }
                                },
                            )
                        }
                    }
                },
            )

            SectionHeader(stringResource(R.string.set_options_threads))
            var sliderValue by remember { mutableFloatStateOf(s.whisperThreads.toFloat()) }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            ) {
                Slider(
                    value = sliderValue,
                    onValueChange = { sliderValue = it },
                    onValueChangeFinished = {
                        val threads = sliderValue.toInt()
                        vm.update { it.copy(whisperThreads = threads) }
                    },
                    valueRange = 0f..MAX_THREADS.toFloat(),
                    steps = MAX_THREADS - 1,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = if (sliderValue.toInt() == 0) {
                        stringResource(R.string.set_options_threads_auto)
                    } else {
                        sliderValue.toInt().toString()
                    },
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(start = 16.dp),
                )
            }
            HelperText(stringResource(R.string.set_options_threads_help))

            val whisperOnly = s.transcriptionEngine == TranscriptionEngine.ZIPFORMER_HE
            if (whisperOnly) {
                HelperText(
                    stringResource(R.string.set_engine_whisper_only),
                    modifier = Modifier.padding(top = 16.dp),
                )
            }
            Column(Modifier.alpha(if (whisperOnly) 0.5f else 1f)) {
                GpuAccelerationGroup(
                    useGpu = s.whisperUseGpu,
                    onUseGpuChange = { value -> vm.update { it.copy(whisperUseGpu = value) } },
                )

                SectionHeader(stringResource(R.string.set_options_glossary))
                DebouncedTextField(
                    value = s.glossary,
                    onCommit = { value -> vm.update { it.copy(glossary = value) } },
                    label = stringResource(R.string.set_options_glossary_field),
                    supportingText = stringResource(R.string.set_options_glossary_help),
                    singleLine = false,
                    minLines = 4,
                    modifier = FieldModifier,
                )
            }

            SectionHeader(stringResource(R.string.set_options_behavior))
            SwitchRow(
                title = stringResource(R.string.set_options_charging),
                supporting = stringResource(R.string.set_options_charging_desc),
                checked = s.transcribeOnlyWhileCharging,
                onCheckedChange = { value -> vm.update { it.copy(transcribeOnlyWhileCharging = value) } },
            )
            SwitchRow(
                title = stringResource(R.string.set_options_delete_audio),
                supporting = stringResource(R.string.set_options_delete_audio_desc),
                checked = s.deleteAudioAfterTranscribe,
                onCheckedChange = { value -> vm.update { it.copy(deleteAudioAfterTranscribe = value) } },
            )
        }
    }
}

private val LANGUAGES = listOf(
    "he" to R.string.set_lang_he,
    "en" to R.string.set_lang_en,
    "ar" to R.string.set_lang_ar,
    "ru" to R.string.set_lang_ru,
    "auto" to R.string.set_lang_auto,
)
