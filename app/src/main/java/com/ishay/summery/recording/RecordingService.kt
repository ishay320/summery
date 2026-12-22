package com.ishay.summery.recording

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import com.ishay.summery.R
import com.ishay.summery.domain.LiveTranscriber
import com.ishay.summery.domain.Pipeline
import com.ishay.summery.domain.RecorderState
import com.ishay.summery.domain.Recording
import com.ishay.summery.domain.RecordingRepository
import com.ishay.summery.domain.RecordingSource
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * Foreground microphone recorder. Single OGG/Opus file, written continuously: it stays decodable if the process dies,
 * and the `.recording` marker lets [RecordingRecovery] adopt it on the next start.
 */
@AndroidEntryPoint
class RecordingService : Service() {

    @Inject lateinit var holder: RecorderStateHolder
    @Inject lateinit var storage: AudioStorage
    @Inject lateinit var recordings: RecordingRepository
    @Inject lateinit var pipeline: Pipeline
    @Inject lateinit var liveTranscriber: LiveTranscriber

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var ticker: Job? = null
    private var session: ActiveSession? = null
    private var lastPublished: String? = null
    private var sessionPresetId: String? = null

    private class ActiveSession(
        val files: AudioStorage.Session,
        val recorder: MediaRecorder,
        val wakeLock: PowerManager.WakeLock,
    ) {
        var accumulatedMs = 0L
        var runningSince = SystemClock.elapsedRealtime()
        var paused = false
        var pauseReason: PauseReason? = null
        var pausedAt = 0L
        var finishing = false
        var capture: LiveCapture? = null

        fun elapsedMs(): Long =
            accumulatedMs + if (paused) 0L else SystemClock.elapsedRealtime() - runningSince
    }

