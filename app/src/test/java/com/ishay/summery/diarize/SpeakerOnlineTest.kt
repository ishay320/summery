package com.ishay.summery.diarize

import com.ishay.summery.domain.Segment
import com.ishay.summery.domain.SpeakerProfile
import com.ishay.summery.domain.SpeakerRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.DataInputStream

class SpeakerOnlineTest {

    private class Fixture(val hopMs: Int, val startsMs: LongArray, val speechFrac: FloatArray, val emb: Array<FloatArray>)

    /** A pseudo ASR segment: windows [first, first + count) of a fixture. */
    private class PseudoSegment(val startMs: Long, val endMs: Long, val first: Int, val count: Int)

    private val winMs = SpeakerClustering.WINDOW_MS.toLong()
    private val maxSpanMs = 8000L
    private val files = listOf("2-another", "2-people", "3-people")
    private val expectedK = mapOf("2-another" to 2, "2-people" to 2, "3-people" to 3)

    private fun loadFixture(name: String): Fixture {
        val stream = javaClass.classLoader!!.getResourceAsStream("diarize/$name.bin") ?: error("missing fixture $name")
        return DataInputStream(BufferedInputStream(stream)).use { input ->
            val hop = input.readInt()
            val n = input.readInt()
            val dim = input.readInt()
            val starts = LongArray(n) { input.readLong() }
            val frac = FloatArray(n) { input.readFloat() }
            val emb = Array(n) { FloatArray(dim) { input.readFloat() } }
            Fixture(hop, starts, frac, emb)
        }
    }

    /** Runs of consecutive windows with speech >= 0.5 (same hop), each spanning at most 8 s. */
    private fun segmentsOf(fx: Fixture): List<PseudoSegment> {
        val out = ArrayList<PseudoSegment>()
        val n = fx.startsMs.size
        var i = 0
        while (i < n) {
            if (fx.speechFrac[i] < 0.5f) {
                i++
                continue
            }
            var j = i
            while (j + 1 < n &&
                fx.speechFrac[j + 1] >= 0.5f &&
                fx.startsMs[j + 1] - fx.startsMs[j] == fx.hopMs.toLong() &&
                fx.startsMs[j + 1] + winMs - fx.startsMs[i] <= maxSpanMs
            ) {
                j++
            }
            out.add(PseudoSegment(fx.startsMs[i], fx.startsMs[j] + winMs, i, j - i + 1))
            i = j + 1
        }
        return out
    }

    private fun feed(tracker: LiveSpeakerTracker, fx: Fixture, segments: List<PseudoSegment>): List<LiveSpeakerTracker.Update> {
        val updates = ArrayList<LiveSpeakerTracker.Update>()
        for (s in segments) {
            val starts = LongArray(s.count) { fx.startsMs[s.first + it] }
            val windows = Array(s.count) { fx.emb[s.first + it] }
            val frac = FloatArray(s.count) { fx.speechFrac[s.first + it] }
            updates += tracker.addSegment(s.startMs, s.endMs, starts, windows, frac)
        }
        return updates
    }

    /** First label reported for each segment start. */
    private fun firstLabels(updates: List<LiveSpeakerTracker.Update>): Map<Long, Int> {
        val out = LinkedHashMap<Long, Int>()
        for (u in updates) out.putIfAbsent(u.segmentStartMs, u.speaker)
        return out
    }

    /** Share of segments with the same label after the best one-to-one mapping of predicted to true labels. */
    private fun accuracy(pred: Map<Long, Int>, truth: Map<Long, Int>): Double {
        val keys = pred.keys.filter { it in truth }
        assertTrue("no comparable segments", keys.isNotEmpty())
        val p = keys.map { pred.getValue(it) }.distinct()
        val t = keys.map { truth.getValue(it) }.distinct()
        val count = Array(p.size) { IntArray(t.size) }
        for (k in keys) count[p.indexOf(pred.getValue(k))][t.indexOf(truth.getValue(k))]++
        fun best(i: Int, used: Int): Int {
            if (i == p.size) return 0
            var b = best(i + 1, used)
            for (j in t.indices) {
                if (used and (1 shl j) == 0) b = maxOf(b, count[i][j] + best(i + 1, used or (1 shl j)))
            }
            return b
        }
        return best(0, 0).toDouble() / keys.size
    }

    private fun centroidsOf(name: String): List<FloatArray> {
        val fx = loadFixture(name)
        val r = SpeakerClustering.diarizeWindows(fx.emb, fx.speechFrac)
        val speech = SpeakerClustering.labelsToTurns(fx.startsMs, r.labels, fx.hopMs)
        return SpeakerClustering.centroids(fx.startsMs, fx.emb, fx.speechFrac, r.labels, r.k, speech)
    }

