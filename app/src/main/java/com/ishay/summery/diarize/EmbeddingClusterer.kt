package com.ishay.summery.diarize

import kotlin.math.sqrt

/**
 * Re-clusters cached window embeddings into speaker turns without running the embedding model again.
 *
 * Clustering is average-linkage agglomerative on cosine distance. Window i owns the time from its start up to the next
 * window's start; the last window owns its full window length. The labelled timeline therefore has no gaps or overlaps.
 * Two smoothing rules follow:
 * - a run shorter than `minDurOnMs` is absorbed into the previous run (the next run for the first one);
 * - a stretch of other speakers shorter than `minDurOffMs` between two turns of the same speaker is filled with that
 *   speaker.
 */
internal object EmbeddingClusterer {

    /**
     * @param numClusters exact number of speakers when > 0. Otherwise merging stops once the closest pair of clusters
     *   is at least [threshold] apart in cosine distance.
     */
    fun turns(
        c: CachedEmbeddings,
        numClusters: Int,
        threshold: Float,
        minDurOnMs: Long,
        minDurOffMs: Long,
    ): List<SpeakerTurn> {
        if (c.vectors.isEmpty()) return emptyList()
        val labels = cluster(c.vectors, numClusters, threshold)
        val runs = absorbShortRuns(windowRuns(c, labels), minDurOnMs)
        val smoothed = fillShortGaps(runs, minDurOffMs)
        val remap = HashMap<Int, Int>()
        return smoothed.map { SpeakerTurn(it.startMs, it.endMs, remap.getOrPut(it.label) { remap.size }) }
    }

    /** One label per window, numbered by first appearance. */
    private fun cluster(vectors: Array<FloatArray>, numClusters: Int, threshold: Float): IntArray {
        val n = vectors.size
        val unit = Array(n) { unitVector(vectors[it]) }
        val dist = FloatArray(n * n)
        for (i in 0 until n) {
            for (j in i + 1 until n) {
                val d = 1f - dot(unit[i], unit[j])
                dist[i * n + j] = d
                dist[j * n + i] = d
            }
        }
        val forced = numClusters > 0
        val target = if (forced) minOf(numClusters, n) else 1
        val limit = if (forced) Float.POSITIVE_INFINITY else threshold
        val linkage = AverageLinkage(n, dist)
        while (linkage.clusterCount > target && linkage.mergeClosest(limit)) {
            // Keep merging until the target count or the distance limit stops it.
        }

        val labelOf = IntArray(n) { -1 }
        val labels = IntArray(n)
        var next = 0
        for (w in 0 until n) {
            val rep = linkage.owner[w]
            if (labelOf[rep] < 0) labelOf[rep] = next++
            labels[w] = labelOf[rep]
        }
        return labels
    }

    /** Each window's label covers [start, next start); the last window covers its full length. Equal neighbours merge. */
    private fun windowRuns(c: CachedEmbeddings, labels: IntArray): List<Run> {
        val n = labels.size
        val runs = ArrayList<Run>(n)
        for (i in 0 until n) {
            val start = c.startsMs[i]
            val end = if (i + 1 < n) minOf(c.startsMs[i + 1], start + c.windowMs) else start + c.windowMs
            if (end > start) runs.add(Run(start, end, labels[i]))
        }
        return coalesce(runs)
    }

    /** Repeatedly absorbs the shortest run below [minMs] into its neighbour (previous, else next). */
    private fun absorbShortRuns(runs0: List<Run>, minMs: Long): List<Run> {
        var runs = runs0
        while (runs.size > 1) {
            var idx = -1
            var shortest = minMs
            for (k in runs.indices) {
                val d = runs[k].durationMs
                if (d < shortest) {
                    shortest = d
                    idx = k
                }
            }
            if (idx < 0) break
            val label = if (idx > 0) runs[idx - 1].label else runs[idx + 1].label
            runs = coalesce(runs.mapIndexed { k, r -> if (k == idx) Run(r.startMs, r.endMs, label) else r })
        }
        return runs
    }

    /** Fills, one at a time, the first stretch shorter than [minMs] that lies between two runs of the same speaker. */
    private fun fillShortGaps(runs0: List<Run>, minMs: Long): List<Run> {
        var runs = runs0
        var gap = findShortGap(runs, minMs)
        while (gap != null) {
            val g = gap
            runs = coalesce(runs.mapIndexed { k, r -> if (k in g.from until g.to) Run(r.startMs, r.endMs, g.label) else r })
            gap = findShortGap(runs, minMs)
        }
        return runs
    }

