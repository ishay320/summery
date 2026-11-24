package com.ishay.summery.transcribe

import android.content.Context
import android.util.Log
import com.ishay.summery.domain.AppSettings
import com.ishay.summery.domain.ModelManager
import com.ishay.summery.domain.Segment
import com.ishay.summery.domain.TranscriptionEngine
import com.ishay.summery.whisper.WhisperContext
import com.ishay.summery.whisper.WhisperParams
import com.ishay.summery.whisper.WhisperSegment
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * One ASR engine instance for the duration of a transcription job. [decode] and [close] are blocking and must run on
 * the job's dedicated thread. [decode] appends the window's segments (file timeline) to `out`; on cancellation it may
 * return early with partial output, which the caller discards.
 */
interface AsrSession {
    /** Short name for logs, e.g. "whisper" / "zipformer-he". */
    val engineName: String
    /** Stored on the Transcript. */
    val modelId: String
    val language: String
    fun decode(window: SpeechWindow, isCancelled: () -> Boolean, out: MutableList<Segment>)
    fun close()
}

/** Whisper path: unchanged behaviour (GPU attempt + probe gate, transparent CPU fallback on a mid-job GPU failure). */
private class WhisperSession(
    private val acceleration: WhisperAccelerationImpl,
    private val modelPath: String,
    private var loaded: LoadedWhisper,
    private val params: WhisperParams,
    override val modelId: String,
    override val language: String,
) : AsrSession {
    override val engineName = "whisper"

    override fun decode(window: SpeechWindow, isCancelled: () -> Boolean, out: MutableList<Segment>) {
        val raw = ArrayList<WhisperSegment>()
        loaded = decodeWindow(loaded, window, isCancelled, raw)
        raw.mapTo(out) { Segment(it.startMs, it.endMs, it.text) }
    }

    /**
     * A GPU failure mid-job disables the GPU and redoes this window on a freshly loaded CPU context; earlier windows are
     * already checkpointed. Returns the context to use for the next window.
     */
    private fun decodeWindow(
        current: LoadedWhisper,
        window: SpeechWindow,
        isCancelled: () -> Boolean,
        out: MutableList<WhisperSegment>,
    ): LoadedWhisper {
        try {
            current.context.transcribe(window.samples, window.offsetMs, params, isCancelled) { out.add(it) }
            acceleration.onWindowDecoded(current)
            return current
        } catch (e: Exception) {
            if (!current.gpu) throw e
            Log.w(TAG, "GPU decode failed, continuing on CPU", e)
            out.clear()
            acceleration.onGpuDecodeFailure(e)
            acceleration.release(current)
            val cpu = acceleration.loadCpu(modelPath)
            try {
                cpu.context.transcribe(window.samples, window.offsetMs, params, isCancelled) { out.add(it) }
            } catch (t: Throwable) {
                acceleration.release(cpu)
                throw t
            }
            return cpu
        }
    }

    override fun close() = acceleration.release(loaded)

    private companion object {
        const val TAG = "TranscriberImpl"
    }
}

private class ZipformerSession(
    private val engine: ZipformerEngine,
    override val modelId: String,
) : AsrSession {
    override val engineName = "zipformer-he"
    override val language = "he"

    override fun decode(window: SpeechWindow, isCancelled: () -> Boolean, out: MutableList<Segment>) =
        engine.decode(window, isCancelled, out)

    override fun close() = engine.release()
}

/** Opens the engine chosen in settings. A missing Zipformer model is an error, never a silent switch to whisper. */
@Singleton
class AsrSessionFactory @Inject constructor(
    @ApplicationContext private val context: Context,
    private val models: ModelManager,
    private val acceleration: WhisperAccelerationImpl,
) {
    suspend fun open(s: AppSettings, dispatcher: CoroutineDispatcher): AsrSession = when (s.transcriptionEngine) {
        TranscriptionEngine.WHISPER -> openWhisper(s, dispatcher)
        TranscriptionEngine.ZIPFORMER_HE -> openZipformer(s, dispatcher)
    }

    private suspend fun openWhisper(s: AppSettings, dispatcher: CoroutineDispatcher): AsrSession {
        val modelPath = models.activeModelPath() ?: throw NoModelException()
        val threads = if (s.whisperThreads > 0) s.whisperThreads else WhisperContext.recommendedThreads()
        val params = WhisperParams(
            language = s.language,
            threads = threads,
            beamSize = 1,
            initialPrompt = s.glossary.trim().ifEmpty { null },
            useContext = false,
        )
        val tryGpu = acceleration.gpuAllowed(modelPath, s.whisperUseGpu)
        val loaded = withContext(dispatcher) { acceleration.load(modelPath, tryGpu) }
        Log.i(TAG, "Engine whisper, threads $threads")
        return WhisperSession(
            acceleration, modelPath, loaded, params,
            modelId = s.activeModelId ?: File(modelPath).nameWithoutExtension,
            language = s.language,
        )
    }

    private suspend fun openZipformer(s: AppSettings, dispatcher: CoroutineDispatcher): AsrSession {
        val id = s.zipformerModelId ?: throw NoZipformerModelException()
        val dir = models.pathOf(id)?.let { File(it) }
        if (dir == null || !ZipformerEngine.filesPresent(dir)) throw NoZipformerModelException()
        val threads = if (s.whisperThreads > 0) s.whisperThreads else (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)
        val engine = withContext(dispatcher) { ZipformerEngine.create(dir, threads) }
        Log.i(TAG, "Engine zipformer-he ($id), threads $threads")
        return ZipformerSession(engine, id)
    }

    private companion object {
        const val TAG = "Asr"
    }
}

/** Closes on the job thread even when the job is cancelled. */
suspend fun AsrSession.closeOn(dispatcher: CoroutineDispatcher) {
    withContext(NonCancellable + dispatcher) { close() }
}