    /** Unit centroid of the 2-people speaker that matches a speaker in both other recordings best. */
    private fun sharedProfile(): SpeakerProfile {
        val own = centroidsOf("2-people")
        val others = listOf("2-another", "3-people").map { centroidsOf(it) }
        val best = own.indices.maxBy { c -> others.minOf { cs -> cs.maxOf { SpeakerClustering.dot(own[c], it) } } }
        val cos = others.minOf { cs -> cs.maxOf { SpeakerClustering.dot(own[best], it) } }
        assertTrue("shared speaker cos $cos", cos >= SpeakerRegistry.MATCH_THRESHOLD)
        return SpeakerProfile(1L, "Me", listOf(own[best]))
    }

    @Test
    fun finalPassFindsTheFixtureSpeakerCount() {
        for (name in files) {
            val fx = loadFixture(name)
            val tracker = LiveSpeakerTracker(emptyList())
            feed(tracker, fx, segmentsOf(fx))
            assertEquals(name, expectedK.getValue(name), tracker.finish().centroids.size)
        }
    }

    @Test
    fun firstLabelsAgreeWithFinalLabels() {
        for (name in files) {
            val fx = loadFixture(name)
            val segments = segmentsOf(fx)
            val tracker = LiveSpeakerTracker(emptyList())
            val first = firstLabels(feed(tracker, fx, segments))
            val final = tracker.finish().speakerBySegmentStart
            assertEquals("$name labelled segments", segments.size, first.size)
            assertEquals("$name final segments", segments.size, final.size)
            val acc = accuracy(first, final)
            assertTrue("$name first-label accuracy $acc", acc >= 0.80)
        }
    }

    @Test
    fun registeredPersonIsNamedOnlyOnce() {
        val profile = sharedProfile()
        for (name in listOf("3-people", "2-another")) {
            val fx = loadFixture(name)
            val tracker = LiveSpeakerTracker(listOf(profile))
            feed(tracker, fx, segmentsOf(fx))
            assertEquals("$name live names", listOf("Me"), tracker.speakerNames().values.toList())
            assertEquals("$name final names", listOf("Me"), tracker.finish().names.values.toList())
        }
    }

    @Test
    fun withoutProfilesNothingIsNamed() {
        val fx = loadFixture("2-people")
        val tracker = LiveSpeakerTracker(emptyList())
        feed(tracker, fx, segmentsOf(fx))
        assertTrue(tracker.speakerNames().isEmpty())
        assertTrue(tracker.finish().names.isEmpty())
    }

    @Test
    fun emptyWindowSegmentsDoNotCrash() {
        val fx = loadFixture("2-people")
        val tracker = LiveSpeakerTracker(emptyList())
        val leading = tracker.addSegment(0L, 1000L, LongArray(0), emptyArray(), FloatArray(0))
        assertTrue(leading.isEmpty())
        val segments = segmentsOf(fx).take(5)
        feed(tracker, fx, segments)
        val last = segments.last()
        val gapStart = last.endMs
        val gap = tracker.addSegment(gapStart, gapStart + 800L, LongArray(0), emptyArray(), FloatArray(0))
        assertEquals(1, gap.size)
        assertTrue(gap[0].speaker >= 0)
        assertTrue(tracker.finish().speakerBySegmentStart.containsKey(gapStart))
    }

    @Test
    fun windowsBelowSpeechThresholdAreTreatedAsEmpty() {
        val fx = loadFixture("2-people")
        val tracker = LiveSpeakerTracker(emptyList())
        val starts = LongArray(3) { 0L + it * 500L }
        val windows = Array(3) { fx.emb[it] }
        val silent = tracker.addSegment(0L, 2500L, starts, windows, floatArrayOf(0f, 0.2f, 0.4f))
        assertTrue(silent.isEmpty())
        assertEquals(0, tracker.speakerCount)
    }

    /** [copies] back-to-back repeats of [fx] with continuous start times. */
    private fun repeated(fx: Fixture, copies: Int): Fixture {
        val n = fx.startsMs.size
        val span = fx.startsMs.last() + fx.hopMs
        return Fixture(
            fx.hopMs,
            LongArray(n * copies) { fx.startsMs[it % n] + (it / n) * span },
            FloatArray(n * copies) { fx.speechFrac[it % n] },
            Array(n * copies) { fx.emb[it % n] },
        )
    }

