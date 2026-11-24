package com.ishay.summery.ui.detail

import com.ishay.summery.domain.Segment
import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownTest {

    @Test
    fun headingsParagraphsAndRules() {
        val blocks = renderMarkdown(
            """
            # סיכום פגישה
            ## Key points
            first line
            second line

            ---
            ### Tail ###
            """.trimIndent(),
        )
        assertEquals(
            listOf(
                MdBlock.Heading(1, listOf(MdRun("סיכום פגישה"))),
                MdBlock.Heading(2, listOf(MdRun("Key points"))),
                MdBlock.Paragraph(listOf(MdRun("first line second line"))),
                MdBlock.Rule,
                MdBlock.Heading(3, listOf(MdRun("Tail"))),
            ),
            blocks,
        )
    }

    @Test
    fun listsNestingCheckboxesAndQuotes() {
        val blocks = renderMarkdown(
            """
            - one
              - nested
            * [ ] open task
            - [x] done task
            1. first
            2. second
            > quoted
            > more
            """.trimIndent(),
        )
        assertEquals(
            listOf(
                MdBlock.ListItem(0, null, null, listOf(MdRun("one"))),
                MdBlock.ListItem(1, null, null, listOf(MdRun("nested"))),
                MdBlock.ListItem(0, null, false, listOf(MdRun("open task"))),
                MdBlock.ListItem(0, null, true, listOf(MdRun("done task"))),
                MdBlock.ListItem(0, "1.", null, listOf(MdRun("first"))),
                MdBlock.ListItem(0, "2.", null, listOf(MdRun("second"))),
                MdBlock.Quote(listOf(MdRun("quoted more"))),
            ),
            blocks,
        )
    }

    @Test
    fun inlineStyles() {
        assertEquals(
            listOf(
                MdRun("a "),
                MdRun("bold", bold = true),
                MdRun(" and "),
                MdRun("it", italic = true),
                MdRun(" and "),
                MdRun("x = 1", code = true),
                MdRun(" snake_case 2 * 3"),
            ),
            parseInline("a **bold** and *it* and `x = 1` snake_case 2 * 3"),
        )
        assertEquals(
            listOf(MdRun("שלום ", bold = true), MdRun("world", bold = true, italic = true)),
            parseInline("**שלום *world***"),
        )
    }

    @Test
    fun codeFenceKeepsContentVerbatim() {
        val blocks = renderMarkdown("before\n```\n# not a heading\n- not a list\n```\nafter")
        assertEquals(
            listOf(
                MdBlock.Paragraph(listOf(MdRun("before"))),
                MdBlock.CodeBlock("# not a heading\n- not a list"),
                MdBlock.Paragraph(listOf(MdRun("after"))),
            ),
            blocks,
        )
    }

    @Test
    fun timestampsAndActiveSegment() {
        assertEquals("00:00", formatTimestamp(0))
        assertEquals("01:05", formatTimestamp(65_400))
        assertEquals("1:01:05", formatTimestamp(3_665_000))
        assertEquals("0:00:09", formatTimestamp(9_000, withHours = true))

        val segments = listOf(Segment(0, 4_000, "a"), Segment(4_000, 9_000, "b"), Segment(12_000, 15_000, "c"))
        assertEquals(-1, activeSegmentIndex(emptyList(), 100))
        assertEquals(0, activeSegmentIndex(segments, 0))
        assertEquals(1, activeSegmentIndex(segments, 8_999))
        assertEquals(1, activeSegmentIndex(segments, 10_000))
        assertEquals(2, activeSegmentIndex(segments, 99_000))
    }
}
