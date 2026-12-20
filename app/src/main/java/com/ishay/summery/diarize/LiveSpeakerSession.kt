package com.ishay.summery.diarize

import android.util.Log
import com.ishay.summery.domain.Segment
import com.ishay.summery.domain.SpeakerProfile
import com.ishay.summery.transcribe.PCM_SAMPLE_RATE
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.min

/** What the live speaker worker reports to the transcript: label revisions, and segments cut at speaker changes. */
internal sealed interface LiveSpeakerEvent {
    class Labels(val updates: List<LiveSpeakerTracker.Update>, val names: Map<Int, String>) : LiveSpeakerEvent

    /** The segment starting at [segmentStartMs] is replaced by [pieces], in time order, with their speakers. */
    class Split(val segmentStartMs: Long, val pieces: List<Segment>) : LiveSpeakerEvent
}

/** How much work a live segment gets, from how far the worker runs behind the audio clock. */
internal enum class LiveEffort { FULL, HALF, SKIP }

/** Lag above which only every second planned window is embedded, and above which the segment is not embedded. */
internal const val LIVE_HALF_LAG_MS = 12_000L
internal const val LIVE_SKIP_LAG_MS = 25_000L

/** Maps the worker's lag (audio clock minus segment end) to its effort; pure, so the thresholds are unit-testable. */
internal fun liveEffort(lagMs: Long): LiveEffort = when {
    lagMs > LIVE_SKIP_LAG_MS -> LiveEffort.SKIP
    lagMs > LIVE_HALF_LAG_MS -> LiveEffort.HALF
    else -> LiveEffort.FULL
}

/**
 * Live speaker labels for one recording. [feed] runs on the capture thread and only copies samples into a ring buffer.
 * It counts every fed sample, including audio the recognizer later drops as a gap, so segment times index the ring
 * exactly as the recognizer's timeline does. [onSegment] queues a finished utterance; a single worker embeds its windows,
 * passes them to [LiveSpeakerTracker] and reports labels and speaker cuts through [onUpdate]. Labels lag the text by a
 * few seconds and are corrected by later updates.
 */
