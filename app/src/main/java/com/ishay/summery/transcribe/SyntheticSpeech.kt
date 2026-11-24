package com.ishay.summery.transcribe

import java.util.Random
import kotlin.math.PI
import kotlin.math.sin

/** Deterministic speech-like test signal (16 kHz mono): glottal-style harmonics, formant weighting, syllable-rate AM, light noise. */
object SyntheticSpeech {
    fun generate(durationMs: Int, sampleRate: Int = 16_000): FloatArray {
        val n = (durationMs.toLong() * sampleRate / 1000).toInt()
        val rnd = Random(42)
        val out = FloatArray(n)
        var phase = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / sampleRate
            val f0 = 120.0 + 25.0 * sin(2.0 * PI * 0.7 * t)
            phase += 2.0 * PI * f0 / sampleRate
            var v = 0.0
            for (h in 1..24) {
                val f = f0 * h
                val formant = 1.0 / (1.0 + ((f - 700.0) / 400.0).let { it * it }) + 0.6 / (1.0 + ((f - 1800.0) / 600.0).let { it * it })
                v += formant / h * sin(h * phase)
            }
            val syllable = 0.5 + 0.5 * sin(2.0 * PI * 4.0 * t)
            out[i] = (0.25 * v * syllable + 0.01 * (rnd.nextDouble() - 0.5)).toFloat().coerceIn(-1f, 1f)
        }
        return out
    }
}
