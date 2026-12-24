package com.ishay.summery.data.repo

import com.ishay.summery.domain.Segment
import com.ishay.summery.domain.SpeakerRegistry

/**
 * Pure combiner for group items: joins the transcripts of several recordings onto one timeline and unifies their
 * speakers. Part i is shifted by the summed duration of the earlier parts; speakers are merged across parts by
 * identical custom name, or by voice when their names do not conflict. Two speakers of the same part are never merged by voice.
 */
object GroupTranscript {
    class Part(
        val durationMs: Long,
        val segments: List<Segment>,
        /** Custom names keyed by the part's local speaker index. */
        val speakerNames: Map<Int, String>,
        /** Voice embeddings keyed by the part's local speaker index. */
        val voices: Map<Int, FloatArray>,
    )

    /** Where an output segment came from: the part index and the segment's startMs inside that part. */
    data class Origin(val partIndex: Int, val partStartMs: Long)

    class Combined(
        val segments: List<Segment>,
        /** Custom names keyed by the global speaker index (0..N-1 by first appearance). */
        val speakerNames: Map<Int, String>,
        /** Per part: local speaker index -> global speaker index. Only locals that have a segment are present. */
        val localToGlobal: List<Map<Int, Int>>,
        /** Output segment startMs -> its origin. */
        val origins: Map<Long, Origin>,
    )

    private class Speaker(var name: String?, var voice: FloatArray?, val parts: HashSet<Int>)

    fun combine(parts: List<Part>): Combined {
        val speakers = ArrayList<Speaker>()
        val out = ArrayList<Segment>()
        val origins = HashMap<Long, Origin>()
        val mappings = ArrayList<Map<Int, Int>>()
        var offset = 0L
        var lastStart: Long? = null
        parts.forEachIndexed { partIndex, part ->
            val localToGlobal = HashMap<Int, Int>()
            for (seg in part.segments.sortedBy { it.startMs }) {
                val local = seg.speaker
                val global = local?.let { l ->
                    localToGlobal.getOrPut(l) {
                        assign(
                            partIndex,
                            part.speakerNames[l]?.trim()?.takeIf { it.isNotEmpty() },
                            part.voices[l]?.let(::unit),
                            speakers,
                        )
                    }
                }
                val start = seg.startMs + offset
                val startMs = if (lastStart != null && start <= lastStart) lastStart + 1 else start
                val delta = startMs - start
                lastStart = startMs
                out += Segment(
                    startMs = startMs,
                    endMs = seg.endMs + offset + delta,
                    text = seg.text,
                    speaker = global,
                    wordStartsMs = seg.wordStartsMs?.map { it + offset + delta },
                )
                origins[startMs] = Origin(partIndex, seg.startMs)
            }
            mappings += localToGlobal
            offset += part.durationMs
        }
        val names = HashMap<Int, String>()
        speakers.forEachIndexed { i, s -> s.name?.let { names[i] = it } }
        return Combined(out, names, mappings, origins)
    }

    /** Returns the global index for a local speaker of [partIndex], joining an existing speaker or creating one. */
    private fun assign(partIndex: Int, name: String?, voice: FloatArray?, speakers: MutableList<Speaker>): Int {
        if (name != null) {
            val byName = speakers.indexOfFirst { it.name?.equals(name, ignoreCase = true) == true }
            if (byName >= 0) {
                speakers[byName].parts += partIndex
                if (speakers[byName].voice == null) speakers[byName].voice = voice
                return byName
            }
        }
        var best = -1
        var bestScore = Float.NEGATIVE_INFINITY
        if (voice != null) {
            speakers.forEachIndexed { i, s ->
                val gv = s.voice ?: return@forEachIndexed
                if (partIndex in s.parts) return@forEachIndexed
                if (name != null && s.name != null) return@forEachIndexed
                val score = dot(gv, voice)
                if (score >= SpeakerRegistry.MATCH_THRESHOLD && score > bestScore) {
                    best = i
                    bestScore = score
                }
            }
        }
        if (best >= 0) {
            val s = speakers[best]
            s.parts += partIndex
            if (s.name == null) s.name = name
            return best
        }
        speakers += Speaker(name, voice, hashSetOf(partIndex))
        return speakers.size - 1
    }

    private fun unit(v: FloatArray): FloatArray? {
        val norm = Math.sqrt(v.sumOf { (it * it).toDouble() }).toFloat()
        if (norm == 0f || norm.isNaN()) return null
        return FloatArray(v.size) { v[it] / norm }
    }

    private fun dot(a: FloatArray, b: FloatArray): Float {
        var s = 0f
        for (i in 0 until minOf(a.size, b.size)) s += a[i] * b[i]
        return s
    }
}
