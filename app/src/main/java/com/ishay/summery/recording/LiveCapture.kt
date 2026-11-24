package com.ishay.summery.recording

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import com.ishay.summery.domain.LiveTranscriber

/**
 * Second, concurrent mic reader (16 kHz mono float) that feeds [LiveTranscriber]. The MediaRecorder file stays the
 * source of truth: any failure here only drops live text ([onFailure], called once from the capture thread).
 * While paused the AudioRecord is stopped, so nothing is fed and the live timeline matches the file's.
 */
internal class LiveCapture(
    private val live: LiveTranscriber,
    private val onFailure: (String) -> Unit,
) {
    private val lock = Object()
    private var record: AudioRecord? = null
    private var thread: Thread? = null
    private var float = true

    @Volatile private var running = false

    /** True once the capture gave up; the transcript so far is incomplete and must not be saved. */
    @Volatile var failed = false
        private set
    private var paused = false
    private var epoch = 0

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        val rec = create(AudioFormat.ENCODING_PCM_FLOAT)?.also { float = true }
            ?: create(AudioFormat.ENCODING_PCM_16BIT)?.also { float = false }
        if (rec == null) {
            Log.w(TAG, "AudioRecord could not be initialised; live transcription off")
            return false
        }
        try {
            rec.startRecording()
        } catch (e: IllegalStateException) {
            rec.release()
            Log.w(TAG, "AudioRecord.startRecording failed", e)
            return false
        }
        if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            rec.release()
            Log.w(TAG, "AudioRecord refused to record (mic busy?)")
            return false
        }
        record = rec
        running = true
        thread = Thread({ loop(rec) }, "live-capture").also { it.start() }
        return true
    }

    @SuppressLint("MissingPermission")
    private fun create(encoding: Int): AudioRecord? {
        val bytesPerSample = if (encoding == AudioFormat.ENCODING_PCM_FLOAT) 4 else 2
        val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, encoding)
        if (min <= 0) return null
        val size = maxOf(min * 2, CHUNK_SAMPLES * bytesPerSample * 4)
        val rec = try {
            AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.MIC)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(encoding)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .build(),
                )
                .setBufferSizeInBytes(size)
                .build()
        } catch (e: Exception) {
            Log.w(TAG, "AudioRecord build failed for encoding $encoding", e)
            return null
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return null
        }
        return rec
    }

    private fun loop(rec: AudioRecord) {
        val floats = FloatArray(CHUNK_SAMPLES)
        val shorts = ShortArray(if (float) 0 else CHUNK_SAMPLES)
        var silentSamples = 0L
        while (running) {
            var epochBefore = 0
            synchronized(lock) {
                while (running && paused) lock.wait()
                epochBefore = epoch
            }
            if (!running) break
            val n = if (float) {
                rec.read(floats, 0, CHUNK_SAMPLES, AudioRecord.READ_BLOCKING)
            } else {
                val r = rec.read(shorts, 0, CHUNK_SAMPLES)
                for (i in 0 until maxOf(r, 0)) floats[i] = shorts[i] / 32768f
                r
            }
            if (!running) break
            // A pause/resume during the read stops/restarts the AudioRecord under it; that read is not an error.
            if (synchronized(lock) { paused || epoch != epochBefore }) continue
            if (n < 0) {
                fail("AudioRecord.read error $n")
                return
            }
            if (n == 0) continue
            if (isSilent(floats, n)) {
                silentSamples += n
                if (silentSamples >= SILENCE_LIMIT_SAMPLES) {
                    fail("AudioRecord delivered only digital silence while recording")
                    return
                }
            } else {
                silentSamples = 0
            }
            live.feed(floats, n)
        }
    }

    private fun isSilent(buf: FloatArray, n: Int): Boolean {
        for (i in 0 until n) if (buf[i] != 0f) return false
        return true
    }

    private fun fail(reason: String) {
        failed = true
        running = false
        Log.w(TAG, reason)
        onFailure(reason)
    }

    fun setPaused(value: Boolean) {
        val rec = record ?: return
        synchronized(lock) {
            if (paused == value) return
            paused = value
            epoch++
            try {
                if (value) rec.stop() else rec.startRecording()
            } catch (e: IllegalStateException) {
                Log.w(TAG, "AudioRecord pause/resume failed", e)
            }
            lock.notifyAll()
        }
    }

    /** Blocking join; call off the main thread. Safe to call repeatedly. */
    fun stop() {
        val rec = record ?: return
        record = null
        running = false
        synchronized(lock) { lock.notifyAll() }
        try {
            rec.stop()
        } catch (e: IllegalStateException) {
            Log.w(TAG, "AudioRecord.stop failed", e)
        }
        thread?.let { if (it !== Thread.currentThread()) it.join(JOIN_TIMEOUT_MS) }
        thread = null
        rec.release()
    }

    private companion object {
        const val TAG = "LiveCapture"
        const val SAMPLE_RATE = 16_000
        const val CHUNK_SAMPLES = 1_600
        const val SILENCE_LIMIT_SAMPLES = 5L * SAMPLE_RATE
        const val JOIN_TIMEOUT_MS = 2_000L
    }
}
