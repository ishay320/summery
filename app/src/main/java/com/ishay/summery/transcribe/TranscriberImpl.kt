package com.ishay.summery.transcribe

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.ishay.summery.domain.ModelManager
import com.ishay.summery.domain.Recording
import com.ishay.summery.domain.RecordingRepository
import com.ishay.summery.domain.Segment
import com.ishay.summery.domain.SettingsRepository
import com.ishay.summery.domain.StageStatus
import com.ishay.summery.domain.Transcriber
import com.ishay.summery.domain.TranscriptRepository
import com.ishay.summery.whisper.WhisperContext
import com.ishay.summery.whisper.WhisperParams
import com.ishay.summery.whisper.WhisperSegment
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.concurrent.Executors
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Decode -> VAD windows -> whisper, one window at a time, checkpointing every window.
 * Decode, VAD and whisper run on one dedicated thread per job; the WhisperContext (1-2 GB of weights) exists only for
 * the job's duration. Jobs are serialized so two workers never hold two models at once.
 * RAM is bounded by: one codec buffer + <=30 s speech window (<=1.9 MB) + one whisper context, independent of file length.
 */
@Singleton
class TranscriberImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val recordings: RecordingRepository,
    private val transcripts: TranscriptRepository,
    private val settings: SettingsRepository,
    private val models: ModelManager,
    private val acceleration: WhisperAccelerationImpl,
) : Transcriber {

    override suspend fun transcribe(recordingId: Long) {
        acceleration.jobLock.withLock { runJob(recordingId) }
    }

    private suspend fun runJob(id: Long) {
        val recording = recordings.get(id) ?: throw RecordingMissingException(id)
        try {
            recordings.setTranscriptStatus(id, StageStatus.RUNNING, 0f, null)
            val deleteAudio = execute(recording)
            recordings.setTranscriptStatus(id, StageStatus.DONE, 1f, null)
            if (deleteAudio) {
                runCatching { File(recording.audioPath).delete() }
                    .onFailure { Log.w(TAG, "Could not delete audio after transcription", it) }
            }
        } catch (e: CancellationException) {
            withContext(NonCancellable) { recordings.setTranscriptStatus(id, StageStatus.QUEUED, 0f, null) }
            throw e
        } catch (e: Throwable) {
            Log.e(TAG, "Transcription of $id failed", e)
            val message = if (e is TranscribeException) context.getString(e.messageRes) else e.message ?: e.javaClass.simpleName
            withContext(NonCancellable) { recordings.setTranscriptStatus(id, StageStatus.FAILED, 0f, message) }
            throw e
        }
    }

    /** Returns whether the audio file should be deleted afterwards. */
    private suspend fun execute(recording: Recording): Boolean {
        val id = recording.id
        val s = settings.current()
        val modelPath = models.activeModelPath() ?: throw NoModelException()
        val audio = File(recording.audioPath)
        if (!audio.isFile) throw AudioMissingException(recording.audioPath)

        val existing = transcripts.get(id)?.segments.orEmpty()
        val resumeMs = existing.maxOfOrNull { it.endMs } ?: 0L
        val modelId = s.activeModelId ?: File(modelPath).nameWithoutExtension
        val threads = if (s.whisperThreads > 0) s.whisperThreads else WhisperContext.recommendedThreads()
        val params = WhisperParams(
            language = s.language,
            threads = threads,
            beamSize = 1,
            initialPrompt = s.glossary.trim().ifEmpty { null },
            useContext = false,
        )
        val filter = SegmentFilter(existing)
        val job = currentCoroutineContext().job
        val isCancelled = { !job.isActive }

        val executor = Executors.newSingleThreadExecutor { r -> Thread(null, r, "summery-whisper") }
        val dispatcher = executor.asCoroutineDispatcher()
        try {
            val tryGpu = acceleration.gpuAllowed(modelPath, s.whisperUseGpu)
            var loaded = withContext(dispatcher) { acceleration.load(modelPath, tryGpu) }
            try {
                val decoder = withContext(dispatcher) { AudioDecoder(audio.absolutePath, resumeMs) }
                try {
                    val durationMs = if (recording.durationMs > 0) recording.durationMs else decoder.durationMs
                    val ready = ArrayDeque<SpeechWindow>()
                    val vad = VadSegmenter(VadConfig(), resumeMs) { ready.addLast(it) }
                    val block = FloatArray(AudioDecoder.BLOCK_HINT)
                    var lastProgressAt = 0L
                    var wroteAny = existing.isNotEmpty()

                    while (true) {
                        val read = withContext(dispatcher) {
                            val n = decoder.read(block)
                            if (n > 0) vad.push(block, n) else vad.flush()
                            n
                        }
                        while (ready.isNotEmpty()) {
                            val window = ready.removeFirst()
                            val segments = ArrayList<WhisperSegment>()
                            loaded = withContext(dispatcher) {
                                decodeWindow(loaded, modelPath, window, params, isCancelled, segments)
                            }
                            job.ensureActive()
                            val checkpoint = segments.mapNotNull { w ->
                                if (w.endMs <= resumeMs || !filter.accept(w.text)) null else Segment(w.startMs, w.endMs, w.text.trim())
                            }
                            if (checkpoint.isNotEmpty()) {
                                transcripts.appendSegments(id, modelId, s.language, checkpoint)
                                wroteAny = true
                            }
                        }
                        if (read < 0) break
                        val now = SystemClock.elapsedRealtime()
                        if (durationMs > 0 && now - lastProgressAt >= PROGRESS_INTERVAL_MS) {
                            lastProgressAt = now
                            val progress = (decoder.positionMs.toFloat() / durationMs).coerceIn(0f, 0.99f)
                            recordings.setTranscriptStatus(id, StageStatus.RUNNING, progress, null)
                        }
                    }
                    if (!wroteAny) transcripts.appendSegments(id, modelId, s.language, emptyList())
                    Log.i(TAG, "Transcribed $id: speech ratio ${"%.2f".format(vad.speechRatio())}, threads $threads, resume ${resumeMs}ms")
                } finally {
                    withContext(NonCancellable + dispatcher) { decoder.close() }
                }
            } finally {
                withContext(NonCancellable + dispatcher) { acceleration.release(loaded) }
            }
        } finally {
            dispatcher.close()
        }
        return s.deleteAudioAfterTranscribe
    }

    /**
     * Blocking, whisper thread. A GPU failure mid-job disables the GPU and redoes this window on a freshly loaded CPU
     * context; earlier windows are already checkpointed. Returns the context to use for the next window.
     */
    private fun decodeWindow(
        current: LoadedWhisper,
        modelPath: String,
        window: SpeechWindow,
        params: WhisperParams,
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

    private companion object {
        const val TAG = "TranscriberImpl"
        const val PROGRESS_INTERVAL_MS = 1000L
    }
}
