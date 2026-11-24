package com.ishay.summery.diarize

import com.ishay.summery.domain.SpeakerStage
import org.junit.Assert.assertEquals
import org.junit.Test

class SpeakerProgressMathTest {
    @Test
    fun stageBoundaries() {
        assertEquals(0f, SpeakerProgressMath.overall(SpeakerStage.DECODING, 0f), 1e-6f)
        assertEquals(0.25f, SpeakerProgressMath.overall(SpeakerStage.DECODING, 1f), 1e-6f)
        assertEquals(0.25f, SpeakerProgressMath.overall(SpeakerStage.ANALYZING, 0f), 1e-6f)
        assertEquals(0.9f, SpeakerProgressMath.overall(SpeakerStage.ANALYZING, 1f), 1e-6f)
        assertEquals(0.9f, SpeakerProgressMath.overall(SpeakerStage.GROUPING, 0f), 1e-6f)
        assertEquals(0.97f, SpeakerProgressMath.overall(SpeakerStage.GROUPING, 1f), 1e-6f)
        assertEquals(0.97f, SpeakerProgressMath.overall(SpeakerStage.SAVING, 0f), 1e-6f)
        assertEquals(1f, SpeakerProgressMath.overall(SpeakerStage.SAVING, 1f), 1e-6f)
    }

    @Test
    fun midpointsAndClamping() {
        assertEquals(0.125f, SpeakerProgressMath.overall(SpeakerStage.DECODING, 0.5f), 1e-6f)
        assertEquals(0.575f, SpeakerProgressMath.overall(SpeakerStage.ANALYZING, 0.5f), 1e-6f)
        assertEquals(0.9f, SpeakerProgressMath.overall(SpeakerStage.ANALYZING, 5f), 1e-6f)
        assertEquals(0.25f, SpeakerProgressMath.overall(SpeakerStage.ANALYZING, -1f), 1e-6f)
        assertEquals(0.25f, SpeakerProgressMath.overall(SpeakerStage.ANALYZING, Float.NaN), 1e-6f)
    }
}
