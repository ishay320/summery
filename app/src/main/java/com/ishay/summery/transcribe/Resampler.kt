package com.ishay.summery.transcribe

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

fun interface FloatSink {
    fun accept(data: FloatArray, length: Int)
}

/**
 * Streaming polyphase windowed-sinc (Blackman) resampler, mono float. Pure Kotlin.
 *
 * Output sample k is centred at input position k*inRate/outRate. The integer/fractional split is exact
 * (Long arithmetic), so there is no drift over multi-hour streams. The fractional part picks one of
 * [PHASES] pre-computed filter rows. Cutoff is below min(in, out)/2, so downsampling is anti-aliased.
 * Only ~one filter length of input history is kept; output is handed to [sink] in blocks of [OUT_CHUNK].
 * The array passed to the sink is reused: copy what you need before returning.
 */
class StreamingResampler(
    private val inRate: Int,
    private val outRate: Int,
    private val sink: FloatSink,
) {
    private val passThrough = inRate == outRate
    private val half: Int
    private val taps: Int
    private val table: FloatArray

    init {
        require(inRate > 0 && outRate > 0) { "sample rates must be positive" }
        val cutoff = min(1.0, outRate.toDouble() / inRate) * CUTOFF_FACTOR
        half = ceil(ZEROS / cutoff).toInt()
        taps = 2 * half
        table = FloatArray(PHASES * taps)
        for (p in 0 until PHASES) {
            val frac = p.toDouble() / PHASES
            var sum = 0.0
            for (j in 0 until taps) {
                val t = j - (half - 1) - frac
                val x = t * cutoff
                val sinc = if (abs(x) < 1e-12) 1.0 else sin(PI * x) / (PI * x)
                val u = t / half
                val w = if (abs(u) >= 1.0) 0.0 else 0.42 + 0.5 * cos(PI * u) + 0.08 * cos(2.0 * PI * u)
                val v = cutoff * sinc * w
                table[p * taps + j] = v.toFloat()
                sum += v
            }
            for (j in 0 until taps) table[p * taps + j] = (table[p * taps + j] / sum).toFloat()
        }
    }

    private var buf = FloatArray(taps + 16384)
    private var bufLen = half
    private var bufStart = -half.toLong()
    private var nextOut = 0L
    private var limitOut = Long.MAX_VALUE
    private var finished = false
    private val outBuf = FloatArray(OUT_CHUNK)
    private var outFill = 0

    fun push(input: FloatArray, length: Int) {
        if (length <= 0) return
        check(!finished) { "push after finish" }
        if (passThrough) {
            sink.accept(input, length)
            return
        }
        ensureCapacity(length)
        System.arraycopy(input, 0, buf, bufLen, length)
        bufLen += length
        process()
    }

    /** Flushes the filter tail. Total output length is floor(totalInput * outRate / inRate). */
    fun finish() {
        if (finished) return
        finished = true
        if (passThrough) return
        limitOut = (bufStart + bufLen) * outRate / inRate
        ensureCapacity(half)
        java.util.Arrays.fill(buf, bufLen, bufLen + half, 0f)
        bufLen += half
        process()
        flushOut()
    }

    private fun ensureCapacity(extra: Int) {
        if (bufLen + extra > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, bufLen + extra))
    }

    private fun process() {
        var k = nextOut
        val endIdx = bufStart + bufLen
        val data = buf
        while (k < limitOut) {
            val prod = k * inRate
            var base = prod / outRate
            val rem = prod - base * outRate
            var phase = ((rem * PHASES + outRate / 2) / outRate).toInt()
            if (phase >= PHASES) {
                phase = 0
                base++
            }
            if (base + half >= endIdx) break
            val first = (base - (half - 1) - bufStart).toInt()
            val row = phase * taps
            var acc = 0f
            for (j in 0 until taps) acc += data[first + j] * table[row + j]
            if (outFill == outBuf.size) flushOut()
            outBuf[outFill++] = acc
            k++
        }
        nextOut = k
        val keepFrom = k * inRate / outRate - (half - 1)
        val drop = min((keepFrom - bufStart).toInt(), bufLen)
        if (drop > 0) {
            System.arraycopy(buf, drop, buf, 0, bufLen - drop)
            bufLen -= drop
            bufStart += drop
        }
        if (outFill > 0) flushOut()
    }

    private fun flushOut() {
        if (outFill > 0) {
            val n = outFill
            outFill = 0
            sink.accept(outBuf, n)
        }
    }

    companion object {
        const val OUT_CHUNK = 4096
        private const val PHASES = 512
        private const val ZEROS = 8.0
        private const val CUTOFF_FACTOR = 0.97
    }
}
