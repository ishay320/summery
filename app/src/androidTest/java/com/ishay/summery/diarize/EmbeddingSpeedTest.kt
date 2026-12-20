package com.ishay.summery.diarize

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ishay.summery.transcribe.AudioDecoder
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * Cost of one 2 s embedding window on the phone at 1, 2 and 4 threads. Every thread count embeds the same voiced
 * windows (speech share >= 0.5 as in DiarizeEngine), spread evenly over 2-people.
 */
@RunWith(AndroidJUnit4::class)
class EmbeddingSpeedTest {
    @Test
    fun embeddingCostPerWindowByThreadCount() {
        val rec = DeviceTestData.recordings.first { it.name == "2-people" }
        val samples = DeviceTestData.decodeAll(rec.audio)
        val (segStarts, segEnds) = DeviceTestData.segments(rec.name)
        val grid = EmbeddingCache.gridStartsMs(samples.size)
        val speech = SpeakerClustering.speechFraction(grid, SpeakerClustering.WINDOW_MS, segStarts, segEnds)
        val voiced = grid.filterIndexed { i, _ -> speech[i] >= SPEECH_MIN }
        val total = WARMUP + TIMED
        assertTrue("need $total voiced windows, have ${voiced.size}", voiced.size >= total)
        val picks = LongArray(total) { voiced[it * voiced.size / total] }

        var reference: List<FloatArray>? = null
        val perThread = buildJsonArray {
            for (threads in THREADS) {
                val extractor = SpeakerEmbeddingExtractor(
                    null,
                    SpeakerEmbeddingExtractorConfig(
                        model = DeviceTestData.embeddingModel,
                        numThreads = threads,
                        debug = false,
                        provider = "cpu",
                    ),
                )
                try {
                    for (startMs in picks.copyOfRange(0, WARMUP)) embed(extractor, samples, startMs)
                    val t0 = System.nanoTime()
                    val vectors = picks.copyOfRange(WARMUP, total).map { embed(extractor, samples, it) }
                    val elapsedMs = (System.nanoTime() - t0) / 1e6
                    assertTrue("non-finite embedding at $threads threads", vectors.all { v -> v.all { it.isFinite() } })
                    val base = reference ?: vectors.also { reference = it }
                    val diff = base.indices.maxOf { i -> maxAbsDiff(base[i], vectors[i]) }
                    val msPerWindow = elapsedMs / TIMED
                    DeviceTestData.report(
                        "embed threads=$threads dim=${vectors.first().size} " +
                            "ms/window=${"%.1f".format(msPerWindow)} total=${"%.0f".format(elapsedMs)}ms " +
                            "maxAbsDiffVs1=${"%.2e".format(diff)}",
                    )
                    add(
                        buildJsonObject {
                            put("num_threads", threads)
                            put("dim", vectors.first().size)
                            put("ms_per_window", msPerWindow)
                            put("total_ms", elapsedMs)
                            put("max_abs_diff_vs_1_thread", diff.toDouble())
                        },
                    )
                } finally {
                    extractor.release()
                }
            }
        }
        writeResult(perThread)
    }

    private fun writeResult(perThread: JsonArray) {
        DeviceTestData.writeResult(
            "embedding_speed.json",
            buildJsonObject {
                put("recording", "2-people")
                put("model", "wespeaker_en_voxceleb_resnet34_LM")
                put("window_ms", SpeakerClustering.WINDOW_MS)
                put("warmup_windows", WARMUP)
                put("timed_windows", TIMED)
                put("threads", perThread)
            },
        )
    }

    private fun embed(extractor: SpeakerEmbeddingExtractor, samples: FloatArray, startMs: Long): FloatArray {
        val from = (startMs * AudioDecoder.TARGET_RATE / 1000L).toInt()
        val windowSamples = AudioDecoder.TARGET_RATE * SpeakerClustering.WINDOW_MS / 1000
        val stream = extractor.createStream()
        try {
            stream.acceptWaveform(samples.copyOfRange(from, from + windowSamples), AudioDecoder.TARGET_RATE)
            stream.inputFinished()
            check(extractor.isReady(stream)) { "Embedding window at $startMs ms not ready" }
            return extractor.compute(stream)
        } finally {
            stream.release()
        }
    }

    private fun maxAbsDiff(a: FloatArray, b: FloatArray): Float {
        var m = 0f
        for (i in a.indices) m = maxOf(m, abs(a[i] - b[i]))
        return m
    }

    private companion object {
        val THREADS = listOf(1, 2, 4)
        const val WARMUP = 3
        const val TIMED = 60
        /** As DiarizeEngine.SPEECH_MIN: a window is embedded when at least this share of it is speech. */
        const val SPEECH_MIN = 0.5f
    }
}
