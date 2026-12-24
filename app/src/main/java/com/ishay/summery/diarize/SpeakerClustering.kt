package com.ishay.summery.diarize

import java.util.Random
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sqrt

/**
 * Speaker clustering of 2 s / 0.5 s-hop window embeddings. Port of lab/final/speakerid.py: the speaker count comes from
 * silhouette scores of k-means partitions over the purified windows, then labels are smoothed by sticky Viterbi and
 * speakers below [MIN_SHARE] are merged into their nearest neighbour.
 */
internal object SpeakerClustering {
    const val WINDOW_MS = 2000
    const val HOP_MS = 500

    private const val SPEECH_MIN = 0.5f
    private const val PURITY = 0.8f
    private const val KMAX = 6
    private const val SIL_MAX = 1500
    private const val K1_SIL = 0.2
    private const val N_INIT = 3
    private const val KMEANS_ITERS = 100
    private const val SWITCH_PENALTY = 0.3
    private const val MIN_SHARE = 0.03
    private const val VOICE_MIN_COVERAGE = 0.95f
    private const val VOICE_TRIM = 0.10

    /** [labels] per window (-1 = no speech); [k] speakers, labels are 0 until k in order of first appearance. */
    class Result(val labels: IntArray, val k: Int)

    /** nSpeakers > 0 forces k (single-speaker rule and min-share merge are skipped). Embeddings may be non-unit. */
    fun diarizeWindows(emb: Array<FloatArray>, speechFrac: FloatArray, nSpeakers: Int = 0, seed: Long = 0L): Result {
        val n = emb.size
        require(speechFrac.size == n) { "emb and speechFrac must have one row per window" }
        val e = unitRows(emb)
        val speech = BooleanArray(n) { speechFrac[it] >= SPEECH_MIN }
        var pure = BooleanArray(n) { speechFrac[it] >= PURITY }
        if (pure.count { it } < 2) pure = speech
        val idx = (0 until n).filter { pure[it] }.toIntArray()
        val labels = IntArray(n) { -1 }
        if (idx.isEmpty()) return Result(labels, 0)
        val x = Array(idx.size) { e[idx[it]] }
        val lab = when {
            nSpeakers > 1 -> renumber(kmeans(x, nSpeakers, Random(seed)))
            nSpeakers == 1 -> IntArray(x.size)
            else -> chooseLabels(x, seed)
        }
        for (i in idx.indices) labels[idx[i]] = lab[i]
        val rest = (0 until n).filter { speech[it] && !pure[it] }
        if (rest.isNotEmpty()) {
            val centers = centroidsOf(e, speechFrac, labels, labelCount(labels))
            for (i in rest) labels[i] = nearest(e[i], centers)
        }
        smoothLabels(e, speechFrac, labels)
        val out = if (nSpeakers > 0) renumber(labels) else mergeSmall(e, speechFrac, renumber(labels))
        return Result(out, labelCount(out))
    }

    /**
     * The stored voice of each of the [k] speakers: a unit vector, all zeros for a speaker with no window. [labels] gives each
     * window's speaker (-1 = none) and [speech] the stretches each speaker talks. Of a speaker's windows only those at least
     * [VOICE_MIN_COVERAGE] inside that speaker's own speech count, so windows straddling a speaker change or a pause stay out
     * (all of them count when none qualifies). The [VOICE_TRIM] share least similar to their mean is then dropped and the
     * rest are averaged, weighted by speech fraction. Chosen on real recordings, see lab/exp_Outliers.
     */
    fun centroids(
        startsMs: LongArray,
        emb: Array<FloatArray>,
        speechFrac: FloatArray,
        labels: IntArray,
        k: Int,
        speech: List<SpeakerTurn>,
    ): List<FloatArray> {
        require(startsMs.size == emb.size && speechFrac.size == emb.size && labels.size == emb.size) { "one row per window" }
        val e = unitRows(emb)
        val dim = if (e.isEmpty()) 0 else e[0].size
        val similarity = DoubleArray(e.size)
        return List(k) { speaker ->
            val own = speech.filter { it.speaker == speaker }
            val coverage = speechFraction(
                startsMs,
                WINDOW_MS,
                LongArray(own.size) { own[it].startMs },
                LongArray(own.size) { own[it].endMs },
            )
            val mine = labels.indices.filter { labels[it] == speaker && speechFrac[it] > 0f }
            val inside = mine.filter { coverage[it] >= VOICE_MIN_COVERAGE }.ifEmpty { mine }
            val mean = weightedMean(e, speechFrac, inside, dim)
            val dropped = (inside.size * VOICE_TRIM).toInt()
            if (dropped == 0) {
                mean
            } else {
                for (i in inside) similarity[i] = dot(e[i], mean)
                weightedMean(e, speechFrac, inside.sortedByDescending { similarity[it] }.subList(0, inside.size - dropped), dim)
            }
        }
    }

