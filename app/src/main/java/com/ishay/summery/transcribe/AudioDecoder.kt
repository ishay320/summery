package com.ishay.summery.transcribe

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.nio.ByteOrder

/**
 * Pull-based decoder: any Android-supported audio file -> 16 kHz mono float, read in blocks.
 * Only one codec buffer plus a small pending queue is ever held, so file length does not matter.
 * Not thread-safe; call [read] from one thread at a time. [startMs] > 0 seeks to the previous sync frame and
 * discards decoded audio before [startMs] (resume).
 */
class AudioDecoder(path: String, private val startMs: Long = 0L) : AutoCloseable {
    private val extractor = MediaExtractor()
    private var codec: MediaCodec? = null

    /** Container-reported duration, 0 when unknown. */
    var durationMs: Long = 0L
        private set

    private var sampleRate = TARGET_RATE
    private var channels = 1
    private var pcmFloat = false
    private var resampler: StreamingResampler? = null

    private var pending = FloatArray(BLOCK_HINT * 2)
    private var pendingLen = 0
    private val sink = FloatSink { data, length ->
        if (pendingLen + length > pending.size) pending = pending.copyOf(maxOf(pending.size * 2, pendingLen + length))
        System.arraycopy(data, 0, pending, pendingLen, length)
        pendingLen += length
    }

    private val info = MediaCodec.BufferInfo()
    private var inputDone = false
    private var outputDone = false
    private var flushed = false
    private var stalled = 0
    private var emitted = 0L
    private val startUs = startMs * 1000L
    private var discarding = startMs > 0

    private var shortScratch = ShortArray(0)
    private var floatScratch = FloatArray(0)
    private val monoScratch = FloatArray(CHUNK_FRAMES)

    /** Timeline position (ms) of the next sample [read] will return. */
    val positionMs: Long get() = startMs + emitted * 1000L / TARGET_RATE

