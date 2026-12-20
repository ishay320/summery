package com.ishay.summery.transcribe

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ishay.summery.domain.Segment
import com.k2fsa.sherpa.onnx.OnlineRecognizerResult
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.min

/**
 * Diagnoses why transcript segments come out ~20 s long: checks whether sherpa's OnlineRecognizerResult carries one
 * timestamp per token, and what [TokenSegmenter.split] does with the result. Offline path = VadSegmenter windows, one
 * stream each; live path = one endpointed stream fed in 100 ms blocks. Results go to logcat, tag [TAG].
 * Inputs are staged by hand in /data/local/tmp/summery_probe (model copy + recording), see lab/device/results.
 */
@RunWith(AndroidJUnit4::class)
class ZipformerTimestampProbeTest {

    @Test
    fun offlineWindowsFirst90s() {
        val pcm = decodePrefix(PREFIX_MS)
        val windows = ArrayList<SpeechWindow>()
        val vad = VadSegmenter(VadConfig(), 0L) { windows += it }
        var i = 0
        while (i < pcm.size) {
            val n = min(BLOCK, pcm.size - i)
            vad.push(pcm.copyOfRange(i, i + n), n)
            i += n
        }
        vad.flush()
        log("OFF windows=${windows.size} speechRatio=${"%.2f".format(vad.speechRatio())} pcmSec=${pcm.size / 16000.0}")

        val rec = ZipformerEngine.createRecognizer(MODEL, THREADS, endpointDetection = false)
        try {
            for ((idx, w) in windows.withIndex()) {
                val st = rec.createStream("")
                try {
                    st.acceptWaveform(w.samples, SR)
                    st.acceptWaveform(FloatArray(ZipformerEngine.TAIL_PAD_SAMPLES), SR)
                    st.inputFinished()
                    while (rec.isReady(st)) rec.decode(st)
                    val r = rec.getResult(st)
                    val segs = TokenSegmenter.split(r.tokens.asList(), r.timestamps, r.text, w.offsetMs, w.offsetMs + w.durationMs)
                    report("OFF#$idx", w.offsetMs, w.durationMs, r, segs)
                } finally {
                    st.release()
                }
            }
        } finally {
            rec.release()
        }
    }

    /**
     * Accuracy of token timestamps: word starts/ends (tokens with a leading space, sherpa's form of U+2581) against
     * 10 ms energy edges of the same 90 s audio. Lag = token time minus nearest edge, edges within +-1 s only.
     */
    @Test
    fun wordTimingVsEnergy() {
        val pcm = decodePrefix(PREFIX_MS)
        val hop = 160
        val env = DoubleArray(pcm.size / hop) { f ->
            var s = 0.0
            for (k in f * hop until (f + 1) * hop) s += pcm[k].toDouble() * pcm[k]
            10 * log10(s / hop + 1e-12)
        }
        val thr = env.sorted()[env.size / 10] + 10
        val onsets = ArrayList<Double>()
        val offsets = ArrayList<Double>()
        for (f in 1 until env.size) {
            if (env[f - 1] < thr && env[f] >= thr) onsets += f * 0.01
            if (env[f - 1] >= thr && env[f] < thr) offsets += f * 0.01
        }
        val starts = ArrayList<Double>()
        val ends = ArrayList<Double>()
        val vadWindows = ArrayList<SpeechWindow>()
        val vad = VadSegmenter(VadConfig(), 0L) { vadWindows += it }
        var i = 0
        while (i < pcm.size) {
            val n = min(BLOCK, pcm.size - i)
            vad.push(pcm.copyOfRange(i, i + n), n)
            i += n
        }
        vad.flush()
        val rec = ZipformerEngine.createRecognizer(MODEL, THREADS, endpointDetection = false)
        try {
            for (w in vadWindows) {
                val st = rec.createStream("")
                try {
                    st.acceptWaveform(w.samples, SR)
                    st.acceptWaveform(FloatArray(ZipformerEngine.TAIL_PAD_SAMPLES), SR)
                    st.inputFinished()
                    while (rec.isReady(st)) rec.decode(st)
                    val r = rec.getResult(st)
                    val base = w.offsetMs / 1000.0
                    for (k in r.tokens.indices) {
                        val p = r.tokens[k]
                        val isStart = k == 0 || p.startsWith(" ") || p.startsWith("\u2581")
                        if (isStart) starts += base + r.timestamps[k]
                        if (isStart && k > 0) ends += base + r.timestamps[k - 1]
                    }
                    if (r.tokens.isNotEmpty()) ends += base + r.timestamps.last()
                } finally {
                    st.release()
                }
            }
        } finally {
            rec.release()
        }
        log("TIMING envThrDb=${"%.1f".format(thr)} onsets=${onsets.size} offsets=${offsets.size} starts=${starts.size} ends=${ends.size}")
        fun lags(points: List<Double>, edges: List<Double>): List<Double> = points.mapNotNull { t ->
            edges.minByOrNull { abs(it - t) }?.let { e -> if (abs(e - t) <= 1.0) t - e else null }
        }
        fun stats(name: String, lags: List<Double>) {
            val s = lags.sorted()
            if (s.isEmpty()) return log("TIMING $name n=0")
            val within = lags.count { abs(it) <= 0.2 }
            log(
                "TIMING $name n=${s.size} median=${"%.3f".format(s[s.size / 2])} p10=${"%.3f".format(s[s.size / 10])} " +
                    "p90=${"%.3f".format(s[s.size * 9 / 10])} within200ms=${"%.2f".format(within.toDouble() / s.size)}",
            )
        }
        stats("startVsOnset", lags(starts, onsets))
        stats("endVsOffset", lags(ends, offsets))
    }

