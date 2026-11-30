package com.ishay.summery.tasks

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import androidx.core.content.ContextCompat
import com.ishay.summery.R
import com.ishay.summery.domain.RecorderController
import com.ishay.summery.domain.RecorderState
import com.ishay.summery.domain.TaskCommandRunner
import com.ishay.summery.domain.VoiceCommandController
import com.ishay.summery.domain.VoiceCommandState
import com.ishay.summery.domain.VoiceTranscriber
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

private const val TAG = "VoiceCommand"
private const val SAMPLE_RATE = 16_000
private const val CHUNK_SAMPLES = 1_600
private const val MAX_SAMPLES = SAMPLE_RATE * 30
private const val MIN_PRESS_MS = 400L
private const val TICK_MS = 100L

@Singleton
class VoiceCommandControllerImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val recorder: RecorderController,
    private val transcriber: VoiceTranscriber,
    private val runner: TaskCommandRunner,
) : VoiceCommandController {

    private val mutableState = MutableStateFlow<VoiceCommandState>(VoiceCommandState.Idle)
    override val state: StateFlow<VoiceCommandState> = mutableState.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()
    /** The capture in progress, if any. Guarded by [lock]. */
    private var capture: Capture? = null

    override fun startListening() {
        val cap = synchronized(lock) { openCapture() } ?: return
        scope.launch(Dispatchers.IO) { runCapture(cap) }
        scope.launch { tick(cap) }
    }

    override fun stopAndProcess() {
        synchronized(lock) {
            val cap = capture ?: return
            if (cap.elapsedMs() < MIN_PRESS_MS) cap.discard = true
            cap.stop()
        }
    }

    override fun cancel() {
        synchronized(lock) {
            capture?.let {
                it.discard = true
                it.stop()
            }
        }
    }

    override fun dismiss() {
        val s = mutableState.value
        if (s is VoiceCommandState.Done || s is VoiceCommandState.Error) mutableState.value = VoiceCommandState.Idle
    }

    override fun undoLast() {
        scope.launch {
            try {
                runner.undoLast()
                if (mutableState.value is VoiceCommandState.Done) mutableState.value = VoiceCommandState.Idle
            } catch (e: Exception) {
                mutableState.value = failure(e)
            }
        }
    }

    /** Must hold [lock]. Returns the started capture, or null with the state set to Error / left as is. */
    private fun openCapture(): Capture? {
        val s = mutableState.value
        if (capture != null || s is VoiceCommandState.Listening || s is VoiceCommandState.Transcribing ||
            s is VoiceCommandState.Thinking
        ) {
            return null
        }
        if (recorder.state.value is RecorderState.Recording) {
            setError(R.string.task_err_recording)
            return null
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            setError(R.string.task_err_no_permission)
            return null
        }
        val rec = openRecord()
        if (rec == null || !startedRecording(rec)) {
            rec?.release()
            setError(R.string.task_err_mic)
            return null
        }
        val cap = Capture(rec)
        capture = cap
        mutableState.value = VoiceCommandState.Listening(0)
        return cap
    }

    private suspend fun runCapture(cap: Capture) {
        var failed = false
        try {
            val chunk = ShortArray(CHUNK_SAMPLES)
            while (!cap.stopRequested && !cap.samples.full) {
                val n = cap.record.read(chunk, 0, chunk.size)
                if (cap.stopRequested) break
                if (n < 0) {
                    failed = true
                    break
                }
                cap.samples.append(chunk, n)
            }
        } catch (e: Exception) {
            Log.w(TAG, "capture failed", e)
            failed = true
        } finally {
            synchronized(lock) {
                capture = null
                cap.record.release()
            }
        }
        when {
            cap.discard -> mutableState.value = VoiceCommandState.Idle
            failed -> setError(R.string.task_err_mic)
            else -> process(cap.samples.toFloats())
        }
    }

    private suspend fun process(pcm: FloatArray) {
        mutableState.value = VoiceCommandState.Transcribing
        val heard = try {
            transcriber.transcribe(pcm).trim()
        } catch (e: Exception) {
            mutableState.value = failure(e)
            return
        }
        if (heard.isEmpty()) {
            setError(R.string.task_err_nothing_heard)
            return
        }
        mutableState.value = VoiceCommandState.Thinking(heard)
        mutableState.value = try {
            VoiceCommandState.Done(heard, runner.run(heard))
        } catch (e: Exception) {
            failure(e)
        }
    }

    private suspend fun tick(cap: Capture) {
        while (synchronized(lock) {
                (capture === cap).also { if (it) mutableState.value = VoiceCommandState.Listening(cap.elapsedMs()) }
            }
        ) {
            delay(TICK_MS)
        }
    }

    private fun setError(messageRes: Int) {
        mutableState.value = VoiceCommandState.Error(context.getString(messageRes))
    }

    private fun failure(e: Exception): VoiceCommandState.Error = VoiceCommandState.Error(
        e.message?.takeIf { it.isNotBlank() } ?: context.getString(R.string.task_err_generic),
    )

    private fun startedRecording(rec: AudioRecord): Boolean = try {
        rec.startRecording()
        rec.recordingState == AudioRecord.RECORDSTATE_RECORDING
    } catch (e: IllegalStateException) {
        Log.w(TAG, "AudioRecord.startRecording failed", e)
        false
    }

    @SuppressLint("MissingPermission")
    private fun openRecord(): AudioRecord? {
        val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return null
        val rec = try {
            AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.MIC)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .build(),
                )
                .setBufferSizeInBytes(maxOf(min * 2, CHUNK_SAMPLES * 2 * 4))
                .build()
        } catch (e: Exception) {
            Log.w(TAG, "AudioRecord build failed", e)
            return null
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return null
        }
        return rec
    }
}

/** One push-to-talk press: the open recorder, the PCM so far and the press start time. */
private class Capture(val record: AudioRecord) {
    private val startedAtNs = System.nanoTime()
    val samples = PcmBuffer()
    @Volatile var stopRequested = false
    @Volatile var discard = false

    fun elapsedMs(): Long = (System.nanoTime() - startedAtNs) / 1_000_000

    /** Unblocks a pending blocking read. Call under the controller lock, before the record is released. */
    fun stop() {
        stopRequested = true
        record.stop()
    }
}

/** 16-bit mono samples, grown on demand and capped at [MAX_SAMPLES] (30 s). */
private class PcmBuffer {
    private var data = ShortArray(SAMPLE_RATE)

    var size = 0
        private set

    val full: Boolean get() = size >= MAX_SAMPLES

    fun append(src: ShortArray, n: Int) {
        val take = minOf(n, MAX_SAMPLES - size)
        if (size + take > data.size) {
            data = data.copyOf(minOf(MAX_SAMPLES, maxOf(data.size * 2, size + take)))
        }
        System.arraycopy(src, 0, data, size, take)
        size += take
    }

    fun toFloats(): FloatArray = FloatArray(size) { data[it] / 32768f }
}
