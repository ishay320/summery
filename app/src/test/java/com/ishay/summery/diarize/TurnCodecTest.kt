package com.ishay.summery.diarize

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TurnCodecTest {
    @Test
    fun roundTrip() {
        val turns = listOf(SpeakerTurn(0, 1500, 2), SpeakerTurn(1500, 4200, 0), SpeakerTurn(4000, 5000, 2))
        assertEquals(turns, TurnCodec.decode(TurnCodec.encode(turns)))
    }

    @Test
    fun emptyRoundTrip() {
        assertTrue(TurnCodec.decode(TurnCodec.encode(emptyList())).isEmpty())
    }

    @Test(expected = IllegalArgumentException::class)
    fun mismatchedSizesRejected() {
        TurnCodec.decode(TurnArrays(longArrayOf(0, 1), longArrayOf(1), intArrayOf(0)))
    }
}
