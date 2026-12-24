package com.ishay.summery.diarize

import com.ishay.summery.domain.Segment
import com.ishay.summery.domain.SpeakerProfile
import com.ishay.summery.domain.SpeakerRegistry
import java.util.TreeMap
import kotlin.math.max
import kotlin.math.sqrt

/** Hop between the 2 s windows the live path embeds; 1000 keeps the phone inside its embedding budget (lab/exp_Split). */
internal const val LIVE_HOP_MS = 1000L
/** Live cuts need a speech run of this length on each side and a segment this long (lab/exp_Split: hop 1000). */
internal const val LIVE_MIN_RUN_MS = 1000L
internal const val LIVE_MIN_SEGMENT_MS = 4000L

private const val SPEECH_MIN = 0.5f
/** Segments with less speech never update a centroid; a new cluster needs [NEW_CLUSTER_MIN_S] of speech. */
private const val MIN_UPDATE_S = 1.5
/** Single 2 s windows are too noisy to open a cluster; they attach to the nearest one. */
private const val NEW_CLUSTER_MIN_S = 3.0
/** A segment joins its nearest open cluster when cosine >= 1 - delta_new (delta_new = 0.7). */
private const val JOIN_MIN_COS = 0.4
private const val CAP = 6
private const val MERGE_THR = 0.75
/** Cost of a switch between window speakers in the sticky path; same as SpeakerClustering's smoothing. */
private const val SWITCH_PENALTY = 0.3
private const val RECL_PERIOD_MS = 30_000L
private const val RELABEL_MS = 60_000L
private const val RECL_MIN_SPEECH_S = 60.0
/** Re-clustering clusters at most this many windows (every m-th); the rest take the label of their nearest sampled window. */
private const val RECL_MAX_WINDOWS = 1500
/** A live cluster needs this much speech before it can take a registered name. */
private const val NAME_MIN_S = 6.0

/**
 * Causal speaker labels for finished ASR segments while recording, with a periodic offline re-cluster.
 *
 * Port of lab/exp_Live/algo.py (OnlineSpeakers) and the driving logic of sim.py. Speaker ids are cluster ids: they are
 * stable for the life of a cluster, so after merges or re-clusters the set of ids is not dense; [speakerCount] is the
 * number of open clusters.
 */
internal class LiveSpeakerTracker(private val profiles: List<SpeakerProfile>, private val seed: Long = 0L) {
    class Update(val segmentStartMs: Long, val speaker: Int)

    class Final(val speakerBySegmentStart: Map<Long, Int>, val centroids: List<FloatArray>, val seconds: List<Double>, val names: Map<Int, String>)

    /** Unit-normalised sum of speech seconds times unit embeddings; the centroid is its unit. */
    private class Cluster(val vec: DoubleArray, var sec: Double)

    /**
     * A finished segment or a piece of one; its windows are winEmb[firstWindow until firstWindow + windowCount]. [shown] is the
     * speaker last reported for it, -1 until labelled; [counted] the cluster whose statistics include [emb], -1 for none.
     */
    private class Span(val startMs: Long, val endMs: Long, val firstWindow: Int, val windowCount: Int, val emb: FloatArray?, val durS: Double) {
        var shown = -1
        var counted = -1
    }

    private val clusters = TreeMap<Int, Cluster>()
    private val alias = HashMap<Int, Int>()
    private var nextId = 0
    private var prev = -1
    private val winEmb = ArrayList<FloatArray>()
    private val winFrac = ArrayList<Float>()
    private val winStartMs = ArrayList<Long>()
    private val segs = ArrayList<Span>()
    private var speechS = 0.0
    private var nextReclMs = RECL_PERIOD_MS

    val speakerCount: Int get() = clusters.size

    /**
     * One finished ASR segment. [windows]: embeddings (any norm) of the 2 s windows inside it, [windowStartsMs] their
     * starts, [speechFrac] per window. May be empty: the segment then takes the previous speaker, or no label if there is none.
     * Returns the label of this segment plus label revisions of earlier segments, in time order.
     */
    fun addSegment(startMs: Long, endMs: Long, windowStartsMs: LongArray, windows: Array<FloatArray>, speechFrac: FloatArray): List<Update> {
        require(windowStartsMs.size == windows.size && windows.size == speechFrac.size) { "one start, window and speech share per window" }
        val first = winEmb.size
        for (i in windows.indices) {
            winEmb.add(windows[i].copyOf())
            winFrac.add(speechFrac[i])
            winStartMs.add(windowStartsMs[i])
        }
        val emb = segmentEmbedding(windows, speechFrac)
        val durS = (endMs - startMs) / 1000.0
        val span = Span(startMs, endMs, first, windows.size, emb, durS)
        segs.add(span)
        val idx = segs.lastIndex
        val changes = TreeMap<Int, Int>()
        if (emb != null) {
            speechS += durS
            publish(idx, assign(span, emb), changes)
        } else {
            prevLabel()?.let { publish(idx, it, changes) }
        }
        if (endMs >= nextReclMs) {
            recluster(endMs, changes)
            nextReclMs = (endMs / RECL_PERIOD_MS + 1) * RECL_PERIOD_MS
        }
        for (i in segs.indices) {
            val s = segs[i]
            if (s.shown >= 0) {
                val c = current(s.shown)
                if (c != s.shown) publish(i, c, changes)
            }
        }
        return changes.map { (i, speaker) -> Update(segs[i].startMs, speaker) }
    }

