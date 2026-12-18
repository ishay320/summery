package com.ishay.summery.transcribe

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.ishay.summery.R
import com.ishay.summery.domain.Dictation
import com.ishay.summery.domain.DictationState
import com.ishay.summery.domain.RecorderController
import com.ishay.summery.domain.RecorderState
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

private const val TAG = "Dictation"
private const val MAX_SAMPLES = PCM_SAMPLE_RATE * 120
private const val MIN_SAMPLES = PCM_SAMPLE_RATE * 2 / 5
private const val TICK_MS = 200L

@Singleton
class DictationImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val recorder: RecorderController,
    private val transcriber: VoiceTranscriber,
) : Dictation {

    private val mutableState = MutableStateFlow<DictationState>(DictationState.Idle)
    override val state: StateFlow<DictationState> = mutableState.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()
    /** The capture in progress, if any. Guarded by [lock]. */
    private var capture: PcmCapture? = null

    override fun start() {
        val cap = synchronized(lock) { openCapture() } ?: return
        scope.launch(Dispatchers.IO) { runCapture(cap) }
        scope.launch { tick(cap) }
    }

    override fun stop() {
        synchronized(lock) { capture?.stop() }
    }

    override fun cancel() {
        synchronized(lock) {
            capture?.let {
                it.discard = true
                it.stop()
            }
        }
    }

    override fun consume() {
        val s = mutableState.value
        if (s is DictationState.Done || s is DictationState.Error) mutableState.value = DictationState.Idle
    }

    /** Must hold [lock]. Returns the started capture, or null with the state set to Error / left as is. */
    private fun openCapture(): PcmCapture? {
        if (mutableState.value !is DictationState.Idle) return null
        if (recorder.state.value is RecorderState.Recording) {
            setError(R.string.dict_err_recording)
            return null
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            setError(R.string.dict_err_no_permission)
            return null
        }
        val cap = PcmCapture.start(MAX_SAMPLES)
        if (cap == null) {
            setError(R.string.dict_err_capture)
            return null
        }
        capture = cap
        mutableState.value = DictationState.Listening(0)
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
            cap.discard -> mutableState.value = DictationState.Idle
            failed -> setError(R.string.dict_err_capture)
            cap.samples.size < MIN_SAMPLES -> mutableState.value = DictationState.Idle
            else -> transcribe(cap.samples.toFloats())
        }
    }

    private suspend fun transcribe(pcm: FloatArray) {
        mutableState.value = DictationState.Transcribing
        mutableState.value = try {
            val text = transcriber.transcribe(pcm).trim()
            if (text.isEmpty()) {
                DictationState.Error(context.getString(R.string.dict_err_nothing_heard))
            } else {
                DictationState.Done(text)
            }
        } catch (e: Exception) {
            failure(e)
        }
    }

    private suspend fun tick(cap: PcmCapture) {
        while (synchronized(lock) {
                (capture === cap).also { if (it) mutableState.value = DictationState.Listening(cap.elapsedMs()) }
            }
        ) {
            delay(TICK_MS)
        }
    }

    private fun setError(messageRes: Int) {
        mutableState.value = DictationState.Error(context.getString(messageRes))
    }

    private fun failure(e: Exception): DictationState.Error = DictationState.Error(
        e.message?.takeIf { it.isNotBlank() } ?: context.getString(R.string.dict_err_generic),
    )
}
