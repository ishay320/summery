package com.ishay.summery.ui.quickrec

import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ishay.summery.R
import com.ishay.summery.domain.VoiceCommandController
import com.ishay.summery.domain.VoiceCommandState
import com.ishay.summery.ui.app.Permissions
import com.ishay.summery.ui.app.theme.SummeryTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.delay

private const val AUTO_CLOSE_MS = 4_000L
private const val STOP_ENABLE_MS = 500L

/**
 * Floating "quick voice task" popup: shown over the current app, records one voice command and closes itself.
 * Uses the shared [VoiceCommandController] singleton; never leaves it in Done/Error when it finishes.
 */
@AndroidEntryPoint
class QuickRecordActivity : ComponentActivity() {

    @Inject
    lateinit var voice: VoiceCommandController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            SummeryTheme {
                QuickRecordScreen(voice = voice, onClose = ::closePopup)
            }
        }
    }

    override fun onStop() {
        super.onStop()
        // Leaving the screen ends the capture; a pending Idle state (e.g. permission dialog) must not close us.
        if (!isChangingConfigurations && voice.state.value !is VoiceCommandState.Idle) closePopup()
    }

    /** Cancels an active capture or dismisses a finished result, then closes the popup. */
    private fun closePopup() {
        when (voice.state.value) {
            is VoiceCommandState.Listening -> voice.cancel()
            is VoiceCommandState.Done, is VoiceCommandState.Error -> voice.dismiss()
            else -> Unit
        }
        finish()
    }

    companion object {
        // Must match res/xml/shortcuts.xml.
        const val ACTION = "com.ishay.summery.action.QUICK_VOICE_POPUP"
    }
}

@Composable
private fun QuickRecordScreen(voice: VoiceCommandController, onClose: () -> Unit) {
    val context = LocalContext.current
    val state by voice.state.collectAsState()
    var granted by rememberSaveable { mutableStateOf(Permissions.hasRecordAudio(context)) }
    var denied by rememberSaveable { mutableStateOf(false) }
    var started by rememberSaveable { mutableStateOf(false) }

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        denied = !ok
    }
    LaunchedEffect(Unit) {
        if (!granted && !denied) micLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    // Once per popup: rotation restores [started] so the capture is not restarted.
    LaunchedEffect(granted) {
        if (granted && !started) {
            started = true
            val previous = voice.state.value
            if (previous is VoiceCommandState.Done || previous is VoiceCommandState.Error) voice.dismiss()
            voice.startListening()
        }
    }

    // Idle right after start is just the controller not having published Listening yet; only an Idle that follows
    // real activity means the capture was discarded (too short) or undone.
    var seenActive by remember { mutableStateOf(false) }
    LaunchedEffect(state, started) {
        if (!started) return@LaunchedEffect
        if (state is VoiceCommandState.Listening) seenActive = true
        else if (state is VoiceCommandState.Idle && seenActive) onClose()
    }

    LaunchedEffect(state) {
        if (state is VoiceCommandState.Done) {
            delay(AUTO_CLOSE_MS)
            onClose()
        }
    }

    val processing = state is VoiceCommandState.Transcribing || state is VoiceCommandState.Thinking
    val tapOutside = remember { MutableInteractionSource() }
    val tapCard = remember { MutableInteractionSource() }

    BackHandler {
        if (!processing) onClose()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.5f))
            .clickable(interactionSource = tapOutside, indication = null) {
                if (!processing) onClose()
            },
        contentAlignment = Alignment.Center,
    ) {
        Card(
            modifier = Modifier
                .width(320.dp)
                .clickable(interactionSource = tapCard, indication = null) {},
            shape = RoundedCornerShape(24.dp),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when {
                    denied -> {
                        Text(stringResource(R.string.quickrec_mic_denied), style = MaterialTheme.typography.bodyLarge)
                        CloseRow(onClose)
                    }
                    else -> when (val s = state) {
                        is VoiceCommandState.Idle -> CircularProgressIndicator()
                        is VoiceCommandState.Listening -> ListeningContent(
                            elapsedMs = s.elapsedMs,
                            onStop = voice::stopAndProcess,
                        )
                        is VoiceCommandState.Transcribing -> {
                            CircularProgressIndicator()
                            Text(stringResource(R.string.quickrec_transcribing), style = MaterialTheme.typography.bodyLarge)
                        }
                        is VoiceCommandState.Thinking -> {
                            CircularProgressIndicator()
                            HeardLine(s.heard)
                            Text(stringResource(R.string.quickrec_thinking), style = MaterialTheme.typography.bodyLarge)
                        }
                        is VoiceCommandState.Done -> {
                            HeardLine(s.heard)
                            Text(s.outcome.summary, style = MaterialTheme.typography.titleMedium)
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                if (s.outcome.canUndo) {
                                    TextButton(onClick = {
                                        voice.undoLast()
                                        onClose()
                                    }) { Text(stringResource(R.string.quickrec_undo)) }
                                }
                                TextButton(onClick = onClose) { Text(stringResource(R.string.quickrec_close)) }
                            }
                        }
                        is VoiceCommandState.Error -> {
                            Text(s.message, style = MaterialTheme.typography.bodyLarge)
                            CloseRow(onClose)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ListeningContent(elapsedMs: Long, onStop: () -> Unit) {
    // The controller treats presses under ~400 ms as cancel, so Stop only becomes active after a short delay.
    var stopEnabled by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(STOP_ENABLE_MS)
        stopEnabled = true
    }
    PulsingMic()
    Text(
        stringResource(R.string.quickrec_listening, (elapsedMs / 1000).toInt()),
        style = MaterialTheme.typography.titleMedium,
    )
    Button(
        onClick = onStop,
        enabled = stopEnabled,
        modifier = Modifier.fillMaxWidth().height(56.dp),
    ) { Text(stringResource(R.string.quickrec_stop), style = MaterialTheme.typography.titleMedium) }
}

@Composable
private fun PulsingMic() {
    val transition = rememberInfiniteTransition(label = "quickrecPulse")
    val scale by transition.animateFloat(
        initialValue = 1f,
        targetValue = 1.4f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 900), RepeatMode.Restart),
        label = "quickrecPulseScale",
    )
    Box(modifier = Modifier.size(88.dp), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .size(72.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    alpha = 1.4f - scale
                }
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.error),
        )
        Box(
            modifier = Modifier
                .size(72.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.error),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Mic, contentDescription = null, tint = MaterialTheme.colorScheme.onError)
        }
    }
}

@Composable
private fun HeardLine(heard: String) {
    if (heard.isBlank()) return
    Text(
        stringResource(R.string.quickrec_heard, heard),
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun CloseRow(onClose: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        TextButton(onClick = onClose) { Text(stringResource(R.string.quickrec_close)) }
    }
}
