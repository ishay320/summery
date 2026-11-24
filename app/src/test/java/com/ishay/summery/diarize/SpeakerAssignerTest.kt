package com.ishay.summery.diarize

import com.ishay.summery.domain.Segment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeakerAssignerTest {

    private fun seg(start: Long, end: Long) = Segment(start, end, "t")
    private fun turn(start: Long, end: Long, speaker: Int) = SpeakerTurn(start, end, speaker)

    @Test
    fun exactOverlap() {
        val result = SpeakerAssigner.assign(
            listOf(seg(0, 4000), seg(4000, 8000)),
            listOf(turn(0, 4000, 0), turn(4000, 8000, 1)),
        )
        assertEquals(mapOf(0L to 0, 4000L to 1), result)
    }

    @Test
    fun spanningSegmentGoesToMajority() {
        val result = SpeakerAssigner.assign(
            listOf(seg(0, 10000)),
            listOf(turn(0, 3000, 0), turn(3000, 10000, 1)),
        )
        assertEquals(mapOf(0L to 0), result)
    }

    @Test
    fun overlapSumsAcrossMultipleTurnsOfOneSpeaker() {
        val result = SpeakerAssigner.assign(
            listOf(seg(0, 10000)),
            listOf(turn(0, 2000, 5), turn(2000, 5000, 9), turn(5000, 8000, 5), turn(8000, 9000, 9)),
        )
        assertEquals(mapOf(0L to 0), result)
    }

    @Test
    fun tiePrefersEarlierStartingSpeaker() {
        val result = SpeakerAssigner.assign(
            listOf(seg(0, 4000), seg(10_000, 11_000)),
            listOf(turn(2000, 4000, 7), turn(0, 2000, 3), turn(10_000, 11_000, 7)),
        )
        // segment 0..4000: speaker 3 (turn starts at 0) wins the 2000/2000 tie; it is "Speaker 1", 7 is "Speaker 2"
        assertEquals(mapOf(0L to 0, 10_000L to 1), result)
    }

    @Test
    fun gapPicksNearestTurnWithinLimit() {
        val result = SpeakerAssigner.assign(
            listOf(seg(5000, 6000)),
            listOf(turn(0, 4000, 0), turn(7000, 9000, 1)),
        )
        // 1000 ms from the first turn, 1000 ms from the second: tie -> earlier turn
        assertEquals(mapOf(5000L to 0), result)

        val closerToSecond = SpeakerAssigner.assign(
            listOf(seg(0, 1000), seg(5000, 6000)),
            listOf(turn(0, 1000, 0), turn(1000, 4000, 0), turn(6200, 9000, 1)),
        )
        assertEquals(mapOf(0L to 0, 5000L to 1), closerToSecond)
    }

    @Test
    fun gapBeyondLimitIsUnassigned() {
        val result = SpeakerAssigner.assign(listOf(seg(5000, 6000)), listOf(turn(0, 2000, 0), turn(9000, 10_000, 1)))
        assertTrue(result.isEmpty())
    }

    @Test
    fun noTurnsOrSegmentsYieldsNothing() {
        assertTrue(SpeakerAssigner.assign(listOf(seg(0, 1000)), emptyList()).isEmpty())
        assertTrue(SpeakerAssigner.assign(emptyList(), listOf(turn(0, 1000, 0))).isEmpty())
    }

    @Test
    fun remapsByFirstAppearanceInTranscript() {
        val result = SpeakerAssigner.assign(
            listOf(seg(0, 2000), seg(2000, 4000), seg(4000, 6000), seg(6000, 8000)),
            listOf(turn(0, 2000, 42), turn(2000, 4000, 7), turn(4000, 6000, 42), turn(6000, 8000, 100)),
        )
        assertEquals(mapOf(0L to 0, 2000L to 1, 4000L to 0, 6000L to 2), result)
    }

    @Test
    fun labelsOfUnassignedSpeakersLeaveNoGaps() {
        val result = SpeakerAssigner.assign(
            listOf(seg(0, 2000), seg(20_000, 22_000)),
            listOf(turn(0, 2000, 4), turn(10_000, 10_500, 6), turn(20_000, 22_000, 8)),
        )
        assertEquals(mapOf(0L to 0, 20_000L to 1), result)
    }

    @Test
    fun longEarlyTurnStillOverlapsLaterSegments() {
        val result = SpeakerAssigner.assign(
            listOf(seg(50_000, 51_000)),
            listOf(turn(0, 100_000, 1), turn(10_000, 20_000, 2), turn(30_000, 40_000, 3)),
        )
        assertEquals(mapOf(50_000L to 0), result)
    }

    @Test
    fun tinySpeakerIsMergedIntoThePreviousOne() {
        val segments = listOf(seg(0, 20000), seg(20000, 21000), seg(21000, 60000), seg(60000, 100000))
        val assignment = mapOf(0L to 0, 20000L to 2, 21000L to 1, 60000L to 0)
        val merged = SpeakerAssigner.mergeTinySpeakers(segments, assignment)
        assertEquals(mapOf(0L to 0, 20000L to 0, 21000L to 1, 60000L to 0), merged)
    }

    @Test
    fun speakersAboveTheShareAreKept() {
        val segments = listOf(seg(0, 10000), seg(10000, 20000))
        val assignment = mapOf(0L to 0, 10000L to 1)
        assertEquals(assignment, SpeakerAssigner.mergeTinySpeakers(segments, assignment))
    }

    @Test
    fun firstSegmentOfATinySpeakerTakesTheNextSpeaker() {
        val segments = listOf(seg(0, 500), seg(500, 50000))
        val merged = SpeakerAssigner.mergeTinySpeakers(segments, mapOf(0L to 1, 500L to 0))
        assertEquals(mapOf(0L to 0, 500L to 0), merged)
    }
}