    /**
     * Cuts the segment just added with [addSegment] where its windows change speaker ([SpeakerSplitter]). Null when it
     * stays one piece; otherwise the pieces, with their final speakers, replace the segment in this tracker.
     */
    fun cutAtSpeakerChanges(segment: Segment): List<Segment>? {
        val span = checkNotNull(segs.lastOrNull { it.startMs == segment.startMs }) { "segment ${segment.startMs} was not added" }
        val starts = LongArray(span.windowCount) { winStartMs[span.firstWindow + it] }
        val cuts = SpeakerSplitter.findCuts(
            segment.startMs,
            segment.endMs,
            starts,
            windowLabels(span),
            LIVE_HOP_MS.toInt(),
            minRunMs = LIVE_MIN_RUN_MS,
            minSegmentMs = LIVE_MIN_SEGMENT_MS,
        )
        if (cuts.isEmpty()) return null
        // Cuts can all be dropped (e.g. a one-word text): the segment then stays whole.
        val pieces = SpeakerSplitter.splitSegment(segment, cuts)
        return if (pieces.size < 2) null else applySplit(span, pieces)
    }

    /** Live speaker index -> registered name, for clusters with enough speech whose centroid matches a profile. */
    fun speakerNames(): Map<Int, String> {
        val ids = clusters.keys.toList()
        return nameSpeakers(ids, ids.map { centroid(it) }, ids.map { clusters.getValue(it).sec })
    }

    /**
     * Final offline pass over all collected windows (automatic speaker count). Segments without a labelled window
     * take the label of the nearest labelled segment in time. Pieces of a cut segment are keyed by their own start.
     */
    fun finish(): Final {
        val emb = winEmb.toTypedArray()
        val frac = winFrac.toFloatArray()
        val res = SpeakerClustering.diarizeWindows(emb, frac, seed = seed)
        val lab = IntArray(segs.size) { offlineLabel(segs[it], res.labels) }
        inheritLabels(lab)
        val bySegment = HashMap<Long, Int>()
        val seconds = DoubleArray(res.k)
        for (i in segs.indices) {
            if (lab[i] < 0) continue
            bySegment[segs[i].startMs] = lab[i]
            seconds[lab[i]] += segs[i].durS
        }
        val spoken = segs.indices.filter { lab[it] >= 0 }.map { SpeakerTurn(segs[it].startMs, segs[it].endMs, lab[it]) }
        val centroids = SpeakerClustering.centroids(winStartMs.toLongArray(), emb, frac, res.labels, res.k, spoken)
        val secList = seconds.toList()
        return Final(bySegment, centroids, secList, nameSpeakers((0 until res.k).toList(), centroids, secList))
    }

    private fun publish(i: Int, label: Int, changes: TreeMap<Int, Int>) {
        val s = segs[i]
        if (s.shown != label) {
            s.shown = label
            changes[i] = label
        }
    }

    private fun prevLabel(): Int? {
        if (prev < 0) return null
        val c = current(prev)
        return c.takeIf { it in clusters }
    }

    private fun current(cid: Int): Int {
        var c = cid
        while (c in alias) c = alias.getValue(c)
        return c
    }

    private fun centroid(cid: Int): FloatArray = SpeakerClustering.unitOf(clusters.getValue(cid).vec)

    private fun joins(cos: Double): Boolean = cos >= JOIN_MIN_COS || clusters.size >= CAP

    /** Nearest open cluster and its cosine to [e]; null when there is none. */
    private fun nearest(e: FloatArray): Pair<Int, Double>? {
        var best: Pair<Int, Double>? = null
        for (cid in clusters.keys) {
            val s = SpeakerClustering.dot(centroid(cid), e)
            if (best == null || s > best.second) best = cid to s
        }
        return best
    }