    /** Unit mean of the [rows] of [e] (already unit) weighted by [w]; zeros when [rows] is empty. */
    private fun weightedMean(e: Array<FloatArray>, w: FloatArray, rows: List<Int>, dim: Int): FloatArray {
        val sum = DoubleArray(dim)
        for (i in rows) {
            val wi = w[i].toDouble()
            val row = e[i]
            for (j in 0 until dim) sum[j] += wi * row[j]
        }
        return unitOf(sum)
    }

    /** Speech seconds per speaker: sum of speech fraction times [hopMs]. */
    fun speakerSeconds(speechFrac: FloatArray, labels: IntArray, k: Int, hopMs: Int = HOP_MS): List<Double> {
        val sums = DoubleArray(k)
        for (i in labels.indices) if (labels[i] >= 0) sums[labels[i]] += speechFrac[i].toDouble()
        return sums.map { it * hopMs / 1000.0 }
    }

    /**
     * Turns from window labels. A window owns [start_i, start_{i+1}) when the next window is at most [hopMs] later,
     * else [start_i, start_i + hopMs); the last window owns [WINDOW_MS]. Adjacent windows of one speaker merge when
     * the gap to the turn end is at most [hopMs]; a -1 window ends the current turn.
     */
    fun labelsToTurns(startsMs: LongArray, labels: IntArray, hopMs: Int = HOP_MS): List<SpeakerTurn> {
        val n = startsMs.size
        require(labels.size == n) { "startsMs and labels must have one row per window" }
        require(hopMs > 0) { "hopMs must be positive" }
        for (i in 1 until n) require(startsMs[i] > startsMs[i - 1]) { "window starts must be increasing" }
        val turns = ArrayList<SpeakerTurn>()
        var open = false
        for (i in 0 until n) {
            val lab = labels[i]
            if (lab < 0) {
                open = false
                continue
            }
            val start = startsMs[i]
            val end = when {
                i + 1 < n && startsMs[i + 1] - start <= hopMs -> startsMs[i + 1]
                i + 1 < n -> start + hopMs
                else -> start + WINDOW_MS
            }
            if (open && turns.last().speaker == lab && start - turns.last().endMs <= hopMs) {
                val last = turns.last()
                turns[turns.lastIndex] = last.copy(endMs = max(last.endMs, end))
            } else {
                turns.add(SpeakerTurn(start, end, lab))
            }
            open = true
        }
        return turns
    }

    /**
     * Speech fraction per window [start, start + windowMs): covered length of the union of the segments divided by
     * [windowMs]. Segments may be unsorted and may overlap.
     */
    fun speechFraction(startsMs: LongArray, windowMs: Int, segStartsMs: LongArray, segEndsMs: LongArray): FloatArray {
        require(segStartsMs.size == segEndsMs.size) { "segment starts and ends must match" }
        val order = segStartsMs.indices.filter { segEndsMs[it] > segStartsMs[it] }.sortedBy { segStartsMs[it] }
        val s = LongArray(order.size)
        val e = LongArray(order.size)
        var m = 0
        for (idx in order) {
            val a = segStartsMs[idx]
            val b = segEndsMs[idx]
            if (m > 0 && a <= e[m - 1]) {
                if (b > e[m - 1]) e[m - 1] = b
            } else {
                s[m] = a
                e[m] = b
                m++
            }
        }
        val cum = LongArray(m + 1)
        for (j in 0 until m) cum[j + 1] = cum[j] + (e[j] - s[j])
        return FloatArray(startsMs.size) { i ->
            val a = startsMs[i]
            val b = a + windowMs
            val covered = coveredBefore(s, e, cum, m, b) - coveredBefore(s, e, cum, m, a)
            (covered.toDouble() / windowMs).toFloat()
        }
    }

