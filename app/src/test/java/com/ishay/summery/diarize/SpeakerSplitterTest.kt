package com.ishay.summery.diarize

import com.ishay.summery.domain.Segment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeakerSplitterTest {
    private val hop = 500

    private fun starts(n: Int): LongArray = LongArray(n) { it * hop.toLong() }

    private fun seg(start: Long, end: Long, text: String, wordStarts: List<Long>? = null) =
        Segment(startMs = start, endMs = end, text = text, wordStartsMs = wordStarts)

    @Test
    fun cutsAtMidpointBetweenWindowCentres() {
        // Segment [0, 5000): windows 0..3000 all inside. A = starts 0..1500, B = starts 2000..3000.
        // Last A centre 2500, first B centre 3000: cut 2750.
        val cuts = SpeakerSplitter.findCuts(0, 5000, starts(7), intArrayOf(0, 0, 0, 0, 1, 1, 1), hop)
        assertEquals(1, cuts.size)
        assertEquals(2750L, cuts[0].atMs)
        assertEquals(0, cuts[0].leftSpeaker)
        assertEquals(1, cuts[0].rightSpeaker)
    }

    @Test
    fun windowsStraddlingSegmentEdgesAreIgnored() {
        // Segment [1000, 5000). Windows at 500 and at 3500..5000 straddle the edges and carry a different speaker.
        // The inside windows (1000..3000) are all speaker 0, so there is no cut.
        val labels = intArrayOf(1, 1, 0, 0, 0, 0, 0, 1, 1, 1, 1)
        assertTrue(SpeakerSplitter.findCuts(1000, 5000, starts(11), labels, hop).isEmpty())
    }

    @Test
    fun shortRunIsAbsorbedNotCut() {
        // Segment [0, 7000): B lasts 2 windows (1000 ms) < MIN_RUN_MS and joins the A runs.
        val labels = intArrayOf(0, 0, 0, 0, 1, 1, 0, 0, 0, 0, 0)
        assertTrue(SpeakerSplitter.findCuts(0, 7000, starts(11), labels, hop).isEmpty())
    }

    @Test
    fun shortRunGoesToLongerNeighbour() {
        // Segment [0, 7000): A(5 windows) B(2) C(4). B joins A, so the only cut is A|C.
        // A last start 3000 (after absorption), C first start 3500: cut (3000 + 3500)/2 + 1000 = 4250.
        val labels = intArrayOf(0, 0, 0, 0, 0, 1, 1, 2, 2, 2, 2)
        val cuts = SpeakerSplitter.findCuts(0, 7000, starts(11), labels, hop)
        assertEquals(1, cuts.size)
        assertEquals(4250L, cuts[0].atMs)
        assertEquals(0, cuts[0].leftSpeaker)
        assertEquals(2, cuts[0].rightSpeaker)
    }

    @Test
    fun silenceDoesNotBreakOrCountAsSpeech() {
        // Segment [0, 6000). Two silent windows (1500, 2000) sit between A (0..1000) and B (2500..4000).
        // Cut (1000 + 2500)/2 + 1000 = 2750.
        val labels = intArrayOf(0, 0, 0, -1, -1, 1, 1, 1, 1)
        val cuts = SpeakerSplitter.findCuts(0, 6000, starts(9), labels, hop)
        assertEquals(listOf(2750L), cuts.map { it.atMs })
    }

    @Test
    fun segmentShorterThanMinSegmentIsNotCut() {
        // Segment [0, 2900): only two windows fit inside, and the length guard returns no cuts.
        assertTrue(SpeakerSplitter.findCuts(0, 2900, starts(6), intArrayOf(0, 0, 0, 1, 1, 1), hop).isEmpty())
    }

    @Test
    fun maxCutsKeepsTheThreeLongestSides() {
        // Runs of 6, 5, 8, 7, 9 windows (A B A B A). Sides: 5, 5, 7, 7 at boundaries 1..4.
        // The two 7s and the first 5 are kept; boundary 2 (the weaker 5) is dropped.
        val runLengths = intArrayOf(6, 5, 8, 7, 9)
        val labels = buildList { runLengths.forEachIndexed { r, n -> repeat(n) { add(r % 2) } } }.toIntArray()
        val cuts = SpeakerSplitter.findCuts(0, 19_000, starts(35), labels, hop)
        assertEquals(SpeakerSplitter.MAX_CUTS, cuts.size)
        assertEquals(listOf(3750L, 10_250L, 13_750L), cuts.map { it.atMs })
        assertEquals(listOf(0 to 1, 0 to 1, 1 to 0), cuts.map { it.leftSpeaker to it.rightSpeaker })
    }

    @Test
    fun untimedSegmentSplitsAtSpeechProportionalWord() {
        val pieces = SpeakerSplitter.splitSegment(
            seg(0, 6000, "a b c d e f"),
            listOf(SpeakerSplitter.Cut(2000, 0, 1)),
        )
        assertEquals(listOf("a b", "c d e f"), pieces.map { it.text })
        assertEquals(listOf(0L, 2000L), pieces.map { it.startMs })
        assertEquals(listOf(2000L, 6000L), pieces.map { it.endMs })
        assertEquals(listOf(0, 1), pieces.map { it.speaker })
        assertEquals(listOf(null, null), pieces.map { it.wordStartsMs })
    }

    @Test
    fun timedSegmentSnapsToNearestWordStart() {
        val pieces = SpeakerSplitter.splitSegment(
            seg(0, 4000, "one two three four", listOf(0, 1000, 2000, 3000)),
            listOf(SpeakerSplitter.Cut(2100, 0, 1)),
        )
        assertEquals(listOf("one two", "three four"), pieces.map { it.text })
        assertEquals(listOf(0L, 2000L), pieces.map { it.startMs })
        assertEquals(listOf(2000L, 4000L), pieces.map { it.endMs })
        assertEquals(listOf(listOf(0L, 1000L), listOf(2000L, 3000L)), pieces.map { it.wordStartsMs })
    }

    @Test
    fun wordTieGoesToLaterWord() {
        val pieces = SpeakerSplitter.splitSegment(
            seg(0, 3000, "a b c", listOf(0, 1000, 2000)),
            listOf(SpeakerSplitter.Cut(1500, 0, 1)),
        )
        assertEquals(listOf("a b", "c"), pieces.map { it.text })
        assertEquals(2000L, pieces[1].startMs)
    }

    @Test
    fun cutAtSegmentEdgeIsDropped() {
        val seg = seg(0, 4000, "a b c d")
        assertEquals(listOf(seg), SpeakerSplitter.splitSegment(seg, listOf(SpeakerSplitter.Cut(0, 0, 1))))
        assertEquals(listOf(seg), SpeakerSplitter.splitSegment(seg, listOf(SpeakerSplitter.Cut(4000, 0, 1))))
    }

    @Test
    fun cutsLandingOnTheSameWordKeepOnlyTheFirst() {
        val pieces = SpeakerSplitter.splitSegment(
            seg(0, 4000, "a b c d", listOf(0, 1000, 2000, 3000)),
            listOf(SpeakerSplitter.Cut(2000, 0, 1), SpeakerSplitter.Cut(2100, 1, 2)),
        )
        assertEquals(listOf("a b", "c d"), pieces.map { it.text })
        assertEquals(listOf(0, 1), pieces.map { it.speaker })
    }

    @Test
    fun piecesAreContiguousKeepWordsAndSpeakers() {
        val original = seg(0, 8000, "a b c d e f g h", listOf(0, 1000, 2000, 3000, 4000, 5000, 6000, 7000))
        val pieces = SpeakerSplitter.splitSegment(
            original,
            listOf(SpeakerSplitter.Cut(2000, 0, 1), SpeakerSplitter.Cut(5000, 1, 0)),
        )
        assertEquals(listOf("a b", "c d e", "f g h"), pieces.map { it.text })
        assertEquals(0L, pieces.first().startMs)
        assertEquals(8000L, pieces.last().endMs)
        for (k in 0 until pieces.size - 1) assertEquals(pieces[k].endMs, pieces[k + 1].startMs)
        assertEquals(listOf(0, 1, 0), pieces.map { it.speaker })
        assertEquals(listOf(2000L, 3000L, 4000L), pieces[1].wordStartsMs)
        assertEquals(original.text, pieces.joinToString(" ") { it.text })
    }

    @Test
    fun splitAllAssignsPiecesWithSpeakerAssigner() {
        // Segment 1 [0, 6000): A (starts 0..1500) then, after a silent window at 2000, B (starts 2500..4000).
        // Cut (1500 + 2500)/2 + 1000 = 3000, which is exactly the word start "w4".
        // Segment 2 [6000, 8000) is too short to cut.
        val seg1 = seg(0, 6000, "w1 w2 w3 w4 w5 w6", listOf(0, 1000, 2000, 3000, 4000, 5000))
        val seg2 = seg(6000, 8000, "w7 w8", listOf(6000, 7000))
        val windows = starts(16)
        val labels = IntArray(16) { if (it < 4) 0 else if (it == 4) -1 else 1 }

        val pieces = SpeakerSplitter.splitAll(listOf(seg1, seg2), windows, labels, hop)
        assertEquals(listOf("w1 w2 w3", "w4 w5 w6", "w7 w8"), pieces.map { it.text })
        assertEquals(listOf(0L, 3000L, 6000L), pieces.map { it.startMs })

        val turns = SpeakerClustering.labelsToTurns(windows, labels, hop)
        val assignment = SpeakerAssigner.assign(pieces, turns)
        assertEquals(mapOf(0L to 0, 3000L to 1, 6000L to 1), assignment)

        // Unsplit, the two-speaker segment collapses to one label; the cut is what recovers the second speaker.
        assertEquals(1, SpeakerAssigner.assign(listOf(seg1), turns).values.toSet().size)

        // Pieces are re-cut stably: each is under MIN_SEGMENT_MS or holds one speaker.
        assertEquals(pieces, SpeakerSplitter.splitAll(pieces, windows, labels, hop))
    }
}
