package com.ishay.summery.diarize

import com.ishay.summery.domain.Segment

/** One diarization speech turn; [speaker] is sherpa's arbitrary cluster label. */
data class SpeakerTurn(val startMs: Long, val endMs: Long, val speaker: Int)

/**
 * Maps diarization turns onto transcript segments. A segment gets the speaker with the largest total overlap
 * (so a segment spanning a speaker change goes to the majority speaker; splitting segments is out of scope).
 * Ties go to the speaker whose overlapping turn starts first. A segment in a gap takes the nearest turn within
 * [MAX_GAP_MS], else stays unassigned. Labels are compacted to 0..N-1 in order of first appearance in the transcript.
 */
object SpeakerAssigner {
    const val MAX_GAP_MS = 1500L

    /** Returns segment.startMs -> speaker index. Segments without a speaker are absent. */
    fun assign(segments: List<Segment>, turns: List<SpeakerTurn>, maxGapMs: Long = MAX_GAP_MS): Map<Long, Int> {
        if (turns.isEmpty() || segments.isEmpty()) return emptyMap()
        val sorted = turns.filter { it.endMs > it.startMs }.sortedWith(compareBy({ it.startMs }, { it.endMs }))
        if (sorted.isEmpty()) return emptyMap()
        // prefixMaxEnd[i] = max end among sorted[0..i]; monotonic, so binary search finds the first turn that can still overlap.
        val prefixMaxEnd = LongArray(sorted.size)
        var running = Long.MIN_VALUE
        for (i in sorted.indices) {
            running = maxOf(running, sorted[i].endMs)
            prefixMaxEnd[i] = running
        }

        val raw = LinkedHashMap<Long, Int>()
        for (segment in segments.sortedBy { it.startMs }) {
            val speaker = speakerFor(segment, sorted, prefixMaxEnd, maxGapMs) ?: continue
            raw[segment.startMs] = speaker
        }

        val remap = HashMap<Int, Int>()
        val result = LinkedHashMap<Long, Int>(raw.size)
        for ((start, label) in raw) result[start] = remap.getOrPut(label) { remap.size }
        return result
    }

    private fun speakerFor(segment: Segment, turns: List<SpeakerTurn>, prefixMaxEnd: LongArray, maxGapMs: Long): Int? {
        val overlap = HashMap<Int, Long>()
        val firstStart = HashMap<Int, Long>()
        var i = firstIndexEndingAfter(prefixMaxEnd, segment.startMs)
        while (i < turns.size && turns[i].startMs < segment.endMs) {
            val t = turns[i]
            val o = minOf(segment.endMs, t.endMs) - maxOf(segment.startMs, t.startMs)
            if (o > 0) {
                overlap[t.speaker] = (overlap[t.speaker] ?: 0L) + o
                if (t.speaker !in firstStart) firstStart[t.speaker] = t.startMs
            }
            i++
        }
        if (overlap.isNotEmpty()) {
            return overlap.entries
                .sortedWith(compareBy({ -it.value }, { firstStart.getValue(it.key) }, { it.key }))
                .first().key
        }
        return nearest(segment, turns, maxGapMs)
    }

    private fun nearest(segment: Segment, turns: List<SpeakerTurn>, maxGapMs: Long): Int? {
        var best: SpeakerTurn? = null
        var bestDistance = Long.MAX_VALUE
        for (t in turns) {
            val distance = when {
                t.endMs <= segment.startMs -> segment.startMs - t.endMs
                t.startMs >= segment.endMs -> t.startMs - segment.endMs
                else -> 0L
            }
            // turns are sorted by start, so strict < keeps the earlier turn on equal distance
            if (distance < bestDistance) {
                bestDistance = distance
                best = t
            }
        }
        return if (best != null && bestDistance <= maxGapMs) best.speaker else null
    }

    private fun firstIndexEndingAfter(prefixMaxEnd: LongArray, startMs: Long): Int {
        var lo = 0
        var hi = prefixMaxEnd.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (prefixMaxEnd[mid] > startMs) hi = mid else lo = mid + 1
        }
        return lo
    }

    /** Speakers with less than this share of the total speaking time are treated as clustering noise and merged away. */
    const val MIN_SPEAKER_SHARE = 0.02

    /**
     * Clustering often leaves one or two spurious "speakers" that talk for a few seconds. Segments of speakers below
     * [minShare] of the total talk time are given to the neighbouring speaker (previous kept speaker, else the next),
     * then labels are compacted to 0..N-1 by first appearance. Never merges away every speaker.
     */
    fun mergeTinySpeakers(segments: List<Segment>, assignment: Map<Long, Int>, minShare: Double = MIN_SPEAKER_SHARE): Map<Long, Int> {
        if (assignment.isEmpty()) return assignment
        val ordered = segments.filter { it.startMs in assignment }.sortedBy { it.startMs }
        val talk = HashMap<Int, Long>()
        for (s in ordered) talk[assignment.getValue(s.startMs)] = (talk[assignment.getValue(s.startMs)] ?: 0L) + (s.endMs - s.startMs).coerceAtLeast(0)
        val total = talk.values.sum().coerceAtLeast(1)
        val tiny = talk.filter { it.value.toDouble() / total < minShare }.keys
        if (tiny.isEmpty() || tiny.size >= talk.size) return assignment

        val labels = ordered.map { assignment.getValue(it.startMs) }.toMutableList()
        for (i in labels.indices) {
            if (labels[i] !in tiny) continue
            labels[i] = labels.subList(0, i).lastOrNull { it !in tiny }
                ?: labels.subList(i + 1, labels.size).first { it !in tiny }
        }
        val remap = HashMap<Int, Int>()
        val result = LinkedHashMap<Long, Int>()
        for ((i, s) in ordered.withIndex()) result[s.startMs] = remap.getOrPut(labels[i]) { remap.size }
        return result
    }
}