    init {
        try {
            extractor.setDataSource(path)
            var trackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                    trackIndex = i
                    format = f
                    break
                }
            }
            if (trackIndex < 0 || format == null) throw DecodeException("No audio track in $path")
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            if (format.containsKey(MediaFormat.KEY_DURATION)) durationMs = format.getLong(MediaFormat.KEY_DURATION) / 1000L
            sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else TARGET_RATE
            channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 1
            extractor.selectTrack(trackIndex)
            if (startMs > 0) extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val c = MediaCodec.createDecoderByType(mime)
            codec = c
            c.configure(format, null, null, 0)
            c.start()
        } catch (e: DecodeException) {
            close()
            throw e
        } catch (e: Exception) {
            close()
            throw DecodeException("Cannot open audio: ${e.message}", e)
        }
    }

    /**
     * Fills [out] with up to out.size samples (fewer only at EOS). Returns the count, or -1 once the stream is exhausted.
     */
    fun read(out: FloatArray): Int {
        try {
            while (pendingLen < out.size && !flushed) {
                if (outputDone) {
                    resampler?.finish()
                    flushed = true
                } else {
                    pump()
                }
            }
        } catch (e: DecodeException) {
            throw e
        } catch (e: Exception) {
            throw DecodeException("Decoding failed: ${e.message}", e)
        }
        val n = minOf(out.size, pendingLen)
        if (n == 0) return -1
        System.arraycopy(pending, 0, out, 0, n)
        System.arraycopy(pending, n, pending, 0, pendingLen - n)
        pendingLen -= n
        emitted += n
        return n
    }

    private fun pump() {
        val c = codec ?: throw DecodeException("Decoder is closed")
        var progressed = false

        var fed = 0
        while (!inputDone && fed < MAX_INPUTS_PER_PUMP) {
            val inIdx = c.dequeueInputBuffer(0)
            if (inIdx < 0) break
            val buf = c.getInputBuffer(inIdx) ?: break
            val size = extractor.readSampleData(buf, 0)
            if (size < 0) {
                c.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                inputDone = true
            } else {
                c.queueInputBuffer(inIdx, 0, size, extractor.sampleTime.coerceAtLeast(0L), 0)
                extractor.advance()
            }
            fed++
            progressed = true
        }

        val outIdx = c.dequeueOutputBuffer(info, DEQUEUE_TIMEOUT_US)
        when {
            outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                applyOutputFormat(c.outputFormat)
                progressed = true
            }
            outIdx >= 0 -> {
                try {
                    if (info.size > 0) processOutput(c, outIdx)
                } finally {
                    c.releaseOutputBuffer(outIdx, false)
                }
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                progressed = true
            }
        }

        if (progressed) {
            stalled = 0
        } else if (++stalled > MAX_STALLED_PUMPS) {
            throw DecodeException("Decoder made no progress")
        }
    }

    private fun applyOutputFormat(format: MediaFormat) {
        val rate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else sampleRate
        val ch = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else channels
        pcmFloat = format.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
            format.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
        if (rate != sampleRate || ch != channels) {
            resampler?.finish()
            resampler = null
        }
        sampleRate = rate
        channels = maxOf(1, ch)
    }

    private fun processOutput(c: MediaCodec, outIdx: Int) {
        val bb = c.getOutputBuffer(outIdx) ?: return
        val rs = resampler ?: StreamingResampler(sampleRate, TARGET_RATE, sink).also { resampler = it }
        val bytesPerSample = if (pcmFloat) 4 else 2
        val frameBytes = bytesPerSample * channels
        var frames = info.size / frameBytes
        var skip = 0
        if (discarding) {
            val bufStartUs = info.presentationTimeUs
            val bufEndUs = bufStartUs + frames * 1_000_000L / sampleRate
            if (bufEndUs <= startUs) return
            if (bufStartUs < startUs) skip = ((startUs - bufStartUs) * sampleRate / 1_000_000L).toInt().coerceAtMost(frames)
            discarding = false
        }
        bb.order(ByteOrder.nativeOrder())
        bb.limit(info.offset + info.size)
        bb.position(info.offset + skip * frameBytes)
        frames -= skip

        val shorts = if (pcmFloat) null else bb.asShortBuffer()
        val floats = if (pcmFloat) bb.asFloatBuffer() else null
        var done = 0
        while (done < frames) {
            val chunk = minOf(CHUNK_FRAMES, frames - done)
            val count = chunk * channels
            if (shorts != null) {
                if (shortScratch.size < count) shortScratch = ShortArray(count)
                shorts.get(shortScratch, 0, count)
                for (i in 0 until chunk) {
                    var acc = 0
                    val b = i * channels
                    for (k in 0 until channels) acc += shortScratch[b + k]
                    monoScratch[i] = acc / (32768f * channels)
                }
            } else {
                if (floatScratch.size < count) floatScratch = FloatArray(count)
                floats!!.get(floatScratch, 0, count)
                for (i in 0 until chunk) {
                    var acc = 0f
                    val b = i * channels
                    for (k in 0 until channels) acc += floatScratch[b + k]
                    monoScratch[i] = acc / channels
                }
            }
            rs.push(monoScratch, chunk)
            done += chunk
        }
    }

    override fun close() {
        try {
            codec?.stop()
        } catch (_: Exception) {
        }
        try {
            codec?.release()
        } catch (_: Exception) {
        }
        codec = null
        try {
            extractor.release()
        } catch (_: Exception) {
        }
    }

    companion object {
        const val TARGET_RATE = 16_000
        /** Suggested read size: 1 s of 16 kHz audio. */
        const val BLOCK_HINT = TARGET_RATE
        private const val CHUNK_FRAMES = 2048
        private const val MAX_INPUTS_PER_PUMP = 4
        private const val DEQUEUE_TIMEOUT_US = 10_000L
        private const val MAX_STALLED_PUMPS = 1500
    }
}
