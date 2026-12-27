package com.ishay.summery.ui.digest

import com.ishay.summery.domain.DigestRange
import org.junit.Assert.assertEquals
import org.junit.Test

class DigestContentTest {

    @Test
    fun citationIsRemovedAndKept() {
        val lines = digestLines("Pour the slab on Thursday [3].", sourceCount = 4)
        assertEquals(listOf(DigestLine("Pour the slab on Thursday.", listOf(3), task = false)), lines)
    }

    @Test
    fun multipleNumbersDistinctAndOutOfRangeDropped() {
        val lines = digestLines("Mixed [1, 4] and [9] and [4].", sourceCount = 4)
        assertEquals(listOf(DigestLine("Mixed and and.", listOf(1, 4), task = false)), lines)
    }

    @Test
    fun markdownLinkIsNotACitation() {
        val lines = digestLines("See [site](http://x) and [2](http://y).", sourceCount = 3)
        assertEquals(listOf(DigestLine("See [site](http://x) and [2](http://y).", emptyList(), task = false)), lines)
    }

    @Test
    fun taskLinesKeepOnlyTheText() {
        val lines = digestLines("- [ ] Book crane [2]\n* [x] Done", sourceCount = 2)
        assertEquals(
            listOf(
                DigestLine("Book crane", listOf(2), task = true),
                DigestLine("Done", emptyList(), task = true),
            ),
            lines,
        )
    }

    @Test
    fun bracketedNumberBulletIsNotATask() {
        val lines = digestLines("- [1] Something", sourceCount = 1)
        assertEquals(listOf(DigestLine("- Something", listOf(1), task = false)), lines)
    }

    @Test
    fun blankLinesAreSkipped() {
        val lines = digestLines("## Overview\n\n  \nFirst point.", sourceCount = 0)
        assertEquals(
            listOf(
                DigestLine("## Overview", emptyList(), task = false),
                DigestLine("First point.", emptyList(), task = false),
            ),
            lines,
        )
    }

    @Test
    fun sinceMsIsZeroForAllAndWindowForDays() {
        val now = 100_000_000_000L
        assertEquals(0L, digestSinceMs(DigestRange.ALL, now))
        assertEquals(now - 7 * 86_400_000L, digestSinceMs(DigestRange.WEEK, now))
    }
}
