package com.ishay.summery.transcribe

import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min

data class VadConfig(
    val sampleRate: Int = 16_000,
    val frameMs: Int = 30,
    /** Length of the rolling history used for the noise-floor percentile. */
    val floorWindowMs: Int = 10_000,
    val floorPercentile: Float = 0.10f,
    val marginDb: Float = 8f,
    val minSpeechDb: Float = -50f,
    /** Until this much history exists the floor is capped at [warmupFloorCapDb] so speech at t=0 is not mistaken for noise. */
    val warmupMs: Int = 3_000,
    val warmupFloorCapDb: Float = -45f,
    /** The floor never rises above this, so sustained loud speech with rare pauses is not learned as "noise". */
    val maxFloorDb: Float = -40f,
    val hangoverMs: Int = 400,
    val padMs: Int = 200,
    val mergeGapMs: Int = 700,
    /** From here on a window is cut at the longest silence of the last [cutSearchMs]. */
    val softMaxMs: Int = 28_000,
    val hardMaxMs: Int = 30_000,
    val cutSearchMs: Int = 6_000,
    /** A window needs at least this much raw above-threshold audio, else it is noise and dropped. */
    val minSpeechMs: Int = 150,
)

/** [offsetMs] is the position of samples[0] on the original file timeline. */
class SpeechWindow(val offsetMs: Long, val samples: FloatArray, val sampleRate: Int) {
    val durationMs: Long get() = samples.size * 1000L / sampleRate
}

/**
 * Streaming energy VAD + window builder. Pure Kotlin (no Android types).
 * Feed 16 kHz mono float via [push]; speech windows (<= hardMaxMs) are delivered to [onWindow]; call [flush] at EOF.
 * Memory is bounded by one window (~2 MB) regardless of input length.
 */