    @Test
    fun liveStreamFirst90s() {
        val pcm = decodePrefix(PREFIX_MS)
        val rec = ZipformerEngine.createRecognizer(MODEL, THREADS, endpointDetection = true)
        var st = rec.createStream("")
        var streamStartMs = 0L
        var fedMs = 0L
        var utt = 0
        fun take(final: Boolean) {
            val r = rec.getResult(st)
            if (r.text.isBlank()) return
            val segs = TokenSegmenter.split(r.tokens.asList(), r.timestamps, r.text, streamStartMs, fedMs)
            report("LIVE#${utt++}${if (final) "F" else "E"}", streamStartMs, fedMs - streamStartMs, r, segs)
        }
        try {
            var i = 0
            while (i < pcm.size) {
                val n = min(BLOCK, pcm.size - i)
                st.acceptWaveform(pcm.copyOfRange(i, i + n), SR)
                i += n
                fedMs = i * 1000L / SR
                while (rec.isReady(st)) rec.decode(st)
                if (rec.isEndpoint(st)) {
                    take(final = false)
                    rec.reset(st)
                    streamStartMs = fedMs
                }
            }
            st.acceptWaveform(FloatArray(ZipformerEngine.TAIL_PAD_SAMPLES), SR)
            st.inputFinished()
            while (rec.isReady(st)) rec.decode(st)
            take(final = true)
            st.release()
        } finally {
            rec.release()
        }
    }

    private fun report(label: String, startMs: Long, durMs: Long, r: OnlineRecognizerResult, segs: List<Segment>) {
        val ts = r.timestamps
        val mismatch = r.tokens.size != ts.size
        val head = (0 until min(10, r.tokens.size)).joinToString(" ") {
            "${r.tokens[it]}@${if (it < ts.size) "%.2f".format(ts[it]) else "?"}"
        }
        val diffs = (1 until ts.size).map { ts[it] - ts[it - 1] }
        val minDiff = diffs.minOrNull() ?: 0f
        val maxDiff = diffs.maxOrNull() ?: 0f
        log(
            "$label start=${startMs}ms dur=${durMs}ms textLen=${r.text.length} tokens=${r.tokens.size} ts=${ts.size} " +
                "mismatch=$mismatch tsRange=[${"%.2f".format(ts.firstOrNull() ?: -1f)}..${"%.2f".format(ts.lastOrNull() ?: -1f)}] " +
                "dMin=${"%.3f".format(minDiff)} dMax=${"%.3f".format(maxDiff)} segs=${segs.size}",
        )
        val cps = (0 until min(3, r.tokens.size)).joinToString(" ") { k -> r.tokens[k].map { "%04X".format(it.code) }.toString() }
        log("$label codepoints: $cps words=${segs.sumOf { s -> s.text.split(" ").size }} segText=${segs.firstOrNull()?.text?.take(60)}")
        log("$label all: " + (0 until min(r.tokens.size, ts.size)).joinToString(" ") { "${r.tokens[it].replace(' ', '_')}@${"%.2f".format(ts[it])}" })
        log("$label head: $head")
        val durs = segs.map { (it.endMs - it.startMs) / 1000.0 }
        log(
            "$label segDur=${durs.joinToString(",") { "%.2f".format(it) }} " +
                "segs=${segs.joinToString(" | ") { "%.2f-%.2f".format(it.startMs / 1000.0, it.endMs / 1000.0) }}",
        )
    }

    private fun decodePrefix(maxMs: Long): FloatArray {
        val limit = (maxMs * SR / 1000L).toInt()
        val out = FloatArray(limit)
        var n = 0
        AudioDecoder(AUDIO.path).use { d ->
            val block = FloatArray(AudioDecoder.BLOCK_HINT)
            while (n < limit) {
                val read = d.read(block)
                if (read < 0) break
                val take = min(read, limit - n)
                System.arraycopy(block, 0, out, n, take)
                n += take
            }
        }
        return out.copyOf(n)
    }

    private fun log(msg: String) {
        Log.i(TAG, msg)
    }

    private companion object {
        const val TAG = "TsProbe"
        const val SR = 16_000
        const val BLOCK = 1600
        const val PREFIX_MS = 90_000L
        val THREADS = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)
        val MODEL = File("/data/local/tmp/summery_probe/zipformer-he-66m-int8")
        val AUDIO = File("/data/local/tmp/summery_probe/rec.ogg")
    }
}
