package com.ishay.summery.diarize

import com.ishay.summery.domain.Segment
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Cuts transcript segments where the speaker changes, from per-window speaker labels (embeddings).
 *
 * Only windows fully inside the segment are used: audio beyond a segment's edges is not known for live segments, and
 * straddling windows create false cuts offline. Speech runs of one speaker shorter than [MIN_RUN_MS] are absorbed by
 * the longer neighbour. A cut sits midway between the centres of the last window of the left run and the first window
 * of the right run. At most [MAX_CUTS] boundaries are kept, those whose shorter side is longest. The text is split at the
 * nearest word start when word times exist, else at the speech-proportional position.
 * Parameters are provisional until the lab (lab/exp_Split) finishes; keep them here only.
 */
internal object SpeakerSplitter {
    const val MIN_RUN_MS = 1500L
    const val MIN_SEGMENT_MS = 5000L
    const val MAX_CUTS = 3

    /** A speaker change at [atMs] on the recording timeline: [leftSpeaker] before it, [rightSpeaker] after. */
    class Cut(val atMs: Long, val leftSpeaker: Int, val rightSpeaker: Int)

    /** A maximal run of labelled windows of one speaker: first and last window starts and the window count. */
    private class Run(var speaker: Int, var firstStartMs: Long, var lastStartMs: Long, var windows: Int)

    /** A cut resolved to a word boundary: the first word of the right piece, its time, and the original cut. */
    private class Placed(val word: Int, val atMs: Long, val cut: Cut)

    /**
     * Cuts for one segment. Window i starts at [windowStartsMs][i] and lasts SpeakerClustering.WINDOW_MS; its label is
     * the speaker, or -1 without speech. Only windows inside [segStartMs, segEndMs] count. Returns no cuts for segments
     * shorter than [minSegmentMs]; speech runs shorter than [minRunMs] are absorbed into their neighbours.
     */
    fun findCuts(
        segStartMs: Long,
        segEndMs: Long,
        windowStartsMs: LongArray,
        labels: IntArray,
        hopMs: Int,
        minRunMs: Long = MIN_RUN_MS,
        minSegmentMs: Long = MIN_SEGMENT_MS,
    ): List<Cut> {
        require(labels.size == windowStartsMs.size) { "labels and windowStartsMs need one entry per window" }
        require(hopMs > 0) { "hopMs must be positive" }
        if (segEndMs - segStartMs < minSegmentMs) return emptyList()
        val winMs = SpeakerClustering.WINDOW_MS.toLong()

        val runs = ArrayList<Run>()
        var i = firstWindowFrom(windowStartsMs, segStartMs)
        while (i < windowStartsMs.size && windowStartsMs[i] + winMs <= segEndMs) {
            val speaker = labels[i]
            if (speaker >= 0) {
                val start = windowStartsMs[i]
                val last = runs.lastOrNull()
                if (last != null && last.speaker == speaker) {
                    last.lastStartMs = start
                    last.windows++
                } else {
                    runs += Run(speaker, start, start, 1)
                }
            }
            i++
        }

        while (runs.size > 1) {
            var shortest = 0
            for (j in runs.indices) if (runs[j].windows < runs[shortest].windows) shortest = j
            if (runs[shortest].windows.toLong() * hopMs >= minRunMs) break
            absorb(runs, shortest)
        }
        if (runs.size < 2) return emptyList()

        // Boundary j sits between runs j-1 and j; keep the MAX_CUTS with the longest shorter side (ties: earlier).
        val kept = (1 until runs.size)
            .sortedWith(compareBy<Int>({ -minOf(runs[it - 1].windows, runs[it].windows) }, { it }))
            .take(MAX_CUTS)
            .sorted()
        return kept.map { j ->
            val left = runs[j - 1]
            val right = runs[j]
            // Midpoint of the window centres (start + winMs / 2) of the two windows flanking the boundary.
            Cut((left.lastStartMs + right.firstStartMs) / 2 + winMs / 2, left.speaker, right.speaker)
        }
    }

