package com.ishay.summery.ui.detail

import com.ishay.summery.domain.Segment
import org.junit.Assert.assertEquals
import org.junit.Test

class SpeakerStatsTest {
    @Test
    fun statsPerSpeaker() {
        val segments = listOf(
            Segment(0, 6_000, "a", speaker = 0),
            Segment(6_000, 8_000, "b", speaker = 1),
            Segment(8_000, 10_000, "c", speaker = 0),
            Segment(10_000, 12_000, "d"),
        )
        val stats = computeSpeakerStats(segments)
        assertEquals(listOf(0, 1), stats.map { it.index })
        assertEquals(8_000L, stats[0].talkMs)
        assertEquals(2, stats[0].lines)
        assertEquals(0.8f, stats[0].share, 0.001f)
        assertEquals(segments[0], stats[0].sample)
        assertEquals(segments[1], stats[1].sample)
    }
}
