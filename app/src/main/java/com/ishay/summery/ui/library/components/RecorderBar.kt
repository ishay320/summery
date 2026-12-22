package com.ishay.summery.ui.library.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ishay.summery.R
import com.ishay.summery.domain.LiveTranscriptState
import com.ishay.summery.domain.PromptPreset
import com.ishay.summery.domain.RecorderState

@Composable
fun RecorderBar(
    state: RecorderState,
    live: LiveTranscriptState,
    importing: Boolean,
    showImport: Boolean,
    onRecord: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onImport: () -> Unit,
    presets: List<PromptPreset>,
    selectedPresetId: String?,
    defaultPresetId: String,
    onSelectPreset: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(modifier = modifier.fillMaxWidth(), tonalElevation = 3.dp, shadowElevation = 6.dp) {
        Box(
            modifier = Modifier
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val recording = state is RecorderState.Recording
                // Not recording but still active = the live transcriber is flushing the last window.
                if (live.active && !recording) LiveTranscriptPanel(live, finishing = true)
                when (state) {
                    is RecorderState.Recording -> {
                        RecordingControls(state, onPause, onResume, onStop)
                        if (live.active) LiveTranscriptPanel(live, finishing = false)
                    }
                    else -> IdleControls(
                        importing = importing,
                        showImport = showImport,
                        presets = presets,
                        selectedPresetId = selectedPresetId,
                        defaultPresetId = defaultPresetId,
                        onRecord = onRecord,
                        onImport = onImport,
                        onSelectPreset = onSelectPreset,
                    )
                }
            }
        }
    }
}

@Composable
private fun IdleControls(
    importing: Boolean,
    showImport: Boolean,
    presets: List<PromptPreset>,
    selectedPresetId: String?,
    defaultPresetId: String,
    onRecord: () -> Unit,
    onImport: () -> Unit,
    onSelectPreset: (String?) -> Unit,
) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (showImport) {
                TextButton(onClick = onImport, enabled = !importing) {
                    Icon(LibraryIcons.FileUpload, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.lib_import))
                }
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            FilledIconButton(onClick = onRecord, modifier = Modifier.size(72.dp)) {
                Icon(
                    LibraryIcons.Mic,
                    contentDescription = stringResource(R.string.lib_record),
                    modifier = Modifier.size(36.dp),
                )
            }
            Text(
                stringResource(R.string.lib_record),
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            if (presets.isNotEmpty()) {
                TemplatePicker(presets, selectedPresetId, defaultPresetId, onSelectPreset)
            }
        }
    }
}

@Composable
private fun TemplatePicker(
    presets: List<PromptPreset>,
    selectedPresetId: String?,
    defaultPresetId: String,
    onSelectPreset: (String?) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val effectiveId = selectedPresetId ?: defaultPresetId
    val effectiveName = presets.firstOrNull { it.id == effectiveId }?.name ?: stringResource(R.string.rectpl_default)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        TextButton(onClick = { open = true }) {
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
            Spacer(Modifier.width(2.dp))
            Text(
                effectiveName,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = {
                    Text(
                        stringResource(R.string.rectpl_default),
                        fontWeight = if (selectedPresetId == null) FontWeight.Bold else null,
                    )
                },
                leadingIcon = if (selectedPresetId == null) {
                    { Icon(Icons.Filled.Check, contentDescription = null) }
                } else null,
                onClick = {
                    onSelectPreset(null)
                    open = false
                },
            )
            presets.forEach { preset ->
                val selected = preset.id == selectedPresetId
                DropdownMenuItem(
                    text = {
                        Text(preset.name, fontWeight = if (selected) FontWeight.Bold else null)
                    },
                    leadingIcon = if (selected) {
                        { Icon(Icons.Filled.Check, contentDescription = null) }
                    } else null,
                    onClick = {
                        onSelectPreset(preset.id)
                        open = false
                    },
                )
            }
        }
    }
}

@Composable
private fun RecordingControls(
    state: RecorderState.Recording,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        PulsingDot(active = !state.paused)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = formatDuration(state.elapsedMs),
                style = MaterialTheme.typography.headlineMedium.copy(
                    fontFeatureSettings = "tnum",
                ),
            )
            Text(
                text = stringResource(if (state.paused) R.string.lib_paused else R.string.lib_recording),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        FilledTonalIconButton(
            onClick = if (state.paused) onResume else onPause,
            modifier = Modifier.size(56.dp),
        ) {
            Icon(
                imageVector = if (state.paused) Icons.Filled.PlayArrow else LibraryIcons.Pause,
                contentDescription = stringResource(if (state.paused) R.string.lib_resume else R.string.lib_pause),
                modifier = Modifier.size(28.dp),
            )
        }
        FilledIconButton(
            onClick = onStop,
            modifier = Modifier.size(64.dp),
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = MaterialTheme.colorScheme.error,
                contentColor = MaterialTheme.colorScheme.onError,
            ),
        ) {
            Icon(
                LibraryIcons.Stop,
                contentDescription = stringResource(R.string.lib_stop),
                modifier = Modifier.size(32.dp),
            )
        }
    }
}

@Composable
private fun PulsingDot(active: Boolean) {
    val transition = rememberInfiniteTransition(label = "recordingPulse")
    val pulse by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 800, easing = LinearEasing), RepeatMode.Reverse),
        label = "recordingPulseAlpha",
    )
    Box(
        modifier = Modifier
            .size(16.dp)
            .alpha(if (active) pulse else 0.4f)
            .background(MaterialTheme.colorScheme.error, CircleShape),
    )
}
