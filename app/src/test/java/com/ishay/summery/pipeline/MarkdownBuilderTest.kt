package com.ishay.summery.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownBuilderTest {
    @Test
    fun fullDocumentContainsAllSections() {
        val md = MarkdownBuilder.build(
            title = "Weekly",
            dateText = "1 Jan 2026",
            durationMs = 125_000,
            presetName = "Meeting",
            summaryMarkdown = "- point",
            segments = listOf(MarkdownSegment(0, "hello"), MarkdownSegment(65_000, "world")),
        )
        assertTrue(md.startsWith("# Weekly\n"))
        assertTrue(md.contains("## Summary\n\n- point"))
        assertTrue(md.contains("**[00:00]** hello"))
        assertTrue(md.contains("**[01:05]** world"))
        assertTrue(md.contains("**Preset:** Meeting"))
    }

    @Test
    fun missingSummaryAndTranscriptAreOmitted() {
        val md = MarkdownBuilder.build("T", "d", 1000, null, null, null)
        assertFalse(md.contains("## Summary"))
        assertFalse(md.contains("## Transcript"))
        assertFalse(md.contains("Preset"))
    }

    @Test
    fun timestampsAndFileNames() {
        assertEquals("1:01:01", MarkdownBuilder.formatTimestamp(3_661_000))
        assertEquals("ab_c", MarkdownBuilder.sanitizeFileName(" a/b: c? "))
        assertEquals("recording", MarkdownBuilder.sanitizeFileName("///"))
    }
}
