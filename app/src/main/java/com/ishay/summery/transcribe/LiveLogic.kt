package com.ishay.summery.transcribe

import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Timeline bookkeeping for live recognition. Timeline = audio actually fed (+ explicit gaps for dropped audio), in
 * samples at [rate]. Sherpa timestamps are relative to the stream start since the last reset, so [streamStartMs] is the
 * file-timeline position of that start. Pure Kotlin.
 */
class LiveTimeline(private val rate: Int = 16_000) {
    var fedSamples = 0L
        private set
    private var streamBase = 0L

    val fedMs: Long get() = fedSamples * 1000L / rate
    val streamStartMs: Long get() = streamBase * 1000L / rate

    fun fed(samples: Int) {
        fedSamples += samples
    }

    /** The recognizer stream was reset/recreated: the next stream starts at the current position. */
    fun streamRestarted() {
        streamBase = fedSamples
    }

    /** Audio that was dropped (or never fed) but exists on the file timeline. The stream must be restarted. */
    fun gap(samples: Int) {
        fedSamples += samples
        streamBase = fedSamples
    }
}

enum class LiveKind { DATA, GAP, PAUSE, FINISH, ABORT }

class LiveItem(val kind: LiveKind, val data: FloatArray?, val length: Int)

/**
 * Producer/consumer queue between the capture thread and the recognizer thread. [offerData] copies the samples and never
 * blocks on the consumer. When more than [maxSamples] of audio are pending the OLDEST audio is replaced by GAP items
 * (length kept, data freed) so the timeline stays aligned with the recording. Control items are never dropped.
 */
class LiveQueue(private val maxSamples: Int) {
    private val lock = ReentrantLock()
    private val notEmpty = lock.newCondition()
    private val items = ArrayDeque<LiveItem>()
    private var queuedSamples = 0

    /** Returns the number of samples converted to gaps by this call. */
    fun offerData(pcm: FloatArray, length: Int): Int = lock.withLock {
        items.addLast(LiveItem(LiveKind.DATA, pcm.copyOf(length), length))
        queuedSamples += length
        var dropped = 0
        var i = 0
        while (queuedSamples > maxSamples && i < items.size - 1) {
            val old = items[i]
            if (old.kind == LiveKind.DATA) {
                items[i] = LiveItem(LiveKind.GAP, null, old.length)
                queuedSamples -= old.length
                dropped += old.length
            }
            i++
        }
        notEmpty.signal()
        dropped
    }

    fun offerControl(kind: LiveKind) = lock.withLock {
        items.addLast(LiveItem(kind, null, 0))
        notEmpty.signal()
    }

    /** Discards everything pending and makes ABORT the next item. */
    fun abort() = lock.withLock {
        items.clear()
        queuedSamples = 0
        items.addLast(LiveItem(LiveKind.ABORT, null, 0))
        notEmpty.signal()
    }

    fun take(): LiveItem = lock.withLock {
        while (items.isEmpty()) notEmpty.awaitUninterruptibly()
        val item = items.removeFirst()
        if (item.kind == LiveKind.DATA) queuedSamples -= item.length
        item
    }

    fun pendingSamples(): Int = lock.withLock { queuedSamples }
}
