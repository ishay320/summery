package com.ishay.summery.data.repo

/** Pure speaker-index bookkeeping: compaction to 0..N-1 by first appearance, and merging. */
object SpeakerCompaction {
    data class Result(
        /** New speaker per segment startMs; segments without a speaker are absent. */
        val speakerByStartMs: Map<Long, Int>,
        /** Custom names keyed by the new indices. */
        val names: Map<Int, String>,
    )

    fun compact(segments: List<Pair<Long, Int?>>, names: Map<Int, String>): Result {
        val mapping = LinkedHashMap<Int, Int>()
        val bySegment = LinkedHashMap<Long, Int>()
        for ((startMs, speaker) in segments.sortedBy { it.first }) {
            if (speaker == null) continue
            bySegment[startMs] = mapping.getOrPut(speaker) { mapping.size }
        }
        val newNames = HashMap<Int, String>()
        for ((old, name) in names) {
            val new = mapping[old] ?: continue
            if (name.isNotBlank()) newNames[new] = name
        }
        return Result(bySegment, newNames)
    }

    /** Reassigns [from] to [into], drops [from]'s name (keeps [into]'s), then compacts. */
    fun merge(segments: List<Pair<Long, Int?>>, names: Map<Int, String>, from: Int, into: Int): Result {
        if (from == into) return compact(segments, names)
        return compact(
            segments.map { (startMs, speaker) -> startMs to if (speaker == from) into else speaker },
            names - from,
        )
    }
}
