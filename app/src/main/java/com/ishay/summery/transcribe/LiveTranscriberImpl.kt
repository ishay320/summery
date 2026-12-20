package com.ishay.summery.transcribe

import android.os.SystemClock
import android.util.Log
import com.ishay.summery.diarize.LiveSpeakerEvent
import com.ishay.summery.diarize.LiveSpeakerSession
import com.ishay.summery.diarize.LiveSpeakerTracker
import com.ishay.summery.domain.DiarizationSettings
import com.ishay.summery.domain.LiveTranscriber
import com.ishay.summery.domain.LiveTranscriptState
import com.ishay.summery.domain.ModelManager
import com.ishay.summery.domain.RecordingRepository
import com.ishay.summery.domain.Segment
import com.ishay.summery.domain.SettingsRepository
import com.ishay.summery.domain.SpeakerRegistry
import com.ishay.summery.domain.StageStatus
import com.ishay.summery.domain.TranscriptRepository
import com.ishay.summery.domain.TranscriptionEngine
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineStream
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/**
 * Streaming Zipformer transcription driven by the recorder. [feed] only copies samples into a bounded [LiveQueue];
 * a single worker thread owns the recognizer (created on that thread, so [start] returns quickly), decodes, and cuts
 * utterances on sherpa endpoints, on [pause] and on dropped-audio gaps. Segments are persisted once, in [finish].
 * Speaker labels come from [LiveSpeakerSession] on its own worker and never block the recognizer.
 */
