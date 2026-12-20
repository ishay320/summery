package com.ishay.summery.ui.detail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpeakerWithNameTest {
    private val names = mapOf(0 to "Dana", 2 to " Yossi ", 3 to "dana")

    @Test
    fun findsOtherSpeakerIgnoringCaseAndSpaces() {
        assertEquals(2, speakerWithName(names, "yossi", except = 0))
        assertEquals(2, speakerWithName(names, "  YOSSI ", except = 0))
    }

    @Test
    fun ignoresTheSpeakerBeingRenamed() {
        assertEquals(3, speakerWithName(names, "Dana", except = 0))
    }

    @Test
    fun returnsNullWhenNoOtherSpeakerHasTheName() {
        assertNull(speakerWithName(names, "Noa", except = 0))
        assertNull(speakerWithName(names, "   ", except = 0))
    }
}