    @Test
    fun longRecordingUsesDecimatedReclusterAndKeepsThreeSpeakers() {
        val fx = repeated(loadFixture("3-people"), 2)
        assertTrue(fx.startsMs.size > 1500)
        val tracker = LiveSpeakerTracker(emptyList())
        feed(tracker, fx, segmentsOf(fx))
        assertEquals(3, tracker.finish().centroids.size)
    }

    /** Keeps only the windows whose start lies on the [hop] grid (a hop-500 fixture at hop 1000 = every 2nd window). */
    private fun decimated(fx: Fixture, hop: Long): Fixture {
        val keep = fx.startsMs.indices.filter { fx.startsMs[it] % hop == 0L }
        return Fixture(
            hop.toInt(),
            LongArray(keep.size) { fx.startsMs[keep[it]] },
            FloatArray(keep.size) { fx.speechFrac[keep[it]] },
            Array(keep.size) { fx.emb[keep[it]] },
        )
    }

    @Test
    fun onlineCountBeforeFinishMatchesFixtures() {
        val cases = listOf(Triple("2-another", 1000L, 2), Triple("2-people", 1000L, 2), Triple("3-people", 2000L, 3))
        for ((name, hop, k) in cases) {
            val raw = loadFixture(name)
            val fx = if (raw.hopMs.toLong() == hop) raw else decimated(raw, hop)
            val tracker = LiveSpeakerTracker(emptyList())
            feed(tracker, fx, segmentsOf(fx))
            assertEquals("$name online count", k, tracker.speakerCount)
        }
    }

    /** First window index of [count] consecutive hop-spaced windows that [label] owns with speech >= 0.5 in [fx]. */
    private fun firstRun(fx: Fixture, labels: IntArray, label: Int, count: Int): Int {
        for (i in 0..fx.startsMs.size - count) {
            val run = (i until i + count).all { j ->
                labels[j] == label && fx.speechFrac[j] >= 0.5f &&
                    (j == i || fx.startsMs[j] - fx.startsMs[j - 1] == fx.hopMs.toLong())
            }
            if (run) return i
        }
        error("no run of $count windows for label $label")
    }

    @Test
    fun mixedSegmentIsCutWhereTheSpeakerChanges() {
        val fx = decimated(loadFixture("2-people"), 1000L)
        val tracker = LiveSpeakerTracker(emptyList())
        feed(tracker, fx, segmentsOf(fx))
        val labels = SpeakerClustering.diarizeWindows(fx.emb, fx.speechFrac).labels
        val a = firstRun(fx, labels, 0, 6)
        val b = firstRun(fx, labels, 1, 6)

        // Twelve windows after the fixture: six of speaker A, then six of speaker B, in one segment without silence.
        val base = fx.startsMs.last() + 10_000L
        val text = "one two three four five six seven eight nine ten eleven twelve"
        tracker.addSegment(
            base,
            base + 13_000L,
            LongArray(12) { base + it * 1000L },
            Array(12) { if (it < 6) fx.emb[a + it] else fx.emb[b + it - 6] },
            FloatArray(12) { if (it < 6) fx.speechFrac[a + it] else fx.speechFrac[b + it - 6] },
        )
        val pieces = checkNotNull(tracker.cutAtSpeakerChanges(Segment(base, base + 13_000L, text, speaker = null, wordStartsMs = null)))

        assertEquals(2, pieces.size)
        assertTrue(kotlin.math.abs(pieces[1].startMs - (base + 6_000L)) <= 1_500L)
        assertTrue(pieces[0].speaker != null && pieces[0].speaker != pieces[1].speaker)
        assertEquals(text, pieces.joinToString(" ") { it.text.trim() })
        assertTrue(tracker.finish().speakerBySegmentStart.containsKey(pieces[1].startMs))
    }

    @Test
    fun singleSpeakerSegmentIsNotCut() {
        val fx = decimated(loadFixture("2-people"), 1000L)
        val tracker = LiveSpeakerTracker(emptyList())
        feed(tracker, fx, segmentsOf(fx))
        val labels = SpeakerClustering.diarizeWindows(fx.emb, fx.speechFrac).labels
        val a = firstRun(fx, labels, 0, 6)

        val base = fx.startsMs.last() + 10_000L
        tracker.addSegment(
            base,
            base + 7_000L,
            LongArray(6) { base + it * 1000L },
            Array(6) { fx.emb[a + it] },
            FloatArray(6) { fx.speechFrac[a + it] },
        )
        assertNull(tracker.cutAtSpeakerChanges(Segment(base, base + 7_000L, "one two three", speaker = null, wordStartsMs = null)))
    }