    /** Cluster for a segment against the current state, without changing it; null when no cluster fits. */
    private fun decide(e: FloatArray): Int? {
        val (cid, cos) = nearest(e) ?: return null
        return if (joins(cos)) current(cid) else null
    }

    /** Labels a segment with embedding [e] and updates the state (time order). */
    private fun assign(s: Span, e: FloatArray): Int {
        val near = nearest(e)
        var target = when {
            near == null || (s.durS >= NEW_CLUSTER_MIN_S && !joins(near.second)) -> newCluster(e, s.durS).also { s.counted = it }
            s.durS >= MIN_UPDATE_S -> near.first.also {
                addTo(it, e, s.durS)
                s.counted = it
            }
            else -> near.first
        }
        target = mergeClose(target)
        prev = target
        return target
    }

    private fun newCluster(e: FloatArray, durS: Double): Int {
        val cid = nextId++
        clusters[cid] = Cluster(DoubleArray(e.size) { durS * e[it] }, durS)
        return cid
    }

    private fun addTo(cid: Int, e: FloatArray, w: Double) {
        val c = clusters.getValue(cid)
        for (j in c.vec.indices) c.vec[j] += w * e[j]
        c.sec += w
    }

    /** Merges open clusters whose centroids are at least MERGE_THR apart; the larger one keeps its id. */
    private fun mergeClose(start: Int): Int {
        var cid = start
        for (other in clusters.keys.toList()) {
            if (cid !in clusters) break
            if (other == cid || other !in clusters) continue
            if (SpeakerClustering.dot(centroid(cid), centroid(other)) >= MERGE_THR) {
                val keep: Int
                val gone: Int
                if (clusters.getValue(cid).sec >= clusters.getValue(other).sec) {
                    keep = cid
                    gone = other
                } else {
                    keep = other
                    gone = cid
                }
                val g = clusters.remove(gone)!!
                val k = clusters.getValue(keep)
                for (j in k.vec.indices) k.vec[j] += g.vec[j]
                k.sec += g.sec
                alias[gone] = keep
                cid = keep
            }
        }
        return cid
    }

    /**
     * Replaces span [old] by [pieces] (contiguous, in time order; speaker = a [windowLabels] id, or null). The span's
     * statistics leave their cluster and each piece adds its own windows to its speaker. A speaker that is no open
     * cluster (a new voice inside the segment) opens one; a piece without speech or speaker takes the segment's previous
     * speaker. Everything that can fail is computed before the statistics change. Returns the pieces with their final
     * speakers (null when unknown).
     */
    private fun applySplit(old: Span, pieces: List<Segment>): List<Segment> {
        val planned = pieces.map { p ->
            val lo = windowsFrom(old, p.startMs)
            val n = maxOf(lo, windowsFrom(old, p.endMs)) - lo
            val first = old.firstWindow + lo
            val emb = if (n > 0) segmentEmbedding(Array(n) { winEmb[first + it] }, FloatArray(n) { winFrac[first + it] }) else null
            Span(p.startMs, p.endMs, first, n, emb, (p.endMs - p.startMs) / 1000.0) to (p.speaker ?: -1)
        }
        val idx = segs.indexOfLast { it === old }
        val home = if (old.counted >= 0) current(old.counted).takeIf { it in clusters } else null
        val oldEmb = old.emb
        if (home != null && oldEmb != null) {
            val c = clusters.getValue(home)
            for (j in c.vec.indices) c.vec[j] -= old.durS * oldEmb[j]
            c.sec -= old.durS
        }
        val fallback = if (old.shown >= 0) current(old.shown).takeIf { it in clusters } else null
        val opened = HashMap<Int, Int>()
        val spans = ArrayList<Span>(planned.size)
        for ((span, want) in planned) {
            val emb = span.emb
            var speaker = fallback ?: -1
            if (want >= 0) {
                val id = opened[want] ?: want
                if (id in clusters) {
                    speaker = id
                    if (emb != null && span.durS >= MIN_UPDATE_S) {
                        addTo(id, emb, span.durS)
                        span.counted = id
                    }
                } else if (emb != null) {
                    speaker = newCluster(emb, span.durS)
                    span.counted = speaker
                    opened[want] = speaker
                }
            }
            span.shown = speaker
            spans += span
        }
        segs.removeAt(idx)
        segs.addAll(idx, spans)
        if (home != null && (clusters[home]?.sec ?: 0.0) <= 1e-9) {
            clusters.remove(home)
            val near = oldEmb?.let { e -> clusters.keys.maxByOrNull { SpeakerClustering.dot(centroid(it), e) } } ?: clusters.keys.firstOrNull()
            if (near != null) alias[home] = near
        }
        for (s in spans) {
            val c = if (s.shown >= 0) current(s.shown) else -1
            s.shown = if (c in clusters) c else -1
        }
        spans.lastOrNull()?.shown?.takeIf { it >= 0 }?.let { prev = it }
        return pieces.mapIndexed { i, p -> p.copy(speaker = spans[i].shown.takeIf { it >= 0 }) }
    }

