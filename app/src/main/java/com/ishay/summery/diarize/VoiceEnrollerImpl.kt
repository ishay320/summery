package com.ishay.summery.diarize

import android.content.Context
import android.util.Log
import com.ishay.summery.R
import com.ishay.summery.domain.EnrollState
import com.ishay.summery.domain.ModelManager
import com.ishay.summery.domain.RecorderController
import com.ishay.summery.domain.RecorderState
import com.ishay.summery.domain.SettingsRepository
import com.ishay.summery.domain.SpeakerRegistry
import com.ishay.summery.domain.VoiceEnroller
import com.ishay.summery.transcribe.PCM_SAMPLE_RATE
import com.ishay.summery.transcribe.PcmCapture
import com.ishay.summery.transcribe.VadSegmenter
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

private const val TAG = "VoiceEnroller"
private const val TARGET_SPEECH_SECONDS = 20
private const val MIN_SPEECH_SECONDS = 5.0
private const val WALL_LIMIT_MS = 90_000L
private const val TICK_MS = 250L
private const val MAX_SAMPLES = PCM_SAMPLE_RATE * 90
private const val CHUNK_SAMPLES = PCM_SAMPLE_RATE * 4
private const val HOP_SAMPLES = PCM_SAMPLE_RATE * 2
private const val MIN_CHUNK_SAMPLES = PCM_SAMPLE_RATE * 2
private const val THREADS = 2
private const val PROVIDER = "cpu"

@Singleton
class VoiceEnrollerImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val recorder: RecorderController,
    private val settings: SettingsRepository,
    private val models: ModelManager,
    private val registry: SpeakerRegistry,
) : VoiceEnroller {

    private val mutableState = MutableStateFlow<EnrollState>(EnrollState.Idle)
    override val state: StateFlow<EnrollState> = mutableState.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()
    /** The session in progress, if any. Guarded by [lock]. */
    private var active: Session? = null

    override fun start(name: String) {
        val session = synchronized(lock) {
            if (active != null) return
            Session(name.trim()).also { active = it }
        }
        scope.launch(Dispatchers.IO) { run(session) }
    }

    override fun cancel() {
        synchronized(lock) {
            val s = active ?: return
            s.discard = true
            stopCapture(s)
            mutableState.value = EnrollState.Idle
        }
    }

    override fun reset() {
        synchronized(lock) {
            if (active == null) mutableState.value = EnrollState.Idle
        }
    }

    private suspend fun run(s: Session) {
        val result = try {
            enrollVoice(s)
        } catch (e: Exception) {
            Log.w(TAG, "enrollment failed", e)
            failed(R.string.ppl_err_generic)
        }
        synchronized(lock) {
            if (active === s) active = null
            if (!s.discard) mutableState.value = result
        }
    }

    private suspend fun enrollVoice(s: Session): EnrollState {
        if (recorder.state.value is RecorderState.Recording) return failed(R.string.ppl_err_recording)
        val modelId = settings.current().diarization.embeddingModelId ?: return failed(R.string.ppl_err_model)
        val modelPath = models.pathOf(modelId) ?: return failed(R.string.ppl_err_model)
        val cap = PcmCapture.start(MAX_SAMPLES) ?: return failed(R.string.ppl_err_mic)
        val attached = synchronized(lock) {
            if (s.discard) {
                false
            } else {
                s.capture = cap
                true
            }
        }
        if (!attached) {
            cap.release()
            return EnrollState.Idle
        }

        val track = SpeechTrack()
        val micOk = try {
            captureSpeech(s, cap, track)
        } finally {
            synchronized(lock) {
                s.capture = null
                cap.release()
            }
        }
        if (s.discard) return EnrollState.Idle
        if (!micOk) return failed(R.string.ppl_err_mic)

        track.finish(cap)
        if (s.discard) return EnrollState.Idle
        val seconds = track.speechSeconds()
        if (seconds < MIN_SPEECH_SECONDS) return failed(R.string.ppl_err_no_speech)

        publish(s, EnrollState.Processing)
        val centroid = embedCentroid(track.concatenated(), modelPath) ?: return failed(R.string.ppl_err_no_speech)
        if (s.discard) return EnrollState.Idle
        return EnrollState.Done(registry.enroll(s.name, centroid, seconds).personId)
    }

    /** Reads the microphone until the target speech, the wall limit, a stop, or a read failure. Returns false on a read failure. */
    private suspend fun captureSpeech(s: Session, cap: PcmCapture, track: SpeechTrack): Boolean = coroutineScope {
        val reader = async(Dispatchers.IO) { cap.readUntilDone() }
        try {
            while (!reader.isCompleted) {
                delay(TICK_MS)
                if (!tick(s, cap, track)) stopCapture(s)
            }
        } finally {
            if (!reader.isCompleted) stopCapture(s)
        }
        reader.await()
    }

    /** Feeds the new audio to the VAD and publishes progress. Returns false when the capture should stop. */
    private fun tick(s: Session, cap: PcmCapture, track: SpeechTrack): Boolean {
        track.feed(cap)
        val seconds = track.speechSeconds()
        publish(s, EnrollState.Recording(seconds.toFloat(), TARGET_SPEECH_SECONDS))
        return seconds < TARGET_SPEECH_SECONDS && cap.elapsedMs() < WALL_LIMIT_MS && !s.discard
    }

    private fun publish(s: Session, st: EnrollState) {
        synchronized(lock) {
            if (active === s && !s.discard) mutableState.value = st
        }
    }

    /** Must be called on the thread that owns the capture reads. Stops the capture once. */
    private fun stopCapture(s: Session) {
        synchronized(lock) {
            val cap = s.capture ?: return
            if (!s.stopped) {
                s.stopped = true
                cap.stop()
            }
        }
    }

    private fun failed(messageRes: Int): EnrollState.Failed = EnrollState.Failed(context.getString(messageRes))

    /** Unit mean of the unit embeddings of the 4 s chunks of [samples], or null when there is no chunk. */
    private fun embedCentroid(samples: FloatArray, modelPath: String): FloatArray? {
        val chunks = chunksOf(samples)
        if (chunks.isEmpty()) return null
        val extractor = SpeakerEmbeddingExtractor(
            null,
            SpeakerEmbeddingExtractorConfig(model = modelPath, numThreads = THREADS, debug = false, provider = PROVIDER),
        )
        try {
            val sum = DoubleArray(extractor.dim())
            for (chunk in chunks) {
                val v = embed(extractor, chunk)
                val norm = norm(v)
                if (norm > 0.0) for (i in sum.indices) sum[i] += v[i] / norm
            }
            val norm = sqrt(sum.sumOf { it * it })
            if (norm == 0.0) return null
            return FloatArray(sum.size) { (sum[it] / norm).toFloat() }
        } finally {
            extractor.release()
        }
    }

    private fun embed(extractor: SpeakerEmbeddingExtractor, chunk: FloatArray): FloatArray {
        val stream = extractor.createStream()
        try {
            stream.acceptWaveform(chunk, PCM_SAMPLE_RATE)
            stream.inputFinished()
            check(extractor.isReady(stream)) { "Embedding chunk not ready" }
            return extractor.compute(stream)
        } finally {
            stream.release()
        }
    }

    private fun norm(v: FloatArray): Double = sqrt(v.sumOf { it.toDouble() * it })

    private class Session(val name: String) {
        @Volatile var capture: PcmCapture? = null
        @Volatile var stopped = false
        @Volatile var discard = false
    }
}

