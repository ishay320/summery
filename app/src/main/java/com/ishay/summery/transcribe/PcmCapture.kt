package com.ishay.summery.transcribe

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log

internal const val PCM_SAMPLE_RATE = 16_000
private const val TAG = "PcmCapture"
private const val CHUNK_SAMPLES = 1_600

/**
 * One microphone capture of 16 kHz mono 16-bit PCM. Ends on [stop], at [samples] capacity, or on a read error.
 * Created only by [start]; the owner must call [release] exactly once.
 */
internal class PcmCapture private constructor(private val record: AudioRecord, maxSamples: Int) {
    private val startedAtNs = System.nanoTime()
    val samples = PcmBuffer(maxSamples)
    @Volatile var stopRequested = false
    @Volatile var discard = false

    fun elapsedMs(): Long = (System.nanoTime() - startedAtNs) / 1_000_000

    /** Unblocks a pending blocking read. Call under the owner's lock, before [release]. */
    fun stop() {
        stopRequested = true
        record.stop()
    }

    /** Blocks until stopped, the buffer is full, or a read fails. Returns false on a read failure. */
    fun readUntilDone(): Boolean {
        val chunk = ShortArray(CHUNK_SAMPLES)
        while (!stopRequested && !samples.full) {
            val n = record.read(chunk, 0, chunk.size)
            if (stopRequested) break
            if (n < 0) return false
            samples.append(chunk, n)
        }
        return true
    }

    fun release() = record.release()

    companion object {
        /** A started capture capped at [maxSamples], or null when the microphone cannot be opened. */
        fun start(maxSamples: Int): PcmCapture? {
            val rec = openRecord() ?: return null
            if (!startedRecording(rec)) {
                rec.release()
                return null
            }
            return PcmCapture(rec, maxSamples)
        }

        private fun startedRecording(rec: AudioRecord): Boolean = try {
            rec.startRecording()
            rec.recordingState == AudioRecord.RECORDSTATE_RECORDING
        } catch (e: IllegalStateException) {
            Log.w(TAG, "AudioRecord.startRecording failed", e)
            false
        }

        @SuppressLint("MissingPermission")
        private fun openRecord(): AudioRecord? {
            val min = AudioRecord.getMinBufferSize(PCM_SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (min <= 0) return null
            val rec = try {
                AudioRecord.Builder()
                    .setAudioSource(MediaRecorder.AudioSource.MIC)
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(PCM_SAMPLE_RATE)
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
}

/** 16-bit mono samples, grown on demand and capped at [max] samples. */
internal class PcmBuffer(private val max: Int) {
    private var data = ShortArray(PCM_SAMPLE_RATE)

    var size = 0
        private set

    val full: Boolean get() = size >= max

    fun append(src: ShortArray, n: Int) {
        val take = minOf(n, max - size)
        if (size + take > data.size) {
            data = data.copyOf(minOf(max, maxOf(data.size * 2, size + take)))
        }
        System.arraycopy(src, 0, data, size, take)
        size += take
    }

    fun toFloats(): FloatArray = FloatArray(size) { data[it] / 32768f }
}
