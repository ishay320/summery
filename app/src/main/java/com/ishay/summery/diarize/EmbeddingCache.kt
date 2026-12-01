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
 * Speaker embeddings of overlapping windows of one recording, saved so clustering can be re-run with other parameters
 * without decoding and embedding the audio again. Windows start at 0 and step by [HOP_MS]; only full windows are stored.
 *
 * File layout (big-endian, java.io.Data*): magic Int, version Int, dim Int, windowMs Int, hopMs Int, count Int,
 * modelName UTF, then per window: startMs Long followed by dim floats.
 */
internal object EmbeddingCache {
    const val WINDOW_MS = 2000
    const val HOP_MS = 500
    private const val MAGIC = 0x53504B45 // "SPKE"
    private const val VERSION = 1

    fun file(filesDir: File, recordingId: Long): File = File(filesDir, "speakers/$recordingId.emb")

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
            CachedEmbeddings(model, dim, windowMs, hopMs, starts, vectors)
        } catch (e: IOException) {
            null
        }
    }

    /** True if [c] was embedded by [modelName] using the window and hop this build expects. */
    fun isValidFor(c: CachedEmbeddings, modelName: String): Boolean =
        c.model == modelName && c.windowMs == WINDOW_MS && c.hopMs == HOP_MS

    /** Embeds every full window of [samples] (16 kHz mono) and writes the result atomically to [out]. */
    fun extract(
        samples: FloatArray,
        modelName: String,
        extractor: SpeakerEmbeddingExtractor,
        out: File,
        isCancelled: () -> Boolean,
        onProgress: (Float) -> Unit,
    ) {
        val rate = AudioDecoder.TARGET_RATE
        val windowSamples = rate * WINDOW_MS / 1000
        val hopSamples = rate * HOP_MS / 1000
        val count = if (samples.size < windowSamples) 0 else (samples.size - windowSamples) / hopSamples + 1
        val starts = LongArray(count)
        val vectors = arrayOfNulls<FloatArray>(count)
        for (i in 0 until count) {
            if (isCancelled()) throw CancellationException("Cancelled")
            val from = i * hopSamples
            val stream = extractor.createStream()
            try {
                stream.acceptWaveform(samples.copyOfRange(from, from + windowSamples), rate)
                stream.inputFinished()
                check(extractor.isReady(stream)) { "Embedding window $i not ready" }
                vectors[i] = extractor.compute(stream)
            } finally {
                stream.release()
            }
            starts[i] = from * 1000L / rate
            onProgress((i + 1f) / count)
        }
        write(out, modelName, extractor.dim(), starts, Array(count) { vectors[it]!! })
    }

    private fun write(out: File, modelName: String, dim: Int, starts: LongArray, vectors: Array<FloatArray>) {
        out.parentFile?.mkdirs()
        val tmp = File(out.parentFile, out.name + ".tmp")
        DataOutputStream(BufferedOutputStream(tmp.outputStream())).use { o ->
            o.writeInt(MAGIC)
            o.writeInt(VERSION)
            o.writeInt(dim)
            o.writeInt(WINDOW_MS)
            o.writeInt(HOP_MS)
            o.writeInt(starts.size)
            o.writeUTF(modelName)
            for (i in starts.indices) {
                o.writeLong(starts[i])
                for (v in vectors[i]) o.writeFloat(v)
            }
        }
        Files.move(tmp.toPath(), out.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
}

/** Window embeddings read back from a cache file; [startsMs] and [vectors] are parallel arrays. */
internal class CachedEmbeddings(
    val model: String,
    val dim: Int,
    val windowMs: Int,
    val hopMs: Int,
    val startsMs: LongArray,
    val vectors: Array<FloatArray>,
)