    /**
     * Live-like run on the 2-people fixture at the live hop (continuous speech, two voices, no silence): consecutive windows
     * cut into 5-12 s segments, each cut at speaker changes as the session does. Nothing may throw, and finish() must
     * label every piece.
     */
    @Test
    fun liveCutsOnContinuousSpeechLabelEveryPiece() {
        val fx = decimated(loadFixture("2-people"), LIVE_HOP_MS)
        val tracker = LiveSpeakerTracker(emptyList())
        val chunkWindows = intArrayOf(4, 7, 11, 5, 9) // 5 s to 12 s at hop 1000
        val pieces = ArrayList<Segment>()
        var chunk = 0
        var i = 0
        while (i < fx.startsMs.size) {
            if (fx.speechFrac[i] < 0.5f) {
                i++
                continue
            }
            var end = i
            while (end + 1 < fx.startsMs.size && fx.speechFrac[end + 1] >= 0.5f &&
                fx.startsMs[end + 1] - fx.startsMs[end] == fx.hopMs.toLong()
            ) {
                end++
            }
            var from = i
            while (from <= end) {
                val count = minOf(chunkWindows[chunk++ % chunkWindows.size], end - from + 1)
                if (count < 4) break // 4 windows at hop 1000 = 5 s
                pieces += liveSegment(tracker, fx, from, count)
                from += count
            }
            i = end + 1
        }
        val final = tracker.finish()
        assertTrue(pieces.isNotEmpty())
        assertTrue(pieces.all { final.speakerBySegmentStart.containsKey(it.startMs) })
    }

    /** Feeds windows [first, first + count) of [fx] as one live segment; returns its pieces after the live cut. */
    private fun liveSegment(tracker: LiveSpeakerTracker, fx: Fixture, first: Int, count: Int): List<Segment> {
        val starts = LongArray(count) { fx.startsMs[first + it] }
        val segStart = starts.first()
        val segEnd = starts.last() + winMs
        val seg = Segment(segStart, segEnd, (0 until count).joinToString(" ") { "w$it" }, speaker = null, wordStartsMs = null)
        tracker.addSegment(segStart, segEnd, starts, Array(count) { fx.emb[first + it] }, FloatArray(count) { fx.speechFrac[first + it] })
        return tracker.cutAtSpeakerChanges(seg) ?: listOf(seg)
    }

    /**
     * Regression: a mixed segment whose one-word text leaves no surviving cut (the splitter then returns the whole segment
     * without a speaker) must stay whole and be labelled, not throw.
     */
    @Test
    fun segmentWhoseCutsAllDropStaysWhole() {
        val fx = decimated(loadFixture("2-people"), 1000L)
        val tracker = LiveSpeakerTracker(emptyList())
        feed(tracker, fx, segmentsOf(fx))
        val labels = SpeakerClustering.diarizeWindows(fx.emb, fx.speechFrac).labels
        val a = firstRun(fx, labels, 0, 6)
        val b = firstRun(fx, labels, 1, 6)

        val base = fx.startsMs.last() + 10_000L
        tracker.addSegment(
            base,
            base + 13_000L,
            LongArray(12) { base + it * 1000L },
            Array(12) { if (it < 6) fx.emb[a + it] else fx.emb[b + it - 6] },
            FloatArray(12) { if (it < 6) fx.speechFrac[a + it] else fx.speechFrac[b + it - 6] },
        )
        assertNull(tracker.cutAtSpeakerChanges(Segment(base, base + 13_000L, "hello", speaker = null, wordStartsMs = null)))
        assertTrue(tracker.finish().speakerBySegmentStart.containsKey(base))
    }

    /** Back-pressure: lag up to LIVE_HALF_LAG_MS is full work, up to LIVE_SKIP_LAG_MS halves the windows, beyond skips. */
    @Test
    fun liveEffortFollowsTheLag() {
        assertEquals(LiveEffort.FULL, liveEffort(0L))
        assertEquals(LiveEffort.FULL, liveEffort(-5_000L))
        assertEquals(LiveEffort.FULL, liveEffort(LIVE_HALF_LAG_MS))
        assertEquals(LiveEffort.HALF, liveEffort(LIVE_HALF_LAG_MS + 1))
        assertEquals(LiveEffort.HALF, liveEffort(LIVE_SKIP_LAG_MS))
        assertEquals(LiveEffort.SKIP, liveEffort(LIVE_SKIP_LAG_MS + 1))
    }
}