class VadSegmenter(
    private val config: VadConfig = VadConfig(),
    /** Timeline position of the first pushed sample (resume point). */
    private val startOffsetMs: Long = 0L,
    private val onWindow: (SpeechWindow) -> Unit,
) {
    private val fs = config.sampleRate * config.frameMs / 1000
    private fun frames(ms: Int) = (ms + config.frameMs - 1) / config.frameMs
    private val hangoverFrames = frames(config.hangoverMs)
    private val padFrames = frames(config.padMs)
    private val gapFrames = frames(config.mergeGapMs)
    private val softFrames = config.softMaxMs / config.frameMs
    private val hardFrames = config.hardMaxMs / config.frameMs
    private val cutSearchFrames = frames(config.cutSearchMs)
    private val minRawFrames = frames(config.minSpeechMs)
    private val histFrames = max(1, config.floorWindowMs / config.frameMs)
    private val warmupFrames = frames(config.warmupMs)

    private val frameBuf = FloatArray(fs)
    private var frameFill = 0

    private val hist = FloatArray(histFrames)
    private val sortScratch = FloatArray(histFrames)
    private var histCount = 0
    private var histPos = 0
    private var floorDb = config.warmupFloorCapDb
    private var hangoverLeft = 0

    private val winSamples = FloatArray((hardFrames + 2) * fs)
    private val winSmooth = BooleanArray(hardFrames + 2)
    private val winRaw = BooleanArray(hardFrames + 2)
    private var n = 0
    private var winStartFrame = 0L
    private var lastSpeech = -1

    private var totalFrames = 0L
    private var speechFrames = 0L

    fun push(samples: FloatArray, length: Int) {
        var i = 0
        while (i < length) {
            val take = min(fs - frameFill, length - i)
            System.arraycopy(samples, i, frameBuf, frameFill, take)
            frameFill += take
            i += take
            if (frameFill == fs) {
                frameFill = 0
                onFrame()
            }
        }
    }

    /** End of input: processes the partial frame and emits the pending window. */
    fun flush() {
        if (frameFill > 0) {
            java.util.Arrays.fill(frameBuf, frameFill, fs, 0f)
            frameFill = 0
            onFrame()
        }
        if (lastSpeech >= 0) emitUpTo(n)
        n = 0
        lastSpeech = -1
    }

    /** Fraction of processed audio classified as speech (including hangover), 0..1. */
    fun speechRatio(): Float = if (totalFrames == 0L) 0f else speechFrames.toFloat() / totalFrames

    private fun onFrame() {
        var sum = 0.0
        for (i in 0 until fs) {
            val v = frameBuf[i]
            sum += v * v
        }
        val db = 10f * log10((sum / fs + 1e-12).toFloat())
        updateFloor(db)
        val raw = db > max(floorDb + config.marginDb, config.minSpeechDb)
        if (raw) hangoverLeft = hangoverFrames
        val smooth = raw || hangoverLeft > 0
        if (!raw && hangoverLeft > 0) hangoverLeft--

        totalFrames++
        if (smooth) speechFrames++
        System.arraycopy(frameBuf, 0, winSamples, n * fs, fs)
        winSmooth[n] = smooth
        winRaw[n] = raw
        n++

        if (smooth) {
            lastSpeech = n - 1
        } else if (lastSpeech < 0) {
            if (n > padFrames) dropFront(n - padFrames)
        } else if (n - 1 - lastSpeech >= gapFrames) {
            emitUpTo(n)
            dropFront(max(0, n - padFrames))
        }
        if (lastSpeech >= 0 && n >= softFrames) lengthCut()
    }

    private fun updateFloor(db: Float) {
        hist[histPos] = db
        histPos = (histPos + 1) % histFrames
        if (histCount < histFrames) histCount++
        if (histCount <= 33 || totalFrames % 10 == 0L) {
            System.arraycopy(hist, 0, sortScratch, 0, histCount)
            java.util.Arrays.sort(sortScratch, 0, histCount)
            var f = sortScratch[min(histCount - 1, (histCount * config.floorPercentile).toInt())]
            f = min(f, config.maxFloorDb)
            if (histCount < warmupFrames) f = min(f, config.warmupFloorCapDb)
            floorDb = f
        }
    }

    private fun lengthCut() {
        val searchStart = max(0, n - cutSearchFrames)
        var bestStart = -1
        var bestLen = 0
        var runStart = -1
        for (i in searchStart..n) {
            val silent = i < n && !winSmooth[i]
            if (silent) {
                if (runStart < 0) runStart = i
            } else if (runStart >= 0) {
                if (i - runStart > bestLen) {
                    bestLen = i - runStart
                    bestStart = runStart
                }
                runStart = -1
            }
        }
        val force = n >= hardFrames
        val cut = when {
            bestLen >= MIN_CUT_RUN || (force && bestLen >= 1) -> bestStart + bestLen / 2
            force -> n
            else -> return
        }
        emitUpTo(cut)
        dropFront(cut)
        normalizeLeading()
    }

    private fun emitUpTo(end: Int) {
        var last = end - 1
        while (last >= 0 && !winSmooth[last]) last--
        if (last < 0) return
        val e = min(end, last + 1 + padFrames)
        var raw = 0
        for (i in 0 until e) if (winRaw[i]) raw++
        if (raw < minRawFrames) return
        onWindow(
            SpeechWindow(
                offsetMs = startOffsetMs + winStartFrame * config.frameMs,
                samples = winSamples.copyOfRange(0, e * fs),
                sampleRate = config.sampleRate,
            ),
        )
    }

    private fun dropFront(k: Int) {
        if (k <= 0) return
        val kk = min(k, n)
        if (kk < n) {
            System.arraycopy(winSamples, kk * fs, winSamples, 0, (n - kk) * fs)
            System.arraycopy(winSmooth, kk, winSmooth, 0, n - kk)
            System.arraycopy(winRaw, kk, winRaw, 0, n - kk)
        }
        n -= kk
        winStartFrame += kk
        lastSpeech = -1
        for (i in 0 until n) if (winSmooth[i]) lastSpeech = i
    }

    private fun normalizeLeading() {
        var first = -1
        for (i in 0 until n) {
            if (winSmooth[i]) {
                first = i
                break
            }
        }
        if (first < 0) {
            if (n > padFrames) dropFront(n - padFrames)
        } else if (first > padFrames) {
            dropFront(first - padFrames)
        }
    }

    private companion object {
        const val MIN_CUT_RUN = 3
    }
}
