package com.ishay.summery.transcribe

import java.util.Random
import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VadSegmenterTest {
    private val rate = 16_000

    private fun silence(ms: Int, seed: Long = 1): FloatArray {
        val r = Random(seed)
        return FloatArray(ms * rate / 1000) { (r.nextFloat() - 0.5f) * 0.001f }
    }

    private fun speech(ms: Int): FloatArray =
        FloatArray(ms * rate / 1000) { (0.1 * sin(2.0 * PI * 220.0 * it / rate)).toFloat() }

    private fun concat(vararg parts: FloatArray): FloatArray {
        val out = FloatArray(parts.sumOf { it.size })
        var p = 0
        for (a in parts) {
            System.arraycopy(a, 0, out, p, a.size)
            p += a.size
        }
        return out
    }

    private fun run(audio: FloatArray, offsetMs: Long = 0, chunk: Int = 16_000): Pair<List<SpeechWindow>, Float> {
        val windows = ArrayList<SpeechWindow>()
        val vad = VadSegmenter(VadConfig(), offsetMs) { windows.add(it) }
        var i = 0
        while (i < audio.size) {
            val n = minOf(chunk, audio.size - i)
            vad.push(audio.copyOfRange(i, i + n), n)
            i += n
        }
        vad.flush()
        return windows to vad.speechRatio()
    }

    @Test
    fun pureSilenceYieldsNoWindows() {
        val (windows, ratio) = run(silence(10_000))
        assertTrue(windows.isEmpty())
        assertEquals(0f, ratio, 0.001f)
    }

    @Test
    fun singleBurstIsPaddedAndPositioned() {
        val (windows, ratio) = run(concat(silence(3000), speech(2000), silence(3000, 2)))
        assertEquals(1, windows.size)
        val w = windows[0]
        // starts ~200 ms before the burst at 3000 ms (frame granularity 30 ms)
        assertTrue("offset ${w.offsetMs}", w.offsetMs in 2740..2860)
        // burst + 400 ms hangover + 200 ms pad each side
        assertTrue("duration ${w.durationMs}", w.durationMs in 2700..3000)
        assertTrue(ratio in 0.15f..0.35f)
    }

    @Test
    fun startOffsetShiftsTimeline() {
        val (windows, _) = run(concat(silence(1000), speech(1000), silence(2000, 2)), offsetMs = 60_000)
        assertEquals(1, windows.size)
        assertTrue(windows[0].offsetMs in 60_740L..60_860L)
    }

    @Test
    fun shortGapsAreMergedLongGapsSplit() {
        val merged = run(concat(speech(1000), silence(300), speech(1000), silence(2000, 2))).first
        assertEquals(1, merged.size)
        val split = run(concat(speech(1000), silence(2500), speech(1000), silence(2000, 2))).first
        assertEquals(2, split.size)
        assertTrue(split[1].offsetMs > split[0].offsetMs + split[0].durationMs)
    }

    @Test
    fun blipShorterThanMinSpeechIsDropped() {
        val (windows, _) = run(concat(silence(2000), speech(60), silence(3000, 2)))
        assertTrue(windows.isEmpty())
    }

    @Test
    fun longSpeechIsCutAtSilenceAndNeverExceedsLimit() {
        // 90 s of speech with a 650 ms pause every 10 s: after the 400 ms hangover ~250 ms stays silent (below the 700 ms merge gap),
        // so only the length cut can split the stream, and it must pick those pauses
        val parts = ArrayList<FloatArray>()
        repeat(9) {
            parts.add(speech(9_350))
            parts.add(silence(650, it + 10L))
        }
        parts.add(silence(2000, 99))
        val (windows, _) = run(concat(*parts.toTypedArray()), chunk = 7_919)
        assertTrue(windows.size >= 3)
        for (w in windows) assertTrue("window ${w.durationMs}", w.durationMs <= 30_000)
        for (i in 1 until windows.size) {
            assertTrue(windows[i].offsetMs >= windows[i - 1].offsetMs + windows[i - 1].durationMs - 100)
        }
        // nothing lost: first window starts at the file start, last one reaches the end of speech
        assertTrue(windows.first().offsetMs <= 100)
        val last = windows.last()
        assertTrue(last.offsetMs + last.durationMs >= 89_000)
    }

    @Test
    fun continuousSpeechIsForceCutAt30Seconds() {
        val (windows, _) = run(concat(speech(75_000), silence(2000, 5)))
        assertTrue(windows.size >= 3)
        for (w in windows) assertTrue("window ${w.durationMs}", w.durationMs <= 30_000)
    }
}
