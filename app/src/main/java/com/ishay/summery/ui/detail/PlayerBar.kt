package com.ishay.summery.ui.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SliderDefaults
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ishay.summery.R
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

private val SPEEDS = listOf(1f, 1.25f, 1.5f, 2f)

/** Persistent bottom bar. Media controls are always laid out LTR, as on every audio player. */
@Composable
fun PlayerBar(
    playerState: StateFlow<PlayerUiState>,
    onTogglePlay: () -> Unit,
    onSeek: (Long) -> Unit,
    onSkip: (Long) -> Unit,
    onSpeed: (Float) -> Unit,
    modifier: Modifier = Modifier,
    /** Start of each part of a merged recording on the timeline; empty for an ordinary recording. */
    partStartsMs: List<Long> = emptyList(),
) {
    val state by playerState.collectAsStateWithLifecycle()
    Surface(tonalElevation = 3.dp, shadowElevation = 6.dp, modifier = modifier.fillMaxWidth()) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            if (state.failed) {
                Text(
                    text = stringResource(R.string.detail_audio_error),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .navigationBarsPadding()
                        .padding(16.dp),
                )
            } else {
                PlayerControls(state, onTogglePlay, onSeek, onSkip, onSpeed, partStartsMs)
            }
        }
    }
}

/** Numbered dot on the timeline where part [number] of a merged recording starts; [fraction] of the track width. */
@Composable
private fun BoxScope.PartDot(number: Int, fraction: Float) {
    Box(
        modifier = Modifier
            .align(BiasAlignment(2 * fraction - 1, 0f))
            .size(14.dp)
            .background(MaterialTheme.colorScheme.tertiary, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = number.toString(),
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, lineHeight = 9.sp),
            color = MaterialTheme.colorScheme.onTertiary,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlayerControls(
    state: PlayerUiState,
    onTogglePlay: () -> Unit,
    onSeek: (Long) -> Unit,
    onSkip: (Long) -> Unit,
    onSpeed: (Float) -> Unit,
    partStartsMs: List<Long>,
) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    val duration = state.durationMs.coerceAtLeast(1)
    val shown = dragging ?: state.positionMs.coerceIn(0, duration).toFloat()
    val withHours = duration >= 3_600_000

    Column(
        Modifier
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = formatTimestamp(shown.toLong(), withHours),
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.width(if (withHours) 56.dp else 44.dp),
            )
            Slider(
                value = shown,
                onValueChange = { dragging = it },
                onValueChangeFinished = {
                    dragging?.let { onSeek(it.toLong()) }
                    dragging = null
                },
                valueRange = 0f..duration.toFloat(),
                modifier = Modifier.weight(1f),
                track = { slider ->
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                        SliderDefaults.Track(slider)
                        partStartsMs.forEachIndexed { index, startMs ->
                            PartDot(index + 1, (startMs.toFloat() / duration).coerceIn(0f, 1f))
                        }
                    }
                },
            )
            Text(
                text = formatTimestamp(duration, withHours),
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.width(if (withHours) 56.dp else 44.dp),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = {
                val next = SPEEDS.firstOrNull { it > state.speed + 0.01f } ?: SPEEDS.first()
                onSpeed(next)
            }) {
                Text(stringResource(R.string.detail_player_speed, speedLabel(state.speed)))
            }
            IconButton(onClick = { onSkip(-10_000) }) {
                Icon(Icons.Filled.Replay10, contentDescription = stringResource(R.string.detail_player_back_10))
            }
            FilledIconButton(onClick = onTogglePlay) {
                Icon(
                    imageVector = if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = stringResource(
                        if (state.isPlaying) R.string.detail_player_pause else R.string.detail_player_play,
                    ),
                )
            }
            IconButton(onClick = { onSkip(10_000) }) {
                Icon(Icons.Filled.Forward10, contentDescription = stringResource(R.string.detail_player_forward_10))
            }
            // Balances the speed button so the play button stays centered.
            Text(text = "", modifier = Modifier.width(56.dp))
        }
    }
}

private fun speedLabel(speed: Float): String =
    if (speed % 1f == 0f) String.format(Locale.US, "%d", speed.toInt()) else String.format(Locale.US, "%.2f", speed).trimEnd('0')