    /** Index within [s] of its first window whose centre is at or after [ms]. */
    private fun windowsFrom(s: Span, ms: Long): Int {
        var k = 0
        while (k < s.windowCount && winStartMs[s.firstWindow + k] + SpeakerClustering.WINDOW_MS / 2L < ms) k++
        return k
    }

    /**
     * Speaker of each window of [s] for [SpeakerSplitter]: -1 without speech, else the open cluster on the sticky path
     * (cost 1 - cosine). While a cluster may still open, [nextId] is a candidate for a new speaker, with cost
     * 1 - JOIN_MIN_COS (the threshold of [joins]).
     */
    private fun windowLabels(s: Span): IntArray {
        val out = IntArray(s.windowCount) { -1 }
        val speech = (0 until s.windowCount).filter { winFrac[s.firstWindow + it] >= SPEECH_MIN }
        if (speech.isEmpty()) return out
        val ids = clusters.keys.toMutableList()
        val cents = ids.map { centroid(it) }
        if (clusters.size < CAP) ids.add(nextId)
        val cost = Array(speech.size) { t ->
            val e = unitWindow(s.firstWindow + speech[t])
            DoubleArray(ids.size) { j -> if (j < cents.size) 1.0 - SpeakerClustering.dot(cents[j], e) else 1.0 - JOIN_MIN_COS }
        }
        val path = stickyPath(cost, SWITCH_PENALTY)
        for (t in speech.indices) out[speech[t]] = ids[path[t]]
        return out
    }

    private fun unitWindow(k: Int): FloatArray {
        val w = winEmb[k]
        val n = norm(w).toFloat()
        return FloatArray(w.size) { w[it] / n }
    }

    /** Minimum-cost state path where each change of state costs [penalty]; ties keep the lower state. */
    private fun stickyPath(cost: Array<DoubleArray>, penalty: Double): IntArray {
        val t = cost.size
        val k = cost[0].size
        val back = Array(t) { IntArray(k) }
        var dp = cost[0].copyOf()
        for (ti in 1 until t) {
            var best = 0
            for (j in 1 until k) if (dp[j] < dp[best]) best = j
            val switchCost = dp[best] + penalty
            val next = DoubleArray(k)
            for (s in 0 until k) {
                val stay = dp[s] <= switchCost
                back[ti][s] = if (stay) s else best
                next[s] = cost[ti][s] + (if (stay) dp[s] else switchCost)
            }
            dp = next
        }
        val path = IntArray(t)
        var s = 0
        for (j in 1 until k) if (dp[j] < dp[s]) s = j
        for (ti in t - 1 downTo 0) {
            path[ti] = s
            if (ti > 0) s = back[ti][s]
        }
        return path
    }

    /**
     * Periodic offline re-clustering of all windows. Only segments ending in the last [RELABEL_MS] are relabelled;
     * older labels stay until a merge or a later re-cluster changes their cluster.
     */
    private fun recluster(nowMs: Long, changes: TreeMap<Int, Int>) {
        if (speechS < RECL_MIN_SPEECH_S) return
        val n = winEmb.size
        val m = (n + RECL_MAX_WINDOWS - 1) / RECL_MAX_WINDOWS
        val sampled = (0 until n step m).toList()
        val subLabels = SpeakerClustering.diarizeWindows(
            Array(sampled.size) { winEmb[sampled[it]] },
            FloatArray(sampled.size) { winFrac[sampled[it]] },
            seed = seed,
        ).labels
        val labels = IntArray(n) { subLabels[minOf(it / m, subLabels.size - 1)] }
        val offline = IntArray(segs.size) { offlineLabel(segs[it], labels) }
        val stats = HashMap<Int, Cluster>()
        val overlap = HashMap<Pair<Int, Int>, Double>()
        for (i in segs.indices) {
            val s = segs[i]
            val m = offline[i]
            if (m < 0) continue
            val e = s.emb ?: continue
            stats.getOrPut(m) { Cluster(DoubleArray(e.size), 0.0) }.let { c ->
                for (j in e.indices) c.vec[j] += s.durS * e[j]
                c.sec += s.durS
            }
            if (s.shown >= 0) {
                val key = m to current(s.shown)
                overlap[key] = (overlap[key] ?: 0.0) + s.durS
            }
        }
        if (stats.isEmpty()) return
        val mapping = replaceClusters(stats, overlap)
        for (i in segs.indices) {
            val s = segs[i]
            s.counted = if (s.emb != null && offline[i] >= 0) mapping.getValue(offline[i]) else -1
        }
        for (i in segs.indices) {
            val s = segs[i]
            if (s.shown < 0 || s.endMs < nowMs - RELABEL_MS) continue
            val cid = (if (offline[i] >= 0) mapping[offline[i]] else null)
                ?: s.emb?.let { decide(it) }
                ?: s.shown
            publish(i, current(cid), changes)
        }
    }

