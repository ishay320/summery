package com.ishay.summery.diarize

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class SpeakerMergeTest {
    @Test
    fun speakersOfDifferentPeopleStayUntouched() {
        val g = Grouping(mapOf(0L to 0, 10L to 1), listOf(floatArrayOf(1f, 0f), floatArrayOf(0f, 1f)), listOf(3.0, 2.0))
        val r = mergeSameVoices(g, mapOf(0 to 7L, 1 to 8L))
        assertTrue(r.merges.isEmpty())
        assertEquals(g.assignment, r.grouping.assignment)
        assertEquals(g.seconds, r.grouping.seconds)
    }

    @Test
    fun sameVoiceFoldsIntoLowestWithWeightedCentroid() {
        // Speakers 0 and 2 are one person: 2 folds into 0; the remaining labels keep their order of appearance.
        val g = Grouping(
            mapOf(0L to 0, 10L to 1, 20L to 2, 30L to 1),
            listOf(floatArrayOf(1f, 0f), floatArrayOf(0f, -1f), floatArrayOf(0f, 1f)),
            listOf(3.0, 2.0, 1.0),
        )
        val r = mergeSameVoices(g, mapOf(0 to 7L, 2 to 7L))
        assertEquals(listOf(SpeakerMerge(2, 0)), r.merges)
        assertEquals(mapOf(0L to 0, 10L to 1, 20L to 0, 30L to 1), r.grouping.assignment)
        assertEquals(listOf(4.0, 2.0), r.grouping.seconds)
        val n = sqrt(10f)
        assertArrayEquals(floatArrayOf(3f / n, 1f / n), r.grouping.centroids[0], 1e-5f)
        assertArrayEquals(floatArrayOf(0f, -1f), r.grouping.centroids[1], 1e-5f)
    }

    @Test
    fun relabelingFollowsFirstAppearanceAfterMerge() {
        // By startMs: speaker 2, 0, 1, 3. Speakers 1 and 3 are one person: 3 folds into 1, which renumbers 0->1, 1->2.
        val g = Grouping(
            mapOf(0L to 2, 10L to 0, 20L to 1, 30L to 3),
            listOf(floatArrayOf(1f, 0f), floatArrayOf(0f, 1f), floatArrayOf(-1f, 0f), floatArrayOf(1f, 0f)),
            listOf(1.0, 2.0, 4.0, 8.0),
        )
        val r = mergeSameVoices(g, mapOf(1 to 5L, 3 to 5L))
        assertEquals(listOf(SpeakerMerge(3, 1)), r.merges)
        assertEquals(mapOf(0L to 0, 10L to 1, 20L to 2, 30L to 2), r.grouping.assignment)
        assertEquals(listOf(4.0, 1.0, 10.0), r.grouping.seconds)
        val m = sqrt(68f)
        assertArrayEquals(floatArrayOf(-1f, 0f), r.grouping.centroids[0], 1e-5f)
        assertArrayEquals(floatArrayOf(1f, 0f), r.grouping.centroids[1], 1e-5f)
        assertArrayEquals(floatArrayOf(8f / m, 2f / m), r.grouping.centroids[2], 1e-5f)
    }

    @Test
    fun threeVoicesOfOnePersonCollapseIntoOne() {
        val g = Grouping(
            mapOf(0L to 0, 10L to 1, 20L to 2),
            listOf(floatArrayOf(1f, 0f), floatArrayOf(0f, 1f), floatArrayOf(0f, 1f)),
            listOf(1.0, 1.0, 2.0),
        )
        val r = mergeSameVoices(g, mapOf(0 to 9L, 1 to 9L, 2 to 9L))
        // Replayed one by one on the transcript: 1 -> 0 leaves the old speaker 2 as label 1, which then folds too.
        assertEquals(listOf(SpeakerMerge(1, 0), SpeakerMerge(1, 0)), r.merges)
        assertEquals(mapOf(0L to 0, 10L to 0, 20L to 0), r.grouping.assignment)
        assertEquals(listOf(4.0), r.grouping.seconds)
        val n = sqrt(10f)
        assertArrayEquals(floatArrayOf(1f / n, 3f / n), r.grouping.centroids[0], 1e-5f)
    }
}