/** Speech samples of one enrollment: the VAD runs on the audio as it arrives; the speech windows are kept for embedding. */
private class SpeechTrack {
    private val windows = ArrayList<FloatArray>()
    private val vad = VadSegmenter(onWindow = { windows += it.samples })
    private var fed = 0

    /** Pushes the samples captured since the last call. */
    fun feed(cap: PcmCapture) {
        val all = cap.samples.toFloats()
        if (all.size <= fed) return
        val delta = all.copyOfRange(fed, all.size)
        vad.push(delta, delta.size)
        fed = all.size
    }

    /** Feeds the rest of the capture and emits the pending speech window. */
    fun finish(cap: PcmCapture) {
        feed(cap)
        vad.flush()
    }

    fun speechSeconds(): Double = vad.speechRatio().toDouble() * fed / PCM_SAMPLE_RATE

    fun concatenated(): FloatArray {
        val out = FloatArray(windows.sumOf { it.size })
        var at = 0
        for (w in windows) {
            w.copyInto(out, at)
            at += w.size
        }
        return out
    }
}

/** 4 s chunks every 2 s; the remainder after the last full chunk is kept when it is at least 2 s. */
private fun chunksOf(samples: FloatArray): List<FloatArray> {
    val out = ArrayList<FloatArray>()
    var start = 0
    while (start + CHUNK_SAMPLES <= samples.size) {
        out += samples.copyOfRange(start, start + CHUNK_SAMPLES)
        start += HOP_SAMPLES
    }
    if (start < samples.size && samples.size - start >= MIN_CHUNK_SAMPLES) out += samples.copyOfRange(start, samples.size)
    return out
}
