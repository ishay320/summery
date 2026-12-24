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
    val rangeStartMs: Long? = null,
    val rangeEndMs: Long? = null,
)

/** One playable file. A group plays its parts back to back, each as one segment. */
data class AudioSegment(val path: String, val durationMs: Long)

/** Owns one ExoPlayer. All methods must be called on the main thread; [scope] must be main-bound. */
class AudioPlayerHolder(
    private val context: Context,
    private val scope: CoroutineScope,
) {
    private var player: ExoPlayer? = null
    private var loaded: List<AudioSegment> = emptyList()

    /** Global start offset of each segment in the combined timeline. */
    private var offsetsMs: List<Long> = emptyList()
    private var ticker: Job? = null
    private var stopAtMs: Long? = null
    /** Bounds of the range being played; null when not playing a range. */
    private var activeRange: LongRange? = null

    /** Ranges still to play after the one ending at [stopAtMs]. */
    private val queued = ArrayDeque<LongRange>()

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

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = publish()

        override fun onPlayerError(error: PlaybackException) = publish()
    }

    fun load(segments: List<AudioSegment>) {
        if (segments.isEmpty()) {
            unload()
            return
        }
        val existing = player
        if (existing != null && loaded == segments) {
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
        p.setMediaItems(segments.map { MediaItem.fromUri(Uri.fromFile(File(it.path))) })
        p.prepare()
        loaded = segments
        offsetsMs = segments.runningFold(0L) { acc, s -> acc + s.durationMs }.dropLast(1)
        publish()
    }

    fun unload() {
        clearRanges()
        stopTicker()
        player?.let {
            it.removeListener(listener)
            it.release()
        }
        player = null
        loaded = emptyList()
        offsetsMs = emptyList()
        _state.value = PlayerUiState()
    }

    fun release() = unload()

    fun togglePlay() {
        val p = player ?: return
        if (p.isPlaying) {
            clearRanges()
            p.pause()
        } else {
            if (p.playbackState == Player.STATE_ENDED) seekGlobal(p, 0)
            p.play()
        }
    }

    fun pause() {
        clearRanges()
        player?.pause()
    }

    fun seekTo(positionMs: Long) {
        val p = player ?: return
        clearRanges()
        seekGlobal(p, positionMs)
        publish()
    }

    /** Plays [startMs]..[endMs] then pauses. */
    fun playRange(startMs: Long, endMs: Long) = playRanges(listOf(startMs..endMs))

    /** Plays each of [ranges] (ms, in order), jumping over what lies between them, then pauses. */
    fun playRanges(ranges: List<LongRange>) {
        val p = player ?: return
        val first = ranges.firstOrNull() ?: return
        clearRanges()
        queued.addAll(ranges.subList(1, ranges.size))
        activeRange = first
        seekGlobal(p, first.first)
        stopAtMs = first.last
        p.play()
        publish()
    }

    fun seekAndPlay(positionMs: Long) {
        val p = player ?: return
        clearRanges()
        seekGlobal(p, positionMs)
        p.play()
        publish()
    }

    private fun clearRanges() {
        stopAtMs = null
        queued.clear()
        activeRange = null
    }

    fun skipBy(deltaMs: Long) {
        val p = player ?: return
        val duration = currentDuration(p)
        var target = globalPosition(p) + deltaMs
        if (duration > 0) target = target.coerceAtMost(duration)
        seekTo(target)
    }

    fun setSpeed(speed: Float) {
        player?.setPlaybackSpeed(speed)
    }

    private fun isPlaylist(): Boolean = loaded.size > 1

    private fun currentDuration(p: ExoPlayer): Long =
        if (isPlaylist()) {
            loaded.sumOf { it.durationMs }
        } else {
            p.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: loaded.firstOrNull()?.durationMs ?: 0L
        }

    /** Position on the combined timeline: the segment's offset plus its local position. */
    private fun globalPosition(p: ExoPlayer): Long {
        val local = p.currentPosition.coerceAtLeast(0)
        if (!isPlaylist()) return local
        return offsetsMs.getOrElse(p.currentMediaItemIndex) { 0L } + local
    }

    /** Seeks to [positionMs] on the combined timeline, mapping it into the right segment. */
    private fun seekGlobal(p: ExoPlayer, positionMs: Long) {
        val target = positionMs.coerceAtLeast(0)
        if (!isPlaylist()) {
            p.seekTo(target)
            return
        }
        val index = offsetsMs.indexOfLast { it <= target }.coerceAtLeast(0)
        p.seekTo(index, target - offsetsMs[index])
    }

    private fun publish() {
        val p = player ?: return
        _state.value = PlayerUiState(
            available = true,
            isPlaying = p.isPlaying,
            positionMs = globalPosition(p),
            durationMs = currentDuration(p),
            speed = p.playbackParameters.speed,
            failed = p.playerError != null,
            rangeStartMs = activeRange?.first,
            rangeEndMs = activeRange?.last,
        )
    }

    private fun startTicker() {
        if (ticker?.isActive == true) return
        ticker = scope.launch {
            while (isActive) {
                val end = stopAtMs
                val p = player
                if (end != null && p != null && globalPosition(p) >= end) {
                    val next = queued.removeFirstOrNull()
                    stopAtMs = next?.last
                    activeRange = next
                    if (next == null) p.pause() else seekGlobal(p, next.first)
                }
                publish()
                delay(if (stopAtMs != null) 80 else 250)
            }
        }
    }

    private fun stopTicker() {
        ticker?.cancel()
        ticker = null
    }
}
