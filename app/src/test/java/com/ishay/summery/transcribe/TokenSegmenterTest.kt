package com.ishay.summery.transcribe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TokenSegmenterTest {
    private fun split(tokens: List<String>, ts: FloatArray, start: Long = 0, end: Long = 30_000, cfg: TokenSegmenter.Config = TokenSegmenter.Config()) =
        TokenSegmenter.split(tokens, ts, "FALLBACK", start, end, cfg)

    @Test
    fun wordBoundaryMarkerJoinsPiecesIntoHebrewWords() {
        val tokens = listOf("▁של", "ום", "▁עול", "ם")
        val segs = split(tokens, floatArrayOf(0.2f, 0.4f, 0.6f, 0.8f))
        assertEquals(1, segs.size)
        assertEquals("שלום עולם", segs[0].text)
        assertEquals(200L, segs[0].startMs)
        assertEquals(1100L, segs[0].endMs) // last token 0.8 s + 0.3 s tail
    }

    @Test
    fun offsetShiftsOntoFileTimeline() {
        val segs = split(listOf("▁כן"), floatArrayOf(1.0f), start = 60_000, end = 90_000)
        assertEquals(61_000L, segs[0].startMs)
        assertEquals(61_300L, segs[0].endMs)
    }

    @Test
    fun gapOverSevenTenthsSplits() {
        val tokens = listOf("▁אחד", "▁שניים", "▁שלושה")
        val segs = split(tokens, floatArrayOf(0.0f, 0.5f, 2.0f))
        assertEquals(listOf("אחד שניים", "שלושה"), segs.map { it.text })
        assertEquals(2000L, segs[1].startMs)
        assertTrue(segs[0].endMs <= segs[1].startMs)
    }

    @Test
    fun gapExactlyAtLimitDoesNotSplit() {
        val segs = split(listOf("▁א", "▁ב"), floatArrayOf(0.0f, 0.7f))
        assertEquals(1, segs.size)
    }

    @Test
    fun segmentLongerThanTwelveSecondsSplits() {
        val n = 30
        val tokens = List(n) { "▁מילה" }
        val ts = FloatArray(n) { it * 0.6f } // no gaps, 18 s total
        val segs = split(tokens, ts)
        assertTrue(segs.size >= 2)
        for (s in segs) assertTrue("segment ${s.endMs - s.startMs}", s.endMs - s.startMs <= 12_300L)
        assertEquals(n, segs.sumOf { it.text.split(" ").size })
    }

    @Test
    fun wordCountOverTwentyFiveSplits() {
        val n = 60
        val segs = split(List(n) { "▁מילה" }, FloatArray(n) { it * 0.1f })
        assertEquals(listOf(25, 25, 10), segs.map { it.text.split(" ").size })
    }

    @Test
    fun endNeverCrossesNextSegmentOrWindow() {
        val segs = split(listOf("▁א", "▁ב"), floatArrayOf(0.0f, 0.9f), end = 1_000)
        assertEquals(2, segs.size)
        assertTrue(segs[0].endMs <= segs[1].startMs)
        assertEquals(1_000L, segs[1].endMs)
    }

    @Test
    fun firstPieceWithoutMarkerStartsAWordAndSpecialsAreDropped() {
        val segs = split(listOf("<blk>", "שלום", "▁<unk>", "▁עולם"), floatArrayOf(0f, 0.1f, 0.2f, 0.3f))
        assertEquals("שלום עולם", segs.single().text)
    }

    @Test
    fun bytePiecesAreDecodedAsUtf8() {
        // "א" = D7 90
        val segs = split(listOf("▁", "<0xD7>", "<0x90>", "ב"), floatArrayOf(0f, 0.05f, 0.1f, 0.2f))
        assertEquals("אב", segs.single().text)
    }

    @Test
    fun mismatchedOrEmptyInputFallsBackToWholeText() {
        val a = TokenSegmenter.split(listOf("▁א"), floatArrayOf(), " טקסט ", 1000, 5000)
        assertEquals("טקסט", a.single().text)
        assertEquals(1000L, a.single().startMs)
        assertEquals(5000L, a.single().endMs)
        assertTrue(TokenSegmenter.split(emptyList(), floatArrayOf(), "  ", 0, 10).isEmpty())
    }

    @Test
    fun spaceMarkedPiecesFromSherpaSplitWords() {
        // sherpa-onnx hands over '▁' as ' ': " ב" "ו" " ל" "ום"
        val segs = split(listOf(" ב", "ו", " ל", "ום"), floatArrayOf(0.2f, 0.4f, 0.6f, 0.8f))
        assertEquals(1, segs.size)
        assertEquals("בו לום", segs[0].text)
        assertEquals(listOf(200L, 600L), segs[0].wordStartsMs)
    }

    @Test
    fun spaceMarkedWordsSplitAtGapOverSevenTenths() {
        // realistic Hebrew window: pause of 3.16 s between " שלום" and " עולם"
        val tokens = listOf(" של", "ום", " ג", "ם", " עולם", " יפה")
        val ts = floatArrayOf(2.40f, 2.60f, 2.80f, 3.00f, 6.16f, 6.40f)
        val segs = split(tokens, ts, start = 10_000, end = 30_000)
        assertEquals(listOf("שלום גם", "עולם יפה"), segs.map { it.text })
        assertEquals(listOf(12_400L, 12_800L, 16_160L, 16_400L), segs.flatMap { it.wordStartsMs!! })
        assertEquals(16_160L, segs[1].startMs)
    }

    @Test
    fun spaceMarkedWordsSplitAtTwelveSeconds() {
        val n = 30
        val tokens = List(n) { " מילה" }
        val segs = split(tokens, FloatArray(n) { it * 0.6f })
        assertTrue(segs.size >= 2)
        for (s in segs) assertTrue("segment ${s.endMs - s.startMs}", s.endMs - s.startMs <= 12_300L)
        assertEquals(n, segs.sumOf { it.wordStartsMs!!.size })
    }

    @Test
    fun wordStartsAlignWithTextWordsAndNoWordContainsSpace() {
        val tokens = listOf(" א", "ב", " ג", " ", "<0x20>", "ד", " ה ו")
        val ts = floatArrayOf(0.0f, 0.1f, 0.2f, 0.25f, 0.3f, 0.35f, 0.4f)
        val segs = split(tokens, ts, start = 5_000, end = 60_000)
        for (s in segs) {
            val words = s.text.split(' ')
            assertEquals(words.size, s.wordStartsMs!!.size)
            assertTrue(words.all { it.isNotEmpty() && !it.contains(' ') })
        }
        assertEquals(5_000L, segs.single().wordStartsMs!!.first())
        assertEquals("אב ג ד ה ו", segs.single().text)
        assertEquals(listOf(5_000L, 5_200L, 5_250L, 5_400L, 5_400L), segs.single().wordStartsMs)
    }
}
