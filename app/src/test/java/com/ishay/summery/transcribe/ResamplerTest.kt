package com.ishay.summery.transcribe

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ResamplerTest {

    private fun sine(freq: Double, rate: Int, seconds: Double): FloatArray =
        FloatArray((rate * seconds).toInt()) { (0.5 * sin(2.0 * PI * freq * it / rate)).toFloat() }

    private fun resample(input: FloatArray, inRate: Int, outRate: Int, chunk: Int): FloatArray {
        val out = ArrayList<Float>()
        val rs = StreamingResampler(inRate, outRate) { data, len -> for (i in 0 until len) out.add(data[i]) }
        var i = 0
        while (i < input.size) {
            val n = minOf(chunk, input.size - i)
            rs.push(input.copyOfRange(i, i + n), n)
            i += n
        }
        rs.finish()
        return out.toFloatArray()
    }

    private fun rms(a: FloatArray, from: Int, to: Int): Double {
        var s = 0.0
        for (i in from until to) s += a[i] * a[i]
        return sqrt(s / (to - from))
    }

    @Test
    fun downsample48kTo16kKeepsLengthAndTone() {
        val out = resample(sine(1000.0, 48_000, 2.0), 48_000, 16_000, 4800)
        assertEquals(32_000, out.size)
        for (i in 200 until out.size - 200) {
            val expected = 0.5 * sin(2.0 * PI * 1000.0 * i / 16_000)
            assertEquals(expected, out[i].toDouble(), 0.01)
        }
    }

    @Test
    fun downsample44100To16kKeepsLength() {
        val out = resample(sine(440.0, 44_100, 3.0), 44_100, 16_000, 1000)
        assertEquals(48_000, out.size)
        assertEquals(0.5 / sqrt(2.0), rms(out, 500, out.size - 500), 0.01)
    }

    @Test
    fun toneAboveTargetNyquistIsRemoved() {
        val out = resample(sine(12_000.0, 48_000, 1.0), 48_000, 16_000, 4800)
        assertTrue(rms(out, 300, out.size - 300) < 0.01)
    }

    @Test
    fun upsample8kTo16kDoublesLength() {
        val out = resample(sine(500.0, 8_000, 1.0), 8_000, 16_000, 800)
        assertEquals(16_000, out.size)
        for (i in 200 until out.size - 200) {
            assertEquals(0.5 * sin(2.0 * PI * 500.0 * i / 16_000), out[i].toDouble(), 0.01)
        }
    }

    @Test
    fun chunkingDoesNotChangeOutput() {
        val input = sine(700.0, 48_000, 1.0)
        val whole = resample(input, 48_000, 16_000, input.size)
        val tiny = resample(input, 48_000, 16_000, 97)
        assertArrayEquals(whole, tiny, 1e-6f)
    }

    @Test
    fun sameRateIsPassThrough() {
        val input = sine(300.0, 16_000, 0.5)
        assertArrayEquals(input, resample(input, 16_000, 16_000, 1234), 0f)
    }

    @Test
    fun dcGainIsUnity() {
        val out = resample(FloatArray(48_000) { 0.25f }, 48_000, 16_000, 4800)
        for (i in 100 until out.size - 100) assertTrue(abs(out[i] - 0.25f) < 0.005f)
    }
}