    private val audioManager by lazy { getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    private var focusRequest: AudioFocusRequest? = null

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> pause(PauseReason.FOCUS_LOST)
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> pause(PauseReason.FOCUS_TRANSIENT)
            AudioManager.AUDIOFOCUS_GAIN -> {
                val s = session
                // Only a brief interruption (notification, nav prompt) resumes by itself; calls and long losses wait for the user.
                if (s != null && s.paused && s.pauseReason == PauseReason.FOCUS_TRANSIENT &&
                    SystemClock.elapsedRealtime() - s.pausedAt <= AUTO_RESUME_WINDOW_MS
                ) {
                    resume()
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        RecordingNotifications.ensureChannel(this)
        scope.launch {
            holder.commands.collect { command ->
                when (command) {
                    RecorderCommand.PAUSE -> pause(PauseReason.USER)
                    RecorderCommand.RESUME -> resume()
                    RecorderCommand.STOP -> stop(null)
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                if (session == null) sessionPresetId = intent?.getStringExtra(EXTRA_PRESET_ID)?.takeIf { it.isNotBlank() }
                start()
            }
            ACTION_PAUSE -> pause(PauseReason.USER)
            ACTION_RESUME -> resume()
            ACTION_STOP -> stop(null)
            else -> Unit
        }
        if (session == null) stopSelf()
        return START_NOT_STICKY
    }

    private fun start() {
        val current = session
        val initial = RecordingNotifications.build(
            this,
            current?.elapsedMs() ?: 0L,
            current?.paused ?: false,
            current?.pauseReason,
        )
        try {
            startForeground(RecordingNotifications.ID, initial, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } catch (e: Exception) {
            fail(getString(R.string.rec_error_start, e.message ?: e.javaClass.simpleName))
            return
        }
        if (current != null) return
        if (!storage.hasSpaceForRecording()) {
            fail(getString(R.string.rec_error_low_storage))
            return
        }

        val files = storage.newSession()
        val recorder = createRecorder()
        try {
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
            recorder.setOutputFormat(MediaRecorder.OutputFormat.OGG)
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.OPUS)
            recorder.setAudioChannels(1)
            recorder.setAudioSamplingRate(SAMPLE_RATE_HZ)
            recorder.setAudioEncodingBitRate(BIT_RATE)
            recorder.setOutputFile(files.audio.absolutePath)
            recorder.setOnErrorListener { _, what, extra ->
                stop(getString(R.string.rec_error_failed, "$what/$extra"))
            }
            recorder.prepare()
            recorder.start()
        } catch (e: Exception) {
            recorder.release()
            storage.discard(files)
            fail(getString(R.string.rec_error_start, e.message ?: e.javaClass.simpleName))
            return
        }

        val wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "summery:recording")
        wakeLock.setReferenceCounted(false)
        wakeLock.acquire()

        requestFocus()
        val active = ActiveSession(files, recorder, wakeLock)
        // The file stays the source of truth: any live-capture problem only drops live text.
        if (liveTranscriber.start()) {
            val capture = LiveCapture(liveTranscriber) { scope.launch { onLiveFailure(active) } }
            if (capture.start()) active.capture = capture else liveTranscriber.abort()
        }
        session = active
        holder.activeFile = files.audio.absolutePath
        lastPublished = null
        publish()
        ticker = scope.launch {
            while (isActive) {
                delay(TICK_MS)
                publish()
            }
        }
    }

    private fun createRecorder(): MediaRecorder =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(this)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }

    private fun pause(reason: PauseReason) {
        val s = session ?: return
        if (s.paused || s.finishing) return
        try {
            s.recorder.pause()
        } catch (e: IllegalStateException) {
            stop(getString(R.string.rec_error_failed, e.message ?: e.javaClass.simpleName))
            return
        }
        s.capture?.let {
            it.setPaused(true)
            liveTranscriber.pause()
        }
        val now = SystemClock.elapsedRealtime()
        s.accumulatedMs += now - s.runningSince
        s.paused = true
        s.pauseReason = reason
        s.pausedAt = now
        publish()
    }

    private fun resume() {
        val s = session ?: return
        if (!s.paused || s.finishing) return
        try {
            s.recorder.resume()
        } catch (e: IllegalStateException) {
            stop(getString(R.string.rec_error_failed, e.message ?: e.javaClass.simpleName))
            return
        }
        s.runningSince = SystemClock.elapsedRealtime()
        s.paused = false
        s.capture?.let {
            liveTranscriber.resume()
            it.setPaused(false)
        }
        s.pauseReason = null
        requestFocus()
        publish()
    }

    private fun stop(errorMessage: String?) {
        val s = session ?: return
        if (s.finishing) return
        s.finishing = true
        ticker?.cancel()
        scope.launch(NonCancellable) { finish(s, errorMessage) }
    }

    private suspend fun finish(s: ActiveSession, errorMessage: String?) {
        val elapsed = s.elapsedMs()
        // Capture thread first, so no feed() races with finish().
        var liveOpen = s.capture != null
        s.capture?.let { capture ->
            withContext(Dispatchers.IO) { capture.stop() }
            s.capture = null
            if (capture.failed) {
                liveTranscriber.abort()
                liveOpen = false
            }
        }
        try {
            s.recorder.stop()
        } catch (e: RuntimeException) {
            Log.w(TAG, "MediaRecorder.stop failed", e)
        }
        s.recorder.release()
        abandonFocus()
        if (s.wakeLock.isHeld) s.wakeLock.release()

        var error = errorMessage
        try {
            val audio = s.files.audio
            val probed = withContext(Dispatchers.IO) { if (audio.length() > 0) storage.audioDurationMs(audio) else 0L }
            val duration = if (probed > 0) probed else elapsed
            if (duration < MIN_DURATION_MS || !audio.exists() || audio.length() == 0L) {
                withContext(Dispatchers.IO) { storage.discard(s.files) }
                if (liveOpen) {
                    liveTranscriber.abort()
                    liveOpen = false
                }
                if (error == null) {
                    Toast.makeText(applicationContext, R.string.rec_toast_too_short, Toast.LENGTH_LONG).show()
                }
            } else {
                val id = recordings.insert(
                    Recording(
                        title = storage.recordingTitle(s.files.startedAt),
                        audioPath = audio.absolutePath,
                        source = RecordingSource.MIC,
                        durationMs = duration,
                        createdAt = s.files.startedAt,
                        presetId = sessionPresetId,
                    ),
                )
                sessionPresetId = null
                storage.clearMarker(s.files)
                if (liveOpen) {
                    getSystemService(NotificationManager::class.java)
                        .notify(RecordingNotifications.ID, RecordingNotifications.buildFinishing(this))
                    try {
                        withContext(NonCancellable) { liveTranscriber.finish(id) }
                    } catch (e: Exception) {
                        Log.w(TAG, "Live transcript finish failed; offline transcription will run", e)
                        liveTranscriber.abort()
                    }
                    liveOpen = false
                }
                pipeline.onNewRecording(id)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Saving recording failed", e)
            error = getString(R.string.rec_error_save, e.message ?: e.javaClass.simpleName)
            if (liveOpen) liveTranscriber.abort()
        }

        session = null
        holder.activeFile = null
        holder.set(error?.let { RecorderState.Error(it) } ?: RecorderState.Idle)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun onLiveFailure(s: ActiveSession) {
        val capture = s.capture ?: return
        if (s.finishing) return
        s.capture = null
        liveTranscriber.abort()
        scope.launch(Dispatchers.IO) { capture.stop() }
    }

    private fun fail(message: String) {
        holder.set(RecorderState.Error(message))
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun publish() {
        val s = session ?: return
        val elapsed = s.elapsedMs()
        holder.set(RecorderState.Recording(elapsed, s.paused))
        val key = "${elapsed / 1000}|${s.paused}|${s.pauseReason}"
        if (key == lastPublished) return
        lastPublished = key
        val notification = RecordingNotifications.build(this, elapsed, s.paused, s.pauseReason)
        getSystemService(NotificationManager::class.java).notify(RecordingNotifications.ID, notification)
    }

    private fun requestFocus() {
        val request = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAcceptsDelayedFocusGain(false)
            .setWillPauseWhenDucked(false)
            .setOnAudioFocusChangeListener(focusListener, Handler(Looper.getMainLooper()))
            .build()
            .also { focusRequest = it }
        // A refused request (e.g. during a call) is not fatal: recording proceeds, the OS decides what the mic delivers.
        audioManager.requestAudioFocus(request)
    }

    private fun abandonFocus() {
        focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        focusRequest = null
    }

    override fun onDestroy() {
        val s = session
        if (s != null && !s.finishing) {
            // Killed mid-recording: keep file and marker, RecordingRecovery adopts it on the next app start.
            if (s.capture != null) {
                s.capture?.stop()
                s.capture = null
                liveTranscriber.abort()
            }
            try {
                s.recorder.stop()
            } catch (e: RuntimeException) {
                Log.w(TAG, "MediaRecorder.stop failed on destroy", e)
            }
            s.recorder.release()
            abandonFocus()
            if (s.wakeLock.isHeld) s.wakeLock.release()
            session = null
            holder.activeFile = null
            holder.set(RecorderState.Error(getString(R.string.rec_error_interrupted)))
        }
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.ishay.summery.recording.action.START"
        const val EXTRA_PRESET_ID = "com.ishay.summery.recording.extra.PRESET_ID"
        const val ACTION_PAUSE = "com.ishay.summery.recording.action.PAUSE"
        const val ACTION_RESUME = "com.ishay.summery.recording.action.RESUME"
        const val ACTION_STOP = "com.ishay.summery.recording.action.STOP"

        private const val TAG = "RecordingService"
        private const val SAMPLE_RATE_HZ = 24_000
        private const val BIT_RATE = 32_000
        private const val TICK_MS = 500L
        private const val AUTO_RESUME_WINDOW_MS = 5_000L
        private const val MIN_DURATION_MS = 1_000L
    }
}
