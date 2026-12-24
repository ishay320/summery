package com.ishay.summery.data

import com.ishay.summery.data.repo.GroupTranscript
import com.ishay.summery.domain.Segment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GroupTranscriptTest {
    private fun part(
        durationMs: Long,
        segments: List<Segment>,
        names: Map<Int, String> = emptyMap(),
        voices: Map<Int, FloatArray> = emptyMap(),
    ) = GroupTranscript.Part(durationMs, segments, names, voices)

    @Test
    fun shiftsPartsByEarlierDurations() {
        val r = GroupTranscript.combine(
            listOf(
                part(1000, listOf(Segment(100, 500, "a", null, wordStartsMs = listOf(100, 300)))),
                part(2000, listOf(Segment(200, 800, "b", null, wordStartsMs = listOf(200, 600)))),
            ),
        )
        assertEquals(2, r.segments.size)
        assertEquals(100L, r.segments[0].startMs)
        assertEquals(500L, r.segments[0].endMs)
        assertEquals(listOf(100L, 300L), r.segments[0].wordStartsMs)
        assertEquals(1200L, r.segments[1].startMs)
        assertEquals(1800L, r.segments[1].endMs)
        assertEquals(listOf(1200L, 1600L), r.segments[1].wordStartsMs)
    }

    @Test
    fun startMsStaysStrictlyIncreasing() {
        val r = GroupTranscript.combine(
            listOf(
                part(0, listOf(Segment(0, 10, "a", null))),
                part(0, listOf(Segment(0, 10, "b", null))),
            ),
        )
        assertEquals(0L, r.segments[0].startMs)
        assertEquals(1L, r.segments[1].startMs)
    }

    @Test
    fun mergesSpeakersByIdenticalName() {
        val r = GroupTranscript.combine(
            listOf(
                part(1000, listOf(Segment(0, 10, "a", 0)), names = mapOf(0 to "Dana")),
                part(1000, listOf(Segment(0, 10, "b", 3), Segment(20, 30, "c", null)), names = mapOf(3 to " dana ")),
            ),
        )
        assertEquals(0, r.segments[0].speaker)
        assertEquals(0, r.segments[1].speaker)
        assertNull(r.segments[2].speaker)
        assertEquals(mapOf(0 to "Dana"), r.speakerNames)
    }

    @Test
    fun mergesUnnamedSpeakersByVoice() {
        val r = GroupTranscript.combine(
            listOf(
                part(1000, listOf(Segment(0, 10, "a", 0)), voices = mapOf(0 to floatArrayOf(1f, 0f))),
                part(1000, listOf(Segment(0, 10, "b", 0)), voices = mapOf(0 to floatArrayOf(0.99f, 0.1f))),
                part(1000, listOf(Segment(0, 10, "c", 0)), voices = mapOf(0 to floatArrayOf(0f, 1f))),
            ),
        )
        assertEquals(0, r.segments[0].speaker)
        assertEquals(0, r.segments[1].speaker)
        assertEquals(1, r.segments[2].speaker)
        assertEquals(emptyMap<Int, String>(), r.speakerNames)
    }

    @Test
    fun doesNotMergeConflictingNamesByVoice() {
        val r = GroupTranscript.combine(
            listOf(
                part(1000, listOf(Segment(0, 10, "a", 0)), names = mapOf(0 to "Dana"), voices = mapOf(0 to floatArrayOf(1f, 0f))),
                part(1000, listOf(Segment(0, 10, "b", 0)), names = mapOf(0 to "Avi"), voices = mapOf(0 to floatArrayOf(1f, 0f))),
            ),
        )
        assertEquals(0, r.segments[0].speaker)
        assertEquals(1, r.segments[1].speaker)
        assertEquals(mapOf(0 to "Dana", 1 to "Avi"), r.speakerNames)
    }

    @Test
    fun sameVoiceInOnePartStaysSeparate() {
        val r = GroupTranscript.combine(
            listOf(
                part(
                    1000,
                    listOf(Segment(0, 10, "a", 0), Segment(20, 30, "b", 1)),
                    voices = mapOf(0 to floatArrayOf(1f, 0f), 1 to floatArrayOf(1f, 0f)),
                ),
            ),
        )
        assertEquals(0, r.segments[0].speaker)
        assertEquals(1, r.segments[1].speaker)
    }

    @Test
    fun mapsLocalSpeakersOfEachPartToGlobal() {
        val r = GroupTranscript.combine(
            listOf(
                part(1000, listOf(Segment(0, 10, "a", 0)), names = mapOf(0 to "Dana")),
                part(1000, listOf(Segment(0, 10, "b", 3), Segment(20, 30, "c", 5)), names = mapOf(3 to "Dana", 5 to "Avi")),
            ),
        )
        assertEquals(listOf(mapOf(0 to 0), mapOf(3 to 0, 5 to 1)), r.localToGlobal)
    }

    @Test
    fun recordsOriginOfEachOutputSegment() {
        val r = GroupTranscript.combine(
            listOf(
                part(1000, listOf(Segment(100, 500, "a", null))),
                part(2000, listOf(Segment(0, 10, "b", null), Segment(5, 20, "c", null))),
            ),
        )
        assertEquals(GroupTranscript.Origin(0, 100L), r.origins[100L])
        assertEquals(GroupTranscript.Origin(1, 0L), r.origins[1000L])
        assertEquals(GroupTranscript.Origin(1, 5L), r.origins[1005L])
    }

    @Test
    fun originKeepsPartRelativeStartWhenBumped() {
        val r = GroupTranscript.combine(
            listOf(
                part(0, listOf(Segment(0, 10, "a", null))),
                part(0, listOf(Segment(0, 10, "b", null))),
            ),
        )
        assertEquals(GroupTranscript.Origin(1, 0L), r.origins[1L])
    }
}