    /**
     * Pieces of [seg] at [cuts] (in time order). Piece k takes the speaker of the cut before it (the first piece takes
     * the first cut's left speaker). A cut that would leave a piece without words, or not after the previous cut, is
     * dropped. Word-timed segments keep each piece's word starts.
     */
    fun splitSegment(seg: Segment, cuts: List<Cut>): List<Segment> {
        if (cuts.isEmpty()) return listOf(seg)
        val words = seg.text.split(' ')
        val wordStarts = seg.wordStartsMs?.takeIf { it.size == words.size }

        val kept = ArrayList<Placed>()
        var prevWord = 0
        var prevMs = seg.startMs
        for (cut in cuts) {
            val word: Int
            val atMs: Long
            if (wordStarts != null) {
                word = nearestWord(wordStarts, cut.atMs)
                atMs = wordStarts[word].coerceIn(seg.startMs, seg.endMs)
            } else {
                word = proportionalWord(words.size, seg.startMs, seg.endMs, cut.atMs)
                atMs = cut.atMs.coerceIn(seg.startMs, seg.endMs)
            }
            if (word > prevWord && word < words.size && atMs > prevMs && atMs < seg.endMs) {
                kept += Placed(word, atMs, cut)
                prevWord = word
                prevMs = atMs
            }
        }
        if (kept.isEmpty()) return listOf(seg)

        val pieces = ArrayList<Segment>(kept.size + 1)
        var fromWord = 0
        var fromMs = seg.startMs
        for (p in 0..kept.size) {
            val toWord = if (p < kept.size) kept[p].word else words.size
            val toMs = if (p < kept.size) kept[p].atMs else seg.endMs
            val speaker = if (p == 0) kept[0].cut.leftSpeaker else kept[p - 1].cut.rightSpeaker
            pieces += Segment(
                startMs = fromMs,
                endMs = toMs,
                text = words.subList(fromWord, toWord).joinToString(" "),
                speaker = speaker,
                wordStartsMs = wordStarts?.subList(fromWord, toWord)?.toList(),
            )
            fromWord = toWord
            fromMs = toMs
        }
        return pieces
    }

    /** Splits every segment at its own cuts; segments without cuts are returned unchanged. */
    fun splitAll(
        segments: List<Segment>,
        windowStartsMs: LongArray,
        labels: IntArray,
        hopMs: Int,
    ): List<Segment> = segments.flatMap { seg ->
        val cuts = findCuts(seg.startMs, seg.endMs, windowStartsMs, labels, hopMs)
        if (cuts.isEmpty()) listOf(seg) else splitSegment(seg, cuts)
    }

    /** Merges the short run [k] into its longer neighbour (ties: the earlier one), then fuses equal-speaker neighbours. */
    private fun absorb(runs: MutableList<Run>, k: Int) {
        val into = when {
            k == 0 -> 1
            k == runs.lastIndex -> k - 1
            runs[k - 1].windows >= runs[k + 1].windows -> k - 1
            else -> k + 1
        }
        val target = runs[into]
        target.windows += runs[k].windows
        if (into < k) target.lastStartMs = runs[k].lastStartMs else target.firstStartMs = runs[k].firstStartMs
        runs.removeAt(k)

        val t = if (into > k) into - 1 else into
        if (t + 1 < runs.size && runs[t + 1].speaker == runs[t].speaker) {
            runs[t].windows += runs[t + 1].windows
            runs[t].lastStartMs = runs[t + 1].lastStartMs
            runs.removeAt(t + 1)
        }
        if (t > 0 && runs[t - 1].speaker == runs[t].speaker) {
            runs[t - 1].windows += runs[t].windows
            runs[t - 1].lastStartMs = runs[t].lastStartMs
            runs.removeAt(t)
        }
    }

    /** Index of the first window starting at or after [atMs]. */
    private fun firstWindowFrom(startsMs: LongArray, atMs: Long): Int {
        var lo = 0
        var hi = startsMs.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (startsMs[mid] < atMs) lo = mid + 1 else hi = mid
        }
        return lo
    }

    /** Index of the word whose start is closest to [atMs]; ties go to the later word. */
    private fun nearestWord(wordStartsMs: List<Long>, atMs: Long): Int {
        var best = 0
        for (w in wordStartsMs.indices) {
            if (abs(wordStartsMs[w] - atMs) <= abs(wordStartsMs[best] - atMs)) best = w
        }
        return best
    }

    /** Word index at the speech-proportional position of [atMs] within the segment. */
    private fun proportionalWord(wordCount: Int, startMs: Long, endMs: Long, atMs: Long): Int {
        val span = endMs - startMs
        if (span <= 0) return 0
        return (wordCount * (atMs - startMs).toDouble() / span).roundToInt()
    }
}