    private fun findShortGap(runs: List<Run>, minMs: Long): Gap? {
        val lastIndexOf = HashMap<Int, Int>()
        for (k in runs.indices) {
            val label = runs[k].label
            val prev = lastIndexOf[label]
            if (prev != null && runs[k].startMs - runs[prev].endMs < minMs) return Gap(prev + 1, k, label)
            lastIndexOf[label] = k
        }
        return null
    }

    /** Merges neighbouring runs that share a label. */
    private fun coalesce(runs: List<Run>): List<Run> {
        val out = ArrayList<Run>(runs.size)
        for (r in runs) {
            val last = out.lastOrNull()
            if (last != null && last.label == r.label) out[out.size - 1] = Run(last.startMs, r.endMs, r.label)
            else out.add(r)
        }
        return out
    }

    /**
     * Average-linkage agglomerative clustering over a full n*n distance matrix. A cluster is identified by the smallest
     * window index it contains; [owner] maps each window to its cluster's identifier. Each cluster caches its nearest
     * other cluster and only recomputes it when that cluster was merged away, so typical merges cost O(n).
     */
    private class AverageLinkage(private val n: Int, private val dist: FloatArray) {
        private val active = BooleanArray(n) { true }
        private val size = IntArray(n) { 1 }
        private val nearest = IntArray(n)
        private val nearestDist = FloatArray(n)
        val owner = IntArray(n) { it }
        var clusterCount = n
            private set

        init {
            for (i in 0 until n) refreshNearest(i)
        }

        /** Merges the closest pair if its distance is below [limit]. Returns false when no pair qualifies. */
        fun mergeClosest(limit: Float): Boolean {
            var a = -1
            var best = limit
            for (i in 0 until n) {
                if (active[i] && nearestDist[i] < best) {
                    a = i
                    best = nearestDist[i]
                }
            }
            if (a < 0) return false
            val b = nearest[a]
            merge(minOf(a, b), maxOf(a, b))
            return true
        }

        private fun refreshNearest(i: Int) {
            var best = -1
            var bestDist = Float.POSITIVE_INFINITY
            val row = i * n
            for (j in 0 until n) {
                if (j != i && active[j] && dist[row + j] < bestDist) {
                    best = j
                    bestDist = dist[row + j]
                }
            }
            nearest[i] = best
            nearestDist[i] = bestDist
        }

        /** Folds cluster [b] into cluster [a] (a < b). */
        private fun merge(a: Int, b: Int) {
            val na = size[a].toFloat()
            val nb = size[b].toFloat()
            val total = na + nb
            for (k in 0 until n) {
                if (!active[k] || k == a || k == b) continue
                val d = (na * dist[a * n + k] + nb * dist[b * n + k]) / total
                dist[a * n + k] = d
                dist[k * n + a] = d
            }
            active[b] = false
            size[a] += size[b]
            clusterCount--
            for (w in 0 until n) if (owner[w] == b) owner[w] = a

            refreshNearest(a)
            for (k in 0 until n) {
                if (!active[k] || k == a) continue
                if (nearest[k] == a || nearest[k] == b) {
                    refreshNearest(k)
                } else if (dist[k * n + a] < nearestDist[k]) {
                    nearest[k] = a
                    nearestDist[k] = dist[k * n + a]
                }
            }
        }
    }

    private fun unitVector(v: FloatArray): FloatArray {
        var sum = 0.0
        for (x in v) sum += x.toDouble() * x
        val norm = sqrt(sum)
        val out = FloatArray(v.size)
        if (norm > 0.0) for (k in v.indices) out[k] = (v[k] / norm).toFloat()
        return out
    }

    private fun dot(a: FloatArray, b: FloatArray): Float {
        var s = 0f
        for (k in a.indices) s += a[k] * b[k]
        return s
    }

    private class Run(val startMs: Long, val endMs: Long, val label: Int) {
        val durationMs: Long get() = endMs - startMs
    }

    /** Runs [from, to) to be relabelled as [label]. */
    private class Gap(val from: Int, val to: Int, val label: Int)
}
