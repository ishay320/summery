package com.ishay.summery.tasks

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SummaryTaskPromptTest {
    private val zone = ZoneId.of("Asia/Jerusalem")
    // 2026-11-30 is a Monday.
    private val now = ZonedDateTime.of(2026, 11, 30, 14, 5, 0, 0, zone).toInstant().toEpochMilli()
    private val recordedAt = ZonedDateTime.of(2026, 11, 28, 10, 0, 0, 0, zone).toInstant().toEpochMilli()

    private fun build(source: String = "Summary text", fromSummary: Boolean = true, extra: String? = null) =
        SummaryTaskPrompt.build("Team sync", recordedAt, source, fromSummary, extra, now, zone)

    @Test
    fun userMessageCarriesTitleRecordingDateNowAndSource() {
        val user = build().user
        assertTrue(user.contains("Recording: Team sync"))
        assertTrue(user.contains("Recorded on: 2026-11-28"))
        assertTrue(user.contains("Now: 2026-11-30T14:05:00, MONDAY, time zone Asia/Jerusalem"))
        assertTrue(user.contains("Summary:"))
        assertTrue(user.contains("Summary text"))
    }

    @Test
    fun transcriptFallbackIsLabelled() {
        val user = build(fromSummary = false).user
        assertTrue(user.contains("Transcript (no summary exists):"))
        assertFalse(user.contains("Summary:"))
    }

    @Test
    fun extraInfoIsIncludedWhenNonBlank() {
        val user = build(extra = "  focus on the budget  ").user
        assertTrue(user.contains("Additional instructions from the user:"))
        assertTrue(user.contains("focus on the budget"))
    }

    @Test
    fun blankOrNullExtraInfoIsOmitted() {
        listOf(null, "", "   ").forEach { extra ->
            assertFalse(build(extra = extra).user.contains("Additional instructions"))
        }
    }

    @Test
    fun hebrewSourceAndExtraAreKeptVerbatim() {
        val p = build(source = "לשלוח את החוזה ללקוח", extra = "הדדליין ביום חמישי")
        assertTrue(p.user.contains("לשלוח את החוזה ללקוח"))
        assertTrue(p.user.contains("הדדליין ביום חמישי"))
    }

    @Test
    fun sourceIsCappedAtMaxChars() {
        val user = build(source = "a".repeat(SummaryTaskPrompt.MAX_SOURCE_CHARS + 500)).user
        assertTrue(user.contains("a".repeat(SummaryTaskPrompt.MAX_SOURCE_CHARS)))
        assertFalse(user.contains("a".repeat(SummaryTaskPrompt.MAX_SOURCE_CHARS + 1)))
    }

    @Test
    fun systemPromptDemandsTasksJsonShape() {
        val system = build().system
        listOf("\"tasks\"", "details", "subtasks", "ISO-8601", "Never invent a due date")
            .forEach { assertTrue("missing $it", system.contains(it)) }
    }
}
