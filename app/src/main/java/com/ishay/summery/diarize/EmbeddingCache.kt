package com.ishay.summery.diarize

import com.ishay.summery.transcribe.AudioDecoder
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.CancellationException

/**
 * Speaker embeddings of the speech windows of one recording, saved so clustering can be re-run with other parameters
 * without decoding and embedding the audio again. Windows are [SpeakerClustering.WINDOW_MS] long and start every
 * [SpeakerClustering.HOP_MS]; only windows that were embedded are stored, so their starts are not contiguous.
 *
 * File layout (big-endian, java.io.Data*): magic Int, version Int, dim Int, windowMs Int, hopMs Int, count Int,
 * modelName UTF, fingerprint Long (of the transcript segments the windows were chosen from), then per window:
 * startMs Long followed by dim floats.
 */
internal object EmbeddingCache {
    private const val MAGIC = 0x53504B45 // "SPKE"
    private const val VERSION = 3

    fun file(filesDir: File, recordingId: Long): File = File(filesDir, "speakers/$recordingId.emb")

    /** Start (ms) of every full window of a [sampleCount]-sample signal: i * HOP_MS while the window fits. */
    fun gridStartsMs(sampleCount: Int): LongArray {
        val rate = AudioDecoder.TARGET_RATE
        val windowSamples = rate * SpeakerClustering.WINDOW_MS / 1000
        val hopSamples = rate * SpeakerClustering.HOP_MS / 1000
        val count = if (sampleCount < windowSamples) 0 else (sampleCount - windowSamples) / hopSamples + 1
        return LongArray(count) { it.toLong() * SpeakerClustering.HOP_MS }
    }

    /**
     * 64-bit hash of the speech intervals, taken after merging overlapping or touching segments (end == next start).
     * Cutting a segment into adjacent pieces keeps the fingerprint, so cached windows stay valid across re-splits.
     */
    fun fingerprint(startsMs: LongArray, endsMs: LongArray): Long {
        val merged = mergedIntervals(startsMs, endsMs)
        var h = merged.size.toLong()
        for ((start, end) in merged) {
            h = mix(mix(h, start), end)
        }
        return h
    }

    /** Sorted, non-overlapping [start, end) pairs covering the same time as the input segments. */
    private fun mergedIntervals(startsMs: LongArray, endsMs: LongArray): List<Pair<Long, Long>> {
        val merged = ArrayList<Pair<Long, Long>>()
        for (i in startsMs.indices.sortedBy { startsMs[it] }) {
            val last = merged.lastOrNull()
            if (last != null && startsMs[i] <= last.second) {
                merged[merged.lastIndex] = last.first to maxOf(last.second, endsMs[i])
            } else {
                merged += startsMs[i] to endsMs[i]
            }
        }
        return merged
    }

    private fun mix(h: Long, v: Long): Long {
        val x = (h xor v) * 0x9E3779B97F4A7C15uL.toLong()
        return x xor (x ushr 31)
    }

    /**
     * Loads a cache written by [extract]. Returns null if the file is missing or unreadable, has the wrong magic or
     * version, or its body does not hold exactly `count` windows of `dim` floats.
     */
    fun read(file: File): CachedEmbeddings? {
        val bytes = try {
            file.readBytes()
        } catch (e: IOException) {
            return null
        }
        val raw = ByteArrayInputStream(bytes)
        val input = DataInputStream(raw)
        return try {
            if (input.readInt() != MAGIC || input.readInt() != VERSION) return null
            val dim = input.readInt()
            val windowMs = input.readInt()
            val hopMs = input.readInt()
            val count = input.readInt()
            val model = input.readUTF()
            val fingerprint = input.readLong()
            val bodyBytes = raw.available().toLong()
            if (dim <= 0 || count < 0) return null
            // Bounding dim by the body size keeps count * (8 + 4 * dim) inside Long range.
            if (count > 0 && dim > bodyBytes / 4) return null
            if (count.toLong() * (8L + 4L * dim) != bodyBytes) return null
            val starts = LongArray(count)
            val vectors = Array(count) { FloatArray(dim) }
            for (i in 0 until count) {
                starts[i] = input.readLong()
                val v = vectors[i]
                for (k in 0 until dim) v[k] = input.readFloat()
            }
            CachedEmbeddings(model, fingerprint, dim, windowMs, hopMs, starts, vectors)
        } catch (e: IOException) {
            null
        }
    }

    /** True if [c] was embedded by [modelName] from the transcript segments with [fingerprint], on this build's window grid. */
    fun isValidFor(c: CachedEmbeddings, modelName: String, fingerprint: Long): Boolean =
        c.model == modelName && c.fingerprint == fingerprint &&
            c.windowMs == SpeakerClustering.WINDOW_MS && c.hopMs == SpeakerClustering.HOP_MS

    /** Embeds the full windows starting at [startsMs] (ms, from [gridStartsMs]) of [samples] (16 kHz mono) and writes them atomically to [out]. */
    fun extract(
        samples: FloatArray,
        modelName: String,
        fingerprint: Long,
        startsMs: LongArray,
        extractor: SpeakerEmbeddingExtractor,
        out: File,
        isCancelled: () -> Boolean,
        onProgress: (Float) -> Unit,
    ) {
        val rate = AudioDecoder.TARGET_RATE
        val windowSamples = rate * SpeakerClustering.WINDOW_MS / 1000
        val vectors = arrayOfNulls<FloatArray>(startsMs.size)
        for (n in startsMs.indices) {
            if (isCancelled()) throw CancellationException("Cancelled")
            val from = (startsMs[n] * rate / 1000).toInt()
            val stream = extractor.createStream()
            try {
                stream.acceptWaveform(samples.copyOfRange(from, from + windowSamples), rate)
                stream.inputFinished()
                check(extractor.isReady(stream)) { "Embedding window at ${startsMs[n]} ms not ready" }
                vectors[n] = extractor.compute(stream)
            } finally {
                stream.release()
            }
            onProgress((n + 1f) / startsMs.size)
        }
        write(out, modelName, fingerprint, extractor.dim(), startsMs, Array(startsMs.size) { vectors[it]!! })
    }

    private fun write(out: File, modelName: String, fingerprint: Long, dim: Int, startsMs: LongArray, vectors: Array<FloatArray>) {
        out.parentFile?.mkdirs()
        val tmp = File(out.parentFile, out.name + ".tmp")
        DataOutputStream(BufferedOutputStream(tmp.outputStream())).use { o ->
            o.writeInt(MAGIC)
            o.writeInt(VERSION)
            o.writeInt(dim)
            o.writeInt(SpeakerClustering.WINDOW_MS)
            o.writeInt(SpeakerClustering.HOP_MS)
            o.writeInt(startsMs.size)
            o.writeUTF(modelName)
            o.writeLong(fingerprint)
            for (i in startsMs.indices) {
                o.writeLong(startsMs[i])
                for (v in vectors[i]) o.writeFloat(v)
            }
        }
        Files.move(tmp.toPath(), out.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
}

/** Window embeddings read back from a cache file; [startsMs] and [vectors] are parallel arrays. */
internal class CachedEmbeddings(
    val model: String,
    val fingerprint: Long,
    val dim: Int,
    val windowMs: Int,
    val hopMs: Int,
    val startsMs: LongArray,
    val vectors: Array<FloatArray>,
)
