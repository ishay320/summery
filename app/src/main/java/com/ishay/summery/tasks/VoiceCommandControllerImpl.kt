package com.ishay.summery.tasks

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.ishay.summery.R
import com.ishay.summery.domain.RecorderController
import com.ishay.summery.domain.RecorderState
import com.ishay.summery.domain.TaskCommandRunner
import com.ishay.summery.domain.VoiceCommandController
import com.ishay.summery.domain.VoiceCommandState
import com.ishay.summery.domain.VoiceTranscriber
import com.ishay.summery.transcribe.PCM_SAMPLE_RATE
import com.ishay.summery.transcribe.PcmCapture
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
private const val MAX_SAMPLES = PCM_SAMPLE_RATE * 30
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
    private var capture: PcmCapture? = null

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
    private fun openCapture(): PcmCapture? {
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
        val cap = PcmCapture.start(MAX_SAMPLES)
        if (cap == null) {
            setError(R.string.task_err_mic)
            return null
        }
        capture = cap
        mutableState.value = VoiceCommandState.Listening(0)
        return cap
    }

    private suspend fun runCapture(cap: PcmCapture) {
        val failed = try {
            !cap.readUntilDone()
        } catch (e: Exception) {
            Log.w(TAG, "capture failed", e)
            true
        } finally {
            synchronized(lock) {
                capture = null
                cap.release()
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

    private suspend fun tick(cap: PcmCapture) {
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
}
