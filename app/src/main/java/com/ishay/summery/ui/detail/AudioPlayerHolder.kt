package com.ishay.summery.ui.detail

import android.content.Context
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

data class PlayerUiState(
    val available: Boolean = false,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val speed: Float = 1f,
    val failed: Boolean = false,
)

/** Owns one ExoPlayer. All methods must be called on the main thread; [scope] must be main-bound. */
class AudioPlayerHolder(
    private val context: Context,
    private val scope: CoroutineScope,
) {
    private var player: ExoPlayer? = null
    private var loadedPath: String? = null
    private var fallbackDurationMs = 0L
    private var ticker: Job? = null
    private var stopAtMs: Long? = null

    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) startTicker() else stopTicker()
            publish()
        }

        override fun onPlaybackStateChanged(playbackState: Int) = publish()

        override fun onPlaybackParametersChanged(playbackParameters: androidx.media3.common.PlaybackParameters) = publish()

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) = publish()

        override fun onPlayerError(error: PlaybackException) = publish()
    }

    fun load(path: String, fallbackDuration: Long) {
        fallbackDurationMs = fallbackDuration
        val existing = player
        if (existing != null && loadedPath == path) {
            publish()
            return
        }
        val p = existing ?: ExoPlayer.Builder(context)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                    .build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
            .also {
                it.addListener(listener)
                player = it
            }
        p.setMediaItem(MediaItem.fromUri(Uri.fromFile(File(path))))
        p.prepare()
        loadedPath = path
        publish()
    }

    fun unload() {
        stopAtMs = null
        stopTicker()
        player?.let {
            it.removeListener(listener)
            it.release()
        }
        player = null
        loadedPath = null
        _state.value = PlayerUiState()
    }

    fun release() = unload()

    fun togglePlay() {
        val p = player ?: return
        if (p.isPlaying) {
            p.pause()
        } else {
            if (p.playbackState == Player.STATE_ENDED) p.seekTo(0)
            p.play()
        }
    }

    fun pause() {
        player?.pause()
    }

    fun seekTo(positionMs: Long) {
        val p = player ?: return
        stopAtMs = null
        p.seekTo(positionMs.coerceAtLeast(0))
        publish()
    }

    /** Plays [startMs]..[endMs] then pauses. */
    fun playRange(startMs: Long, endMs: Long) {
        val p = player ?: return
        p.seekTo(startMs.coerceAtLeast(0))
        stopAtMs = endMs
        p.play()
        publish()
    }

    fun seekAndPlay(positionMs: Long) {
        val p = player ?: return
        stopAtMs = null
        p.seekTo(positionMs.coerceAtLeast(0))
        p.play()
        publish()
    }

    fun skipBy(deltaMs: Long) {
        val p = player ?: return
        val duration = currentDuration(p)
        var target = p.currentPosition + deltaMs
        if (duration > 0) target = target.coerceAtMost(duration)
        seekTo(target)
    }

    fun setSpeed(speed: Float) {
        player?.setPlaybackSpeed(speed)
    }

    private fun currentDuration(p: ExoPlayer): Long =
        p.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: fallbackDurationMs

    private fun publish() {
        val p = player ?: return
        _state.value = PlayerUiState(
            available = true,
            isPlaying = p.isPlaying,
            positionMs = p.currentPosition.coerceAtLeast(0),
            durationMs = currentDuration(p),
            speed = p.playbackParameters.speed,
            failed = p.playerError != null,
        )
    }

    private fun startTicker() {
        if (ticker?.isActive == true) return
        ticker = scope.launch {
            while (isActive) {
                val end = stopAtMs
                val p = player
                if (end != null && p != null && p.currentPosition >= end) {
                    stopAtMs = null
                    p.pause()
                }
                publish()
                delay(if (end != null) 80 else 250)
            }
        }
    }

    private fun stopTicker() {
        ticker?.cancel()
        ticker = null
    }
}
