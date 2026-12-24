package com.ishay.summery.ui.tasks

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.CircleShape
import com.ishay.summery.R
import com.ishay.summery.domain.VoiceCommandState
import com.ishay.summery.ui.app.Permissions
import kotlinx.coroutines.delay

private const val DONE_VISIBLE_MS = 6_000L

/**
 * Hold to talk. The first press without RECORD_AUDIO only asks for it; capture starts on a later press.
 * A gesture cancelled by the system (e.g. scrolling away) cancels the capture instead of sending it.
 */
@Composable
fun PushToTalkButton(
    state: VoiceCommandState,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    onUndo: () -> Unit,
    onPermissionDenied: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val onStartNow by rememberUpdatedState(onStart)
    val onStopNow by rememberUpdatedState(onStop)
    val onCancelNow by rememberUpdatedState(onCancel)
    val onDismissNow by rememberUpdatedState(onDismiss)
    val onPermissionDeniedNow by rememberUpdatedState(onPermissionDenied)

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) onPermissionDeniedNow()
    }

    // The card keeps its last content while it animates out after the state goes Idle.
    var shown by remember { mutableStateOf(state) }
    LaunchedEffect(state) {
        if (state !is VoiceCommandState.Idle) shown = state
    }
    LaunchedEffect(state) {
        if (state is VoiceCommandState.Done) {
            delay(DONE_VISIBLE_MS)
            onDismissNow()
        }
    }

    val listening = state is VoiceCommandState.Listening
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AnimatedVisibility(
            visible = state !is VoiceCommandState.Idle,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            VoiceCard(state = shown, onUndo = onUndo, onDismiss = onDismissNow)
        }
        val label = stringResource(R.string.taskui_voice_hold)
        Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            if (listening) PulseRing()
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(
                        if (listening) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    )
                    .semantics {
                        role = Role.Button
                        contentDescription = label
                    }
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onPress = {
                                if (Permissions.hasRecordAudio(context)) {
                                    onStartNow()
                                    if (tryAwaitRelease()) onStopNow() else onCancelNow()
                                } else {
                                    micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            },
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.Mic,
                    contentDescription = null,
                    tint = if (listening) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
        // Idle shows no caption, to leave the height to the list; the button's content description still says "hold to talk".
        if (listening) {
            Text(
                stringResource(R.string.taskui_voice_release),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun PulseRing() {
    val transition = rememberInfiniteTransition(label = "talkPulse")
    val scale by transition.animateFloat(
        initialValue = 1f,
        targetValue = 1.5f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 900), RepeatMode.Restart),
        label = "talkPulseScale",
    )
    Box(
        modifier = Modifier
            .size(48.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = 1.5f - scale
            }
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.error),
    )
}

@Composable
private fun VoiceCard(state: VoiceCommandState, onUndo: () -> Unit, onDismiss: () -> Unit) {
    val isError = state is VoiceCommandState.Error
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceVariant,
            contentColor = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (state) {
                VoiceCommandState.Idle -> Unit
                is VoiceCommandState.Listening -> {
                    Text(
                        stringResource(R.string.taskui_voice_listening, (state.elapsedMs / 1000).toInt()),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        stringResource(R.string.taskui_voice_release),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                VoiceCommandState.Transcribing -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(
                        stringResource(R.string.taskui_voice_transcribing),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                is VoiceCommandState.Thinking -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text(
                            stringResource(R.string.taskui_voice_thinking),
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                    HeardLine(state.heard)
                }
                is VoiceCommandState.Done -> {
                    HeardLine(state.heard)
                    Text(state.outcome.summary, style = MaterialTheme.typography.titleMedium)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        if (state.outcome.canUndo) {
                            TextButton(onClick = onUndo) { Text(stringResource(R.string.taskui_voice_undo)) }
                        }
                        TextButton(onClick = onDismiss) { Text(stringResource(R.string.taskui_voice_dismiss)) }
                    }
                }
                is VoiceCommandState.Error -> {
                    Text(state.message, style = MaterialTheme.typography.bodyLarge)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = onDismiss) { Text(stringResource(R.string.taskui_voice_dismiss)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun HeardLine(heard: String) {
    if (heard.isBlank()) return
    Text(
        stringResource(R.string.taskui_voice_heard, heard),
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.fillMaxWidth(),
    )
}