    /**
     * Replaces the open clusters by an offline result. Each offline label takes the open id with the largest overlap
     * (greedy, one-to-one); the rest get fresh ids. Dropped ids alias to the new cluster with the closest centroid.
     */
    private fun replaceClusters(stats: Map<Int, Cluster>, overlap: Map<Pair<Int, Int>, Double>): Map<Int, Int> {
        val old = clusters.keys.associateWith { centroid(it) }
        val mapping = HashMap<Int, Int>()
        val used = HashSet<Int>()
        val order = overlap.entries.sortedWith(
            compareByDescending<Map.Entry<Pair<Int, Int>, Double>> { it.value }
                .thenBy { it.key.first }
                .thenBy { it.key.second },
        )
        for (entry in order) {
            val (n, o) = entry.key
            if (n in mapping || o in used) continue
            mapping[n] = o
            used.add(o)
        }
        clusters.clear()
        for (n in stats.keys.sorted()) {
            val id = mapping.getOrPut(n) { nextId++ }
            clusters[id] = stats.getValue(n)
        }
        if (clusters.isNotEmpty()) {
            for ((o, c) in old) {
                if (o !in clusters) alias[o] = clusters.keys.maxBy { SpeakerClustering.dot(centroid(it), c) }
            }
        }
        return mapping
    }

    private fun offlineLabel(s: Span, labels: IntArray): Int {
        val counts = HashMap<Int, Int>()
        for (w in s.firstWindow until s.firstWindow + s.windowCount) {
            val l = labels[w]
            if (l >= 0) counts[l] = (counts[l] ?: 0) + 1
        }
        return counts.entries.minWithOrNull(compareBy<Map.Entry<Int, Int>>({ -it.value }, { it.key }))?.key ?: -1
    }

    /** Fills -1 entries with the label of the nearest labelled segment in time (previous one on ties). */
    private fun inheritLabels(lab: IntArray) {
        val orig = lab.copyOf()
        for (i in orig.indices) {
            if (orig[i] >= 0) continue
            var p = i - 1
            while (p >= 0 && orig[p] < 0) p--
            var q = i + 1
            while (q < orig.size && orig[q] < 0) q++
            lab[i] = when {
                p < 0 && q >= orig.size -> -1
                p < 0 -> orig[q]
                q >= orig.size -> orig[p]
                max(0L, segs[i].startMs - segs[p].endMs) <= max(0L, segs[q].startMs - segs[i].endMs) -> orig[p]
                else -> orig[q]
            }
        }
    }

    private fun nameSpeakers(ids: List<Int>, centroids: List<FloatArray>, seconds: List<Double>): Map<Int, String> {
        val eligible = ids.indices.filter { seconds[it] >= NAME_MIN_S }
        val matched = SpeakerMatcher.matchGallery(
            profiles,
            eligible.map { centroids[it] },
            SpeakerRegistry.MATCH_THRESHOLD,
        )
        return buildMap {
            eligible.forEachIndexed { j, i -> if (matched[j] >= 0) put(ids[i], profiles[matched[j]].name) }
        }
    }

    /** Speech-weighted mean of the unit windows with speech >= SPEECH_MIN, unit; null when there is none. */
    private fun segmentEmbedding(windows: Array<FloatArray>, speechFrac: FloatArray): FloatArray? {
        var acc: DoubleArray? = null
        for (i in windows.indices) {
            val f = speechFrac[i]
            if (f < SPEECH_MIN) continue
            val w = windows[i]
            val a = acc ?: DoubleArray(w.size)
            acc = a
            val scale = f / norm(w)
            for (j in a.indices) a[j] += scale * w[j]
        }
        return acc?.let { SpeakerClustering.unitOf(it) }
    }

    private fun norm(v: FloatArray): Double {
        var s = 0.0
        for (x in v) s += x.toDouble() * x
        return max(sqrt(s), 1e-12)
    }
}
