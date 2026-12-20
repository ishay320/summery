package com.ishay.summery.diarize

import android.app.Instrumentation
import android.os.Bundle
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.ishay.summery.domain.SpeakerStage
import com.ishay.summery.transcribe.AudioDecoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.io.File

/**
 * Inputs and outputs of the on-device tests. `lab/device/push.sh` stages the recordings, the pseudo-transcript JSON and
 * the embedding model in [dir]. Results go to logcat as `RESULT <file> <json>` (tag [TAG]); `lab/device/pull.sh` turns them
 * into files. Nothing is written to the app's files, because connectedAndroidTest uninstalls the app when it ends.
 */
internal object DeviceTestData {
    const val TAG = "SummeryDevice"

    class Recording(val name: String, val file: String, val numSpeakers: Int) {
        val audio: File get() = File(dir, file)
    }

    /** Originals as the app sees them (m4a/ogg through MediaCodec); their segments come from lab/final/cache. */
    val recordings = listOf(
        Recording("2-another", "2-another.m4a", 2),
        Recording("2-people", "2-people.m4a", 2),
        Recording("3-people", "3-people.ogg", 3),
    )

    /** Staged inputs, world-readable on the phone so the test process reads them without run-as. */
    val dir = File("/data/local/tmp/summery_test")

    val embeddingModel: String get() = File(dir, "wespeaker_en_voxceleb_resnet34_LM.onnx").path

    /** Same thread policy as the app's DiarizerImpl.defaultThreads. */
    val threads: Int get() = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)

    /** Pseudo-transcript speech segments `[startMs, endMs]` of [name] as parallel arrays. */
    fun segments(name: String): Pair<LongArray, LongArray> {
        val rows = Json.parseToJsonElement(File(dir, "${name}_segments.json").readText()).jsonArray
        val starts = LongArray(rows.size) { rows[it].jsonArray[0].jsonPrimitive.long }
        val ends = LongArray(rows.size) { rows[it].jsonArray[1].jsonPrimitive.long }
        return starts to ends
    }

    fun audioDurationMs(file: File): Long = AudioDecoder(file.path).use { it.durationMs }

    /**
     * 16 kHz mono through the app's [AudioDecoder], the same path the diarizer uses; at most the first [maxMs] of audio.
     */
    fun decodeAll(file: File, maxMs: Long = Long.MAX_VALUE): FloatArray {
        AudioDecoder(file.path).use { d ->
            val limit = if (maxMs == Long.MAX_VALUE) Int.MAX_VALUE else (maxMs * AudioDecoder.TARGET_RATE / 1000L).toInt()
            var buf = FloatArray(minOf(limit.toLong(), d.durationMs * AudioDecoder.TARGET_RATE / 1000L + AudioDecoder.TARGET_RATE).toInt())
            var n = 0
            val block = FloatArray(AudioDecoder.BLOCK_HINT)
            while (n < limit) {
                val read = d.read(block)
                if (read < 0) break
                val take = minOf(read, limit - n)
                if (n + take > buf.size) buf = buf.copyOf(maxOf(n + take, buf.size + buf.size / 4))
                System.arraycopy(block, 0, buf, n, take)
                n += take
            }
            return if (n == buf.size) buf else buf.copyOf(n)
        }
    }

    /** Embedding caches live in cacheDir: they are rebuilt after each uninstall, which is the price of not keeping data. */
    fun cacheFile(rec: Recording): File =
        File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "test_data/cache/${rec.name}.emb")

    /** Timings of one [embed] run; decode ends when DiarizeEngine reports ANALYZING. */
    class Embedded(val durationMs: Long, val decodeMs: Double, val embedMs: Double, val threads: Int) {
        val wallMs: Double get() = decodeMs + embedMs
        /** Real-time factor: wall time per second of audio. */
        val rtf: Double get() = wallMs / durationMs
    }

    /** Runs DiarizeEngine (decode, then windowed embedding into [cacheFile]) on [rec] from scratch. */
    fun embed(rec: Recording): Embedded {
        check(File(embeddingModel).isFile) { "embedding model missing: $embeddingModel" }
        val (starts, ends) = segments(rec.name)
        val durationMs = audioDurationMs(rec.audio)
        val cache = cacheFile(rec).apply { parentFile!!.mkdirs(); delete() }
        val request = DiarizeRequest(
            audioPath = rec.audio.path,
            embeddingModel = embeddingModel,
            threads = threads,
            durationMs = durationMs,
            embeddingCachePath = cache.path,
            segmentStartsMs = starts,
            segmentEndsMs = ends,
        )
        var analysisStartNs = 0L
        val t0 = System.nanoTime()
        DiarizeEngine.run(request, { false }) { stage, _, _ ->
            if (stage == SpeakerStage.ANALYZING && analysisStartNs == 0L) analysisStartNs = System.nanoTime()
        }
        val t1 = System.nanoTime()
        check(analysisStartNs != 0L) { "${rec.name}: DiarizeEngine never reached ANALYZING" }
        return Embedded(durationMs, (analysisStartNs - t0) / 1e6, (t1 - analysisStartNs) / 1e6, request.threads)
    }

    /** The embedding cache of [rec] if it exists and was built by this model from this recording's segments. */
    fun validCache(rec: Recording): CachedEmbeddings? {
        val (starts, ends) = segments(rec.name)
        return EmbeddingCache.read(cacheFile(rec))
            ?.takeIf { EmbeddingCache.isValidFor(it, embeddingModel, EmbeddingCache.fingerprint(starts, ends)) }
    }

    /** [validCache], embedding [rec] first when there is none. */
    fun ensureCache(rec: Recording): CachedEmbeddings =
        validCache(rec) ?: run {
            embed(rec)
            checkNotNull(validCache(rec)) { "${rec.name}: embedding cache invalid after embed" }
        }

    /** Logs to logcat and streams the line to the instrumentation output, so a long run is not mistaken for a hang. */
    fun report(msg: String) {
        Log.i(TAG, msg)
        InstrumentationRegistry.getInstrumentation().sendStatus(
            0,
            Bundle().apply { putString(Instrumentation.REPORT_KEY_STREAMRESULT, "$msg\n") },
        )
    }

    /** One logcat line per result file (short enough for a single logcat entry); pull.sh splits them back out. */
    fun writeResult(name: String, json: JsonObject) {
        Log.i(TAG, "RESULT $name $json")
    }
}
