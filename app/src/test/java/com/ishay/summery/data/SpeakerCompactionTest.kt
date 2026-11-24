package com.ishay.summery.data

import com.ishay.summery.data.repo.SpeakerCompaction
import org.junit.Assert.assertEquals
import org.junit.Test

class SpeakerCompactionTest {
    @Test
    fun relabelsByFirstAppearanceAndSkipsGaps() {
        // By startMs: 2, null, 5, 9, 5 -> 0, -, 1, 2, 1
        val r = SpeakerCompaction.compact(
            listOf(40L to 5, 0L to 2, 10L to null, 20L to 5, 30L to 9),
            emptyMap(),
        )
        assertEquals(mapOf(0L to 0, 20L to 1, 30L to 2, 40L to 1), r.speakerByStartMs)
    }

    @Test
    fun segmentsWithoutSpeakerAreAbsent() {
        val r = SpeakerCompaction.compact(listOf(0L to null, 10L to 3), emptyMap())
        assertEquals(mapOf(10L to 0), r.speakerByStartMs)
        assertEquals(emptyMap<Int, String>(), SpeakerCompaction.compact(emptyList(), mapOf(1 to "x")).names)
    }

    @Test
    fun namesFollowSpeakersAndOrphansAreDropped() {
        val r = SpeakerCompaction.compact(
            listOf(0L to 4, 10L to 1),
            mapOf(4 to "Dana", 1 to "Avi", 7 to "Gone", 0 to " "),
        )
        assertEquals(mapOf(0L to 0, 10L to 1), r.speakerByStartMs)
        assertEquals(mapOf(0 to "Dana", 1 to "Avi"), r.names)
    }

    @Test
    fun mergeKeepsIntoNameDropsFromNameAndCompacts() {
        val segments = listOf(0L to 0, 10L to 1, 20L to 2, 30L to 1)
        val r = SpeakerCompaction.merge(segments, mapOf(0 to "A", 1 to "B", 2 to "C"), from = 0, into = 2)
        // 0 -> 2 : sequence 2,1,2,1 -> first appearance: 2->0, 1->1
        assertEquals(mapOf(0L to 0, 10L to 1, 20L to 0, 30L to 1), r.speakerByStartMs)
        assertEquals(mapOf(0 to "C", 1 to "B"), r.names)
    }

    @Test
    fun mergeIntoSelfOnlyCompacts() {
        val r = SpeakerCompaction.merge(listOf(0L to 3, 10L to 8), mapOf(8 to "H"), from = 3, into = 3)
        assertEquals(mapOf(0L to 0, 10L to 1), r.speakerByStartMs)
        assertEquals(mapOf(1 to "H"), r.names)
    }
}
