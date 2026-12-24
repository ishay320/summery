package com.ishay.summery.diarize

import com.ishay.summery.domain.SpeakerProfile
import com.ishay.summery.domain.SpeakerRegistry
import com.ishay.summery.domain.VoiceSource

/** Voice gallery of a saved person: unit exemplars, each with the speech seconds it summarises. */
internal object Gallery {
    private const val ODD_MIN_COS = 0.3

    /** [source] is where the exemplar was saved from; null when read aloud or unknown. A fold keeps the later-added exemplar's source, else the earlier's. */
    class Voice(val centroid: FloatArray, val seconds: Double, val source: VoiceSource? = null)

    /**
     * [voices] plus ([centroid], [seconds]). While there are more than [maxN] exemplars, the two closest (highest cosine)
     * merge into their seconds-weighted unit mean. Returns a new list; [voices] is not modified.
     */
    fun add(
        voices: List<Voice>,
        centroid: FloatArray,
        seconds: Double,
        maxN: Int = SpeakerRegistry.MAX_VOICES,
        source: VoiceSource? = null,
    ): List<Voice> {
        require(maxN >= 1) { "maxN must be at least 1" }
        val out = ArrayList(voices)
        out.add(Voice(centroid, seconds, source))
        while (out.size > maxN) {
            var bi = 0
            var bj = 1
            var best = Double.NEGATIVE_INFINITY
            for (i in out.indices) {
                for (j in i + 1 until out.size) {
                    val cos = SpeakerClustering.dot(out[i].centroid, out[j].centroid)
                    if (cos > best) {
                        best = cos
                        bi = i
                        bj = j
                    }
                }
            }
            val a = out[bi]
            val b = out[bj]
            out[bi] = Voice(
                SpeakerMatcher.combine(listOf(a.centroid, b.centroid), listOf(a.seconds, b.seconds)),
                a.seconds + b.seconds,
                b.source ?: a.source,
            )
            out.removeAt(bj)
        }
        return out
    }

    /**
     * [add] for a voice the user saves. First drops, one at a time, each stored exemplar that is odd: its mean cosine to the
     * rest of the gallery, the new voice included, is below [ODD_MIN_COS] (typically a voice saved under the wrong name).
     * The new voice is never dropped and two exemplars always remain. Returns a new list; [voices] is not modified.
     */
    fun save(
        voices: List<Voice>,
        centroid: FloatArray,
        seconds: Double,
        maxN: Int = SpeakerRegistry.MAX_VOICES,
        source: VoiceSource? = null,
    ): List<Voice> {
        val kept = ArrayList(voices)
        while (kept.size >= 2) {
            var odd = -1
            var lowest = ODD_MIN_COS
            for (i in kept.indices) {
                var sum = SpeakerClustering.dot(kept[i].centroid, centroid)
                for (j in kept.indices) if (j != i) sum += SpeakerClustering.dot(kept[i].centroid, kept[j].centroid)
                val mean = sum / kept.size
                if (mean < lowest) {
                    lowest = mean
                    odd = i
                }
            }
            if (odd < 0) break
            kept.removeAt(odd)
        }
        return add(kept, centroid, seconds, maxN, source)
    }

    /** Highest cosine of [q] to any exemplar; null for an empty gallery. */
    fun score(voices: List<FloatArray>, q: FloatArray): Float? =
        voices.maxOfOrNull { SpeakerClustering.dot(it, q).toFloat() }
}

/** Links speaker centroids of one recording to saved people by their galleries. */
internal object SpeakerMatcher {
    /** The best person must beat the runner-up person by at least this cosine, else the speaker stays unmatched. */
    const val MARGIN = 0.05f

    /**
     * Two speakers of ONE recording are different voices by default, so only the best-scoring cluster of a recording keeps a
     * person; another cluster may share that person only with at least this cosine (the same voice split in two states, e.g.
     * lab: one man's two halves of a long recording score 0.78 to his saved voice, while the other speaker of the room scored
     * 0.56 to it).
     */
    const val SHARE_THRESHOLD = 0.75f

    /**
     * Two clusters that share a person must also sound like each other: a saved gallery can hold a wrong or very different
     * exemplar that pulls in a second speaker. Real data: one voice split in two scored 0.65, two men merged by mistake 0.27.
     */
    const val SHARE_SIMILARITY = 0.5f

    /**
     * For each cluster centroid (unit) the index into [profiles], or -1. A cluster matches the profile with the highest
     * gallery score when that score is >= [threshold] and at least [margin] above the runner-up profile. When several clusters
     * match the same profile only the best one keeps it, the others keep it only when their score is >= [shareThreshold]
     * and their cosine to the best one is >= [SHARE_SIMILARITY].
     */
    fun matchGallery(
        profiles: List<SpeakerProfile>,
        centroids: List<FloatArray>,
        threshold: Float,
        margin: Float = MARGIN,
        shareThreshold: Float = SHARE_THRESHOLD,
    ): IntArray {
        val match = IntArray(centroids.size) { -1 }
        val score = FloatArray(centroids.size)
        for (c in centroids.indices) {
            var best = -1
            var bestScore = Float.NEGATIVE_INFINITY
            var second = Float.NEGATIVE_INFINITY
            for (p in profiles.indices) {
                val s = Gallery.score(profiles[p].voices, centroids[c]) ?: continue
                if (s > bestScore) {
                    second = bestScore
                    bestScore = s
                    best = p
                } else if (s > second) {
                    second = s
                }
            }
            // With a single scored profile the runner-up is -Infinity, so the margin never blocks it.
            if (best >= 0 && bestScore >= threshold && bestScore - second >= margin) {
                match[c] = best
                score[c] = bestScore
            }
        }
        for (p in profiles.indices) {
            val holders = centroids.indices.filter { match[it] == p }
            if (holders.size < 2) continue
            val top = holders.maxByOrNull { score[it] }!!
            for (c in holders) {
                if (c != top && (score[c] < shareThreshold || SpeakerClustering.dot(centroids[c], centroids[top]) < SHARE_SIMILARITY)) {
                    match[c] = -1
                }
            }
        }
        return match
    }

    /** Unit of the sum of seconds_i times the unit centroid_i. */
    fun combine(centroids: List<FloatArray>, seconds: List<Double>): FloatArray {
        require(centroids.isNotEmpty() && centroids.size == seconds.size) { "centroids and seconds must match and be non-empty" }
        val acc = DoubleArray(centroids[0].size)
        for (i in centroids.indices) {
            val c = centroids[i]
            val unit = SpeakerClustering.unitOf(DoubleArray(c.size) { c[it].toDouble() })
            for (j in acc.indices) acc[j] += seconds[i] * unit[j]
        }
        return SpeakerClustering.unitOf(acc)
    }
}