internal class LiveSpeakerSession(
    private val embeddingModelPath: String,
    private val threads: Int = 1,
    profiles: List<SpeakerProfile>,
    private val onUpdate: (List<LiveSpeakerEvent>) -> Unit,
) {
    private val tracker = LiveSpeakerTracker(profiles)

    private val ring = FloatArray(RING_SAMPLES)
    private val ringLock = Any()
    private var written = 0L // total samples fed; guarded by ringLock

    private val queue = LinkedBlockingQueue<Job>()
    private val done = CountDownLatch(1)
    private val worker = Thread(null, { loop() }, "summery-live-speaker")

    // Worker-only state; [result] is published to [finish] through [done].
    private var extractor: SpeakerEmbeddingExtractor? = null
    private var lastNames: Map<Int, String> = emptyMap()
    private var cutFailureLogged = false
    private var behindLogged = false
    private var segmentCount = 0
    private var embedCount = 0
    private var embedNanos = 0L
    private var result: LiveSpeakerTracker.Final? = null

    @Volatile var failure: Throwable? = null
        private set

    init {
        worker.start()
    }

    fun feed(pcm: FloatArray, length: Int) {
        synchronized(ringLock) {
            var src = 0
            var pos = (written % RING_SAMPLES).toInt()
            var left = length
            while (left > 0) {
                val n = min(left, RING_SAMPLES - pos)
                System.arraycopy(pcm, src, ring, pos, n)
                src += n
                left -= n
                pos = (pos + n) % RING_SAMPLES
            }
            written += length
        }
    }

    fun onSegment(segment: Segment) {
        queue.add(Speech(segment))
    }

    /** Waits for the worker to drain its queue (call off the main thread). Null when there are no labels to keep. */
    fun finish(): LiveSpeakerTracker.Final? {
        queue.add(Finish)
        if (!done.await(FINISH_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
            Log.e(TAG, "Live speaker worker did not finish within ${FINISH_TIMEOUT_MS}ms; dropping live labels")
            abort()
            return null
        }
        return result?.takeIf { failure == null && it.centroids.isNotEmpty() }
    }

    /** Drops queued work; the worker exits after its current job. */
    fun abort() {
        queue.clear()
        queue.add(Abort)
    }

    private fun loop() {
        try {
            while (true) {
                when (val job = queue.take()) {
                    is Speech -> {
                        segmentCount++
                        guarded { handle(job.segment) }
                    }
                    Finish -> {
                        guarded { result = tracker.finish() }
                        logStats()
                        return
                    }
                    Abort -> return
                }
            }
        } finally {
            runCatching { extractor?.release() }
            extractor = null
            done.countDown()
        }
    }

    private inline fun guarded(block: () -> Unit) {
        if (failure != null) return
        try {
            block()
        } catch (e: Throwable) {
            failure = e
            Log.e(TAG, "Live speaker labelling failed; labels are off for this recording", e)
        }
    }

    /**
     * Labels the segment, then cuts it where its windows change speaker. The label revisions come before the cut, so a
     * segment that is cut is first labelled as a whole and then replaced by its pieces.
     */
    private fun handle(segment: Segment) {
        val fedMs = synchronized(ringLock) { written * 1000 / PCM_SAMPLE_RATE }
        val effort = liveEffort(fedMs - segment.endMs)
        if (effort != LiveEffort.FULL && !behindLogged) {
            behindLogged = true
            Log.w(TAG, "live speaker labelling is behind, degrading")
        }
        val planned = plan(segment.startMs, segment.endMs, fedMs)
        val windows = when (effort) {
            LiveEffort.FULL -> planned
            LiveEffort.HALF -> planned.filterIndexed { i, _ -> i % 2 == 0 }
            LiveEffort.SKIP -> emptyList<Window>()
        }
        val starts = ArrayList<Long>()
        val embeddings = ArrayList<FloatArray>()
        val fracs = ArrayList<Float>()
        for (w in windows) {
            val pcm = read(w.startMs * PCM_SAMPLE_RATE / 1000) ?: continue
            val t0 = System.nanoTime()
            embeddings += embed(pcm)
            embedNanos += System.nanoTime() - t0
            embedCount++
            starts += w.startMs
            fracs += w.speechFrac
        }
        val updates = tracker.addSegment(
            segment.startMs,
            segment.endMs,
            starts.toLongArray(),
            embeddings.toTypedArray(),
            fracs.toFloatArray(),
        )
        // Cuts need every window, so a degraded segment stays whole; its label comes from the tracker's nearest rule.
        val pieces = if (effort == LiveEffort.FULL) cutSafely(segment) else null
        val names = tracker.speakerNames()
        val events = ArrayList<LiveSpeakerEvent>(2)
        if (updates.isNotEmpty() || names != lastNames) {
            lastNames = names
            events += LiveSpeakerEvent.Labels(updates, names)
        }
        if (pieces != null) events += LiveSpeakerEvent.Split(segment.startMs, pieces)
        if (events.isNotEmpty()) onUpdate(events)
    }

    /** Cuts [segment] at speaker changes. A failing cut leaves the segment whole (logged once); labelling goes on. */
    private fun cutSafely(segment: Segment): List<Segment>? =
        try {
            tracker.cutAtSpeakerChanges(segment)
        } catch (e: Exception) {
            if (!cutFailureLogged) {
                cutFailureLogged = true
                Log.e(TAG, "Cutting segment ${segment.startMs} at speaker changes failed; it stays unsplit", e)
            }
            null
        }

    private class Window(val startMs: Long, val speechFrac: Float)

    /**
     * Grid windows (absolute multiples of [LIVE_HOP_MS]) that lie fully inside the segment. A segment with none but at
     * least one hop long gets one window centred on it, weighted by how much of the window the segment covers.
     * Shorter segments get no window and are placed by the tracker's nearest rule.
     */
    private fun plan(startMs: Long, endMs: Long, fedMs: Long): List<Window> {
        val out = ArrayList<Window>()
        var g = (startMs + LIVE_HOP_MS - 1) / LIVE_HOP_MS * LIVE_HOP_MS
        while (g + WINDOW_MS <= endMs) {
            out += Window(g, 1f)
            g += LIVE_HOP_MS
        }
        val len = endMs - startMs
        if (out.isEmpty() && len >= LIVE_HOP_MS) {
            val start = ((startMs + endMs) / 2 - WINDOW_MS / 2).coerceIn(0L, maxOf(0L, fedMs - WINDOW_MS))
            out += Window(start, min(1f, len.toFloat() / WINDOW_MS))
        }
        return out
    }

    /** A [WINDOW_SAMPLES] copy starting at absolute sample [startSample], or null if the ring no longer holds it. */
    private fun read(startSample: Long): FloatArray? {
        synchronized(ringLock) {
            if (startSample < 0 || startSample + WINDOW_SAMPLES > written || startSample < written - RING_SAMPLES) {
                return null
            }
            val out = FloatArray(WINDOW_SAMPLES)
            var src = (startSample % RING_SAMPLES).toInt()
            var dst = 0
            while (dst < WINDOW_SAMPLES) {
                val n = min(WINDOW_SAMPLES - dst, RING_SAMPLES - src)
                System.arraycopy(ring, src, out, dst, n)
                dst += n
                src = (src + n) % RING_SAMPLES
            }
            return out
        }
    }

    private fun embed(pcm: FloatArray): FloatArray {
        val ex = extractor ?: SpeakerEmbeddingExtractor(
            null,
            SpeakerEmbeddingExtractorConfig(model = embeddingModelPath, numThreads = threads, debug = false, provider = PROVIDER),
        ).also { extractor = it }
        val stream = ex.createStream()
        try {
            stream.acceptWaveform(pcm, PCM_SAMPLE_RATE)
            stream.inputFinished()
            check(ex.isReady(stream)) { "Embedding window not ready" }
            return ex.compute(stream)
        } finally {
            stream.release()
        }
    }

    private fun logStats() {
        val msPerEmbedding = if (embedCount > 0) embedNanos / 1e6 / embedCount else 0.0
        Log.i(
            TAG,
            "segments=$segmentCount embeddings=$embedCount embedMs=${"%.0f".format(embedNanos / 1e6)} " +
                "msPerEmbedding=${"%.1f".format(msPerEmbedding)} speakers=${result?.centroids?.size ?: 0}",
        )
    }

    private sealed interface Job
    private class Speech(val segment: Segment) : Job
    private object Finish : Job
    private object Abort : Job

    private companion object {
        const val TAG = "LiveSpk"
        const val PROVIDER = "cpu"
        const val WINDOW_MS = 2_000L
        const val WINDOW_SAMPLES = 2 * PCM_SAMPLE_RATE
        /** 40 s: the recognizer may lag up to 30 s behind capture, plus the segment itself. */
        const val RING_SAMPLES = 40 * PCM_SAMPLE_RATE
        const val FINISH_TIMEOUT_MS = 20_000L
    }
}
