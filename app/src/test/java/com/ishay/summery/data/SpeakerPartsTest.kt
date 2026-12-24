package com.ishay.summery.data

import com.ishay.summery.data.db.SegmentEntity
import com.ishay.summery.data.repo.speakerParts
import com.ishay.summery.domain.VoiceSource
import org.junit.Assert.assertEquals
import org.junit.Test

class SpeakerPartsTest {
    private fun seg(start: Long, end: Long, speaker: Int?) = SegmentEntity(1L, start, end, "", speaker)

    @Test
    fun partsSkipOtherSpeakersAndLongPauses() {
        val segments = listOf(
            seg(0, 2000, 1),
            seg(2500, 4000, 1),
            seg(4000, 6000, 0),
            seg(6000, 7000, 1),
            seg(20_000, 21_000, 1),
        )
        val parts = speakerParts(segments, VoiceSource(1L, 6000, 7000))
        assertEquals(listOf(0L..4000L, 6000L..7000L, 20_000L..21_000L), parts)
    }

    @Test
    fun unlabelledSourcePlaysJustItself() {
        val parts = speakerParts(listOf(seg(0, 2000, null)), VoiceSource(1L, 100, 900))
        assertEquals(listOf(100L..900L), parts)
    }
}