    /** Covered samples of the disjoint sorted segments [s, e) (first [m]) that lie before [t]. */
    private fun coveredBefore(s: LongArray, e: LongArray, cum: LongArray, m: Int, t: Long): Long {
        var lo = 0
        var hi = m
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (s[mid] < t) lo = mid + 1 else hi = mid
        }
        if (lo == 0) return 0L
        return cum[lo - 1] + (min(e[lo - 1], t) - s[lo - 1])
    }

    internal fun dot(a: FloatArray, b: FloatArray): Double {
        var s = 0.0
        for (j in a.indices) s += a[j].toDouble() * b[j]
        return s
    }

    internal fun unitOf(v: DoubleArray): FloatArray {
        var s = 0.0
        for (x in v) s += x * x
        val inv = 1.0 / max(sqrt(s), 1e-12)
        return FloatArray(v.size) { (v[it] * inv).toFloat() }
    }

    private fun unitRows(emb: Array<FloatArray>): Array<FloatArray> = Array(emb.size) { i ->
        toDoubles(emb[i]).let { unitOf(it) }
    }

    private fun toDoubles(v: FloatArray): DoubleArray = DoubleArray(v.size) { v[it].toDouble() }

    private fun labelCount(labels: IntArray): Int = (labels.maxOrNull() ?: -1) + 1

    /** Labels >= 0 mapped to 0.. by first appearance; -1 stays. */
    private fun renumber(labels: IntArray): IntArray {
        val top = labels.maxOrNull() ?: -1
        val map = IntArray(top + 1) { -1 }
        var next = 0
        return IntArray(labels.size) { i ->
            val l = labels[i]
            if (l < 0) {
                -1
            } else {
                if (map[l] < 0) map[l] = next++
                map[l]
            }
        }
    }

    /** Unit centroids of the rows [e] (already unit) weighted by [w] over windows with label >= 0. */
    private fun centroidsOf(e: Array<FloatArray>, w: FloatArray, labels: IntArray, k: Int): Array<FloatArray> {
        val d = if (e.isEmpty()) 0 else e[0].size
        val sums = Array(k) { DoubleArray(d) }
        for (i in labels.indices) {
            val c = labels[i]
            if (c < 0) continue
            val wi = w[i].toDouble()
            val row = e[i]
            val acc = sums[c]
            for (j in 0 until d) acc[j] += wi * row[j]
        }
        return Array(k) { unitOf(sums[it]) }
    }

    private fun nearest(row: FloatArray, centers: Array<FloatArray>): Int {
        var best = 0
        var bestDot = Double.NEGATIVE_INFINITY
        for (c in centers.indices) {
            val s = dot(row, centers[c])
            if (s > bestDot) {
                bestDot = s
                best = c
            }
        }
        return best
    }

    private fun smoothLabels(e: Array<FloatArray>, w: FloatArray, labels: IntArray) {
        val k = labelCount(labels)
        if (k < 2) return
        val centers = centroidsOf(e, w, labels, k)
        val idx = labels.indices.filter { labels[it] >= 0 }.toIntArray()
        val t = idx.size
        val cost = DoubleArray(t * k)
        for (ti in 0 until t) {
            for (s in 0 until k) cost[ti * k + s] = 1.0 - dot(e[idx[ti]], centers[s])
        }
        val path = viterbi(cost, t, k, SWITCH_PENALTY)
        for (ti in 0 until t) labels[idx[ti]] = path[ti]
    }

    /** Sticky Viterbi: min over paths of sum(cost[t, s_t]) + penalty per change; [cost] is row-major t x k. */
    private fun viterbi(cost: DoubleArray, t: Int, k: Int, penalty: Double): IntArray {
        val path = IntArray(t)
        if (t == 0) return path
        var dp = DoubleArray(k) { cost[it] }
        var next = DoubleArray(k)
        val back = IntArray(t * k)
        for (ti in 1 until t) {
            var jBest = 0
            for (j in 1 until k) if (dp[j] < dp[jBest]) jBest = j
            val switchCost = dp[jBest] + penalty
            for (s in 0 until k) {
                val stay = dp[s] <= switchCost
                back[ti * k + s] = if (stay) s else jBest
                next[s] = cost[ti * k + s] + (if (stay) dp[s] else switchCost)
            }
            val tmp = dp
            dp = next
            next = tmp
        }
        var last = argminIndex(dp)
        path[t - 1] = last
        for (ti in t - 1 downTo 1) {
            last = back[ti * k + last]
            path[ti - 1] = last
        }
        return path
    }

    private fun argminIndex(v: DoubleArray): Int {
        var best = 0
        for (i in 1 until v.size) if (v[i] < v[best]) best = i
        return best
    }

    /** Repeatedly merges the smallest speaker below [MIN_SHARE] (share of labelled windows) into its nearest centroid. */
    private fun mergeSmall(e: Array<FloatArray>, w: FloatArray, start: IntArray): IntArray {
        var labels = start
        while (true) {
            val k = labelCount(labels)
            val counts = IntArray(k)
            var total = 0
            for (l in labels) {
                if (l >= 0) {
                    counts[l]++
                    total++
                }
            }
            val present = (0 until k).filter { counts[it] > 0 }
            if (present.size < 2) return labels
            val small = present.minByOrNull { counts[it] }!!
            if (counts[small].toDouble() / total >= MIN_SHARE) return labels
            val centers = centroidsOf(e, w, labels, k)
            var target = -1
            var bestDot = Double.NEGATIVE_INFINITY
            for (c in present) {
                if (c == small) continue
                val s = dot(centers[small], centers[c])
                if (s > bestDot) {
                    bestDot = s
                    target = c
                }
            }
            val merged = labels.copyOf()
            for (i in merged.indices) if (merged[i] == small) merged[i] = target
            labels = renumber(merged)
        }
    }

    /**
     * Speaker count and labels of unit embeddings [x] (all purified windows). Silhouette over at most [SIL_MAX]
     * evenly spaced windows; ties go to the smaller k; a best silhouette below [K1_SIL] means one speaker.
     */
    private fun chooseLabels(x: Array<FloatArray>, seed: Long): IntArray {
        val n = x.size
        if (n < 2) return IntArray(n)
        val rng = Random(seed)
        val sub = subsampleIndices(n)
        val m = sub.size
        val dist = FloatArray(m * m)
        for (i in 0 until m) {
            for (j in i until m) {
                val d = max(1.0 - dot(x[sub[i]], x[sub[j]]), 0.0).toFloat()
                dist[i * m + j] = d
                dist[j * m + i] = d
            }
        }
        var bestScore = Double.NEGATIVE_INFINITY
        var bestLab: IntArray? = null
        for (k in 2..min(KMAX, n)) {
            val lab = renumber(kmeans(x, k, rng))
            val subLab = renumber(IntArray(m) { lab[sub[it]] })
            val ks = labelCount(subLab)
            if (ks < 2) continue
            val score = silhouette(dist, m, subLab, ks)
            if (score > bestScore) {
                bestScore = score
                bestLab = lab
            }
        }
        val best = bestLab
        return if (best == null || bestScore < K1_SIL) IntArray(n) else best
    }

    private fun subsampleIndices(n: Int): IntArray {
        if (n <= SIL_MAX) return IntArray(n) { it }
        val step = (n - 1).toDouble() / (SIL_MAX - 1)
        return IntArray(SIL_MAX) { round(it * step).toInt() }
    }

    /** Mean silhouette for a row-major m x m distance matrix and labels 0 until k (no empty cluster). */
    private fun silhouette(dist: FloatArray, m: Int, lab: IntArray, k: Int): Double {
        val cnt = IntArray(k)
        for (l in lab) cnt[l]++
        val sums = DoubleArray(k)
        var total = 0.0
        for (i in 0 until m) {
            if (cnt[lab[i]] <= 1) continue
            sums.fill(0.0)
            val row = i * m
            for (j in 0 until m) sums[lab[j]] += dist[row + j]
            val own = lab[i]
            val a = sums[own] / (cnt[own] - 1)
            var b = Double.POSITIVE_INFINITY
            for (c in 0 until k) if (c != own) b = min(b, sums[c] / cnt[c])
            total += (b - a) / max(max(a, b), 1e-12)
        }
        return total / m
    }

    /** Lloyd k-means with k-means++ seeding; best of [N_INIT] restarts by within-cluster sum of squares. */
    private fun kmeans(x: Array<FloatArray>, k: Int, rng: Random): IntArray {
        val n = x.size
        if (k == 1) return IntArray(n)
        var bestLab = IntArray(n)
        var bestW = Double.POSITIVE_INFINITY
        repeat(N_INIT) {
            val centers = seedPlusPlus(x, k, rng)
            val lab = IntArray(n) { -1 }
            var w = 0.0
            for (iter in 0 until KMEANS_ITERS) {
                var changed = false
                w = 0.0
                for (i in 0 until n) {
                    var best = 0
                    var bestD = Double.POSITIVE_INFINITY
                    for (c in 0 until k) {
                        val d = sqDist(x[i], centers[c])
                        if (d < bestD) {
                            bestD = d
                            best = c
                        }
                    }
                    if (best != lab[i]) {
                        lab[i] = best
                        changed = true
                    }
                    w += bestD
                }
                if (!changed) break
                updateCenters(x, lab, centers)
            }
            if (w < bestW) {
                bestW = w
                bestLab = lab
            }
        }
        return bestLab
    }

    private fun seedPlusPlus(x: Array<FloatArray>, k: Int, rng: Random): Array<DoubleArray> {
        val n = x.size
        val centers = ArrayList<DoubleArray>(k)
        centers.add(toDoubles(x[rng.nextInt(n)]))
        val d2 = DoubleArray(n) { sqDist(x[it], centers[0]) }
        repeat(k - 1) {
            var total = 0.0
            for (v in d2) total += v
            val pick = if (total > 0.0) {
                var r = rng.nextDouble() * total
                var p = n - 1
                for (i in 0 until n) {
                    r -= d2[i]
                    if (r < 0.0) {
                        p = i
                        break
                    }
                }
                p
            } else {
                rng.nextInt(n)
            }
            val c = toDoubles(x[pick])
            centers.add(c)
            for (i in 0 until n) d2[i] = min(d2[i], sqDist(x[i], c))
        }
        return centers.toTypedArray()
    }

    private fun updateCenters(x: Array<FloatArray>, lab: IntArray, centers: Array<DoubleArray>) {
        val k = centers.size
        val d = centers[0].size
        val sums = Array(k) { DoubleArray(d) }
        val cnt = IntArray(k)
        for (i in x.indices) {
            val c = lab[i]
            cnt[c]++
            val s = sums[c]
            val row = x[i]
            for (j in 0 until d) s[j] += row[j].toDouble()
        }
        for (c in 0 until k) {
            if (cnt[c] == 0) continue
            for (j in 0 until d) centers[c][j] = sums[c][j] / cnt[c]
        }
    }

    private fun sqDist(a: FloatArray, c: DoubleArray): Double {
        var s = 0.0
        for (j in a.indices) {
            val t = a[j] - c[j]
            s += t * t
        }
        return s
    }
}