@Singleton
class LiveTranscriberImpl @Inject constructor(
    private val settings: SettingsRepository,
    private val models: ModelManager,
    private val transcripts: TranscriptRepository,
    private val recordings: RecordingRepository,
    private val registry: SpeakerRegistry,
) : LiveTranscriber {

    private val _state = MutableStateFlow(LiveTranscriptState())
    override val state: StateFlow<LiveTranscriptState> = _state.asStateFlow()

    @Volatile private var session: Session? = null

    @Synchronized
    override fun start(): Boolean {
        session?.let {
            Log.w(TAG, "start() while a session is active: aborting the old one")
            it.abort()
            session = null
        }
        val s = runBlocking { settings.current() }
        val reason = when {
            !s.liveTranscribe -> "live transcription is off"
            s.transcriptionEngine != TranscriptionEngine.ZIPFORMER_HE -> "engine is ${s.transcriptionEngine}, not ZIPFORMER_HE"
            s.zipformerModelId == null -> "no Zipformer model selected"
            else -> null
        }
        if (reason != null) {
            Log.i(TAG, "Live transcription unavailable: $reason")
            return false
        }
        val modelId = s.zipformerModelId!!
        val dir = runBlocking { models.pathOf(modelId) }?.let { File(it) }
        if (dir == null || !ZipformerEngine.filesPresent(dir)) {
            Log.i(TAG, "Live transcription unavailable: Zipformer model files missing")
            return false
        }
        val created = Session(dir, modelId)
        created.speakers = startSpeakers(s.diarization) { events -> created.onSpeakerEvents(events) }
        session = created
        _state.value = LiveTranscriptState(active = true)
        created.thread.start()
        Log.i(TAG, "Live session started (model $modelId, $LIVE_THREADS threads)")
        return true
    }

    override fun feed(pcm: FloatArray, length: Int) {
        val s = session ?: return
        if (length <= 0 || s.failure != null) return
        s.speakers?.feed(pcm, length)
        val dropped = s.queue.offerData(pcm, length)
        if (dropped > 0) Log.w(TAG, "Recognizer is >30 s behind: dropped ${dropped / 16} ms of audio (timeline kept)")
    }

    override fun pause() {
        session?.queue?.offerControl(LiveKind.PAUSE)
    }

    override fun resume() {
        // The recorder simply feeds again; the timeline only counts fed audio.
    }

    override fun abort() {
        val s = session ?: return
        session = null
        s.abort()
        _state.value = LiveTranscriptState()
        Log.i(TAG, "Live session aborted")
    }

    override suspend fun finish(recordingId: Long): Boolean {
        val s = session ?: return false
        session = null
        try {
            s.queue.offerControl(LiveKind.FINISH)
            val joined = withContext(Dispatchers.IO) {
                s.thread.join(JOIN_TIMEOUT_MS)
                !s.thread.isAlive
            }
            if (!joined) {
                Log.e(TAG, "Recognizer thread did not finish within ${JOIN_TIMEOUT_MS}ms; falling back to offline")
                s.queue.abort()
                s.speakers?.abort()
                return false
            }
            s.failure?.let {
                Log.e(TAG, "Live session had failed: ${it.message}", it)
                s.speakers?.abort()
                return false
            }
            val speakerFinal = s.speakers?.let { sp -> withContext(Dispatchers.IO) { sp.finish() } }
            val byStart = speakerFinal?.speakerBySegmentStart
            val segments = synchronized(s.segments) { s.segments.toList() }.map { seg ->
                if (byStart == null) seg else seg.copy(speaker = byStart[seg.startMs])
            }
            transcripts.appendSegments(recordingId, s.modelId, LANGUAGE, segments)
            if (speakerFinal != null) assignSpeakers(recordingId, speakerFinal)
            recordings.setTranscriptStatus(recordingId, StageStatus.DONE, 1f, null)
            val audioSec = s.timeline.fedSamples / 16_000.0
            Log.i(
                "LiveAsr",
                "audio=${"%.1f".format(audioSec)}s decode=${"%.1f".format(s.decodeNanos / 1e9)}s " +
                    "rtf=${"%.3f".format(if (audioSec > 0) s.decodeNanos / 1e9 / audioSec else 0.0)} segments=${segments.size}",
            )
            return true
        } catch (e: Exception) {
            Log.e(TAG, "Finishing live transcript failed", e)
            return false
        } finally {
            _state.value = LiveTranscriptState()
        }
    }

    /** Live speaker labels need diarization on and the embedding model installed; otherwise the transcript stays unlabelled. */
    private fun startSpeakers(
        d: DiarizationSettings,
        onUpdate: (List<LiveSpeakerEvent>) -> Unit,
    ): LiveSpeakerSession? {
        if (!d.enabled) return null
        val modelId = d.embeddingModelId ?: return null
        val modelPath = runBlocking { models.pathOf(modelId) }?.takeIf { File(it).isFile } ?: return null
        val profiles = try {
            runBlocking { registry.namedProfiles() }
        } catch (e: Exception) {
            Log.e(TAG, "Loading enrolled voices failed; live speaker labels are off", e)
            return null
        }
        return LiveSpeakerSession(modelPath, profiles = profiles, onUpdate = onUpdate)
    }

    /** Links the recording's live clusters to enrolled people. A failure here must not lose the transcript. */
    private suspend fun assignSpeakers(recordingId: Long, live: LiveSpeakerTracker.Final) {
        try {
            registry.assign(recordingId, live.centroids, live.seconds)
        } catch (e: Exception) {
            Log.e(TAG, "Linking live speakers to enrolled voices failed", e)
        }
    }

    private inner class Session(private val dir: File, val modelId: String) {
        val queue = LiveQueue(MAX_BACKLOG_SAMPLES)
        val timeline = LiveTimeline()
        val segments = ArrayList<Segment>()
        val thread = Thread(null, { run() }, "summery-live-asr")
        var speakers: LiveSpeakerSession? = null

        @Volatile var failure: Throwable? = null
        @Volatile var decodeNanos = 0L

        private val filter = SegmentFilter()
        private val tailPad = FloatArray(ZipformerEngine.TAIL_PAD_SAMPLES)
        private var recognizer: OnlineRecognizer? = null
        private var stream: OnlineStream? = null
        private var lastPartialAt = 0L
        private var lastPartial = ""

        fun abort() {
            queue.abort()
            speakers?.abort()
        }

        private fun run() {
            try {
                val rec = ZipformerEngine.createRecognizer(dir, LIVE_THREADS, endpointDetection = true)
                recognizer = rec
                stream = rec.createStream("")
                loop(rec)
            } catch (e: Throwable) {
                failure = e
                Log.e(TAG, "Live recognizer failed", e)
                _state.value = LiveTranscriptState()
            } finally {
                runCatching { stream?.release() }
                runCatching { recognizer?.release() }
                stream = null
                recognizer = null
            }
        }

        private fun loop(rec: OnlineRecognizer) {
            while (true) {
                val item = queue.take()
                when (item.kind) {
                    LiveKind.DATA -> feedData(rec, item.data!!, item.length)
                    LiveKind.GAP -> {
                        flushUtterance(rec)
                        timeline.gap(item.length)
                    }
                    LiveKind.PAUSE -> flushUtterance(rec)
                    LiveKind.FINISH -> {
                        flushUtterance(rec)
                        return
                    }
                    LiveKind.ABORT -> return
                }
            }
        }

        private fun feedData(rec: OnlineRecognizer, data: FloatArray, length: Int) {
            val st = stream!!
            val t0 = System.nanoTime()
            timeline.fed(length)
            st.acceptWaveform(if (data.size == length) data else data.copyOf(length), ZipformerEngine.SAMPLE_RATE)
            while (rec.isReady(st)) rec.decode(st)
            if (rec.isEndpoint(st)) {
                takeUtterance(rec, st)
                rec.reset(st)
                timeline.streamRestarted()
                publishPartial("")
            } else {
                val now = SystemClock.elapsedRealtime()
                if (now - lastPartialAt >= PARTIAL_INTERVAL_MS) {
                    lastPartialAt = now
                    publishPartial(rec.getResult(st).text.trim())
                }
            }
            decodeNanos += System.nanoTime() - t0
        }

        /** Ends the current utterance (pause/gap/finish): pads, drains, takes the text and starts a fresh stream. */
        private fun flushUtterance(rec: OnlineRecognizer) {
            val st = stream!!
            val t0 = System.nanoTime()
            st.acceptWaveform(tailPad, ZipformerEngine.SAMPLE_RATE)
            st.inputFinished()
            while (rec.isReady(st)) rec.decode(st)
            takeUtterance(rec, st)
            st.release()
            stream = rec.createStream("")
            timeline.streamRestarted()
            publishPartial("")
            decodeNanos += System.nanoTime() - t0
        }

        private fun takeUtterance(rec: OnlineRecognizer, st: OnlineStream) {
            val r = rec.getResult(st)
            if (r.text.isBlank()) return
            val out = TokenSegmenter.split(r.tokens.asList(), r.timestamps, r.text, timeline.streamStartMs, timeline.fedMs)
            val accepted = out.mapNotNull { seg -> if (filter.accept(seg.text)) seg.copy(text = seg.text.trim()) else null }
            if (accepted.isEmpty()) return
            synchronized(segments) { segments.addAll(accepted) }
            if (session === this@Session) _state.update { it.copy(lines = it.lines + accepted) }
            speakers?.let { sp -> accepted.forEach { sp.onSegment(it) } }
        }

        private fun publishPartial(text: String) {
            if (text == lastPartial) return
            lastPartial = text
            if (session === this@Session) _state.update { it.copy(partial = text) }
        }

        /** Speaker worker callback: labels and cuts update the persisted segments and, while this session is current, the UI. */
        fun onSpeakerEvents(events: List<LiveSpeakerEvent>) {
            val names = events.filterIsInstance<LiveSpeakerEvent.Labels>().lastOrNull()?.names
            synchronized(segments) {
                val updated = segments.withSpeakerEvents(events)
                segments.clear()
                segments.addAll(updated)
            }
            if (session === this@Session) {
                _state.update { st ->
                    st.copy(
                        lines = st.lines.withSpeakerEvents(events),
                        speakerNames = names ?: st.speakerNames,
                    )
                }
            }
        }
    }

    private companion object {
        const val TAG = "LiveAsr"
        const val LANGUAGE = "he"
        const val LIVE_THREADS = 2
        const val JOIN_TIMEOUT_MS = 30_000L
        const val PARTIAL_INTERVAL_MS = 250L
        const val MAX_BACKLOG_SAMPLES = 30 * 16_000
    }
}

/** Applies live speaker events in order: label revisions by segment start, and a split replaces its segment by the pieces. */
private fun List<Segment>.withSpeakerEvents(events: List<LiveSpeakerEvent>): List<Segment> {
    var out = this
    for (e in events) {
        out = when (e) {
            is LiveSpeakerEvent.Labels -> {
                val bySegment = e.updates.associate { it.segmentStartMs to it.speaker }
                if (bySegment.isEmpty()) {
                    out
                } else {
                    out.map { seg -> bySegment[seg.startMs]?.let { seg.copy(speaker = it) } ?: seg }
                }
            }
            is LiveSpeakerEvent.Split -> {
                val at = out.indexOfFirst { it.startMs == e.segmentStartMs }
                if (at < 0) out else out.subList(0, at) + e.pieces + out.subList(at + 1, out.size)
            }
        }
    }
    return out
}
