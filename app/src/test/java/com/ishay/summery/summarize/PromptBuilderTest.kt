package com.ishay.summery.summarize

import com.ishay.summery.domain.PromptPreset
import com.ishay.summery.domain.PromptPresetRepository
import com.ishay.summery.domain.Segment
import java.util.Locale
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakePresets(vararg presets: PromptPreset) : PromptPresetRepository {
    private val byId = presets.associateBy { it.id }
    override fun observeAll(): Flow<List<PromptPreset>> = flowOf(byId.values.toList())
    override suspend fun get(id: String): PromptPreset? = byId[id]
    override suspend fun upsert(preset: PromptPreset) = error("unused")
    override suspend fun deleteOrReset(id: String) = error("unused")
}

class PromptBuilderTest {
    private val ctx = PromptContext(
        title = "Weekly sync",
        createdAt = 1_700_000_000_000L,
        durationMs = 3_725_000L,
        languageCode = "he",
    )

    private fun preset(prompt: String, id: String = "meeting") = PromptPreset(id, id, prompt, builtIn = true)

    private val builder = PromptBuilder(FakePresets())

    @Test
    fun substitutesAllPlaceholders() {
        val p = preset("T={{title}} D={{duration}} L={{language}} X={{date}}\n{{transcript}}")
        val out = builder.build(p, ctx, "[00:01] hello", Locale.US)
        assertTrue(out.startsWith("T=Weekly sync D=1:02:05 L=Hebrew X="))
        assertTrue(out.endsWith("\n[00:01] hello"))
        assertFalse(out.contains("{{"))
    }

    @Test
    fun hebrewPromptGetsHebrewLanguageName() {
        val out = builder.build(preset("סכם בשפה: {{language}}\n{{transcript}}"), ctx, "x", Locale.US)
        assertTrue(out.contains("עברית"))
    }

    @Test
    fun appendsTranscriptWhenPlaceholderMissing() {
        val out = builder.build(preset("Summarize."), ctx, "[00:00] line", Locale.US)
        assertEquals("Summarize." + PromptBuilder.TRANSCRIPT_DELIMITER + "[00:00] line", out)
    }

    @Test
    fun appendsNumberedNotesInOrderAfterTemplateWithoutTranscriptPlaceholder() {
        val c = ctx.copy(notes = listOf("X was said", "Focus on budget"))
        val out = builder.build(preset("Summarize."), c, "[00:00] line", Locale.US)
        assertEquals(
            "Summarize." + PromptBuilder.TRANSCRIPT_DELIMITER + "[00:00] line" +
                "\n\n---\nNotes from the user about this recording (they are authoritative: include the information they add, " +
                "apply the corrections, and follow any instruction about what to emphasise or how to write the summary):\n" +
                "1. X was said\n2. Focus on budget",
            out,
        )
    }

    @Test
    fun emptyNotesLeaveOutputUnchanged() {
        val out = builder.build(preset("Summarize."), ctx.copy(notes = emptyList()), "[00:00] line", Locale.US)
        assertEquals("Summarize." + PromptBuilder.TRANSCRIPT_DELIMITER + "[00:00] line", out)
    }

    @Test
    fun transcriptTextIsNotReExpanded() {
        val out = builder.build(preset("{{transcript}} / {{title}}"), ctx, "say {{title}} now", Locale.US)
        assertEquals("say {{title}} now / Weekly sync", out)
    }

    @Test
    fun placeholdersAreCaseAndSpaceTolerant_unknownKept() {
        val out = builder.build(preset("{{ Title }} {{unknown}} {{TRANSCRIPT}}"), ctx, "T", Locale.US)
        assertEquals("Weekly sync {{unknown}} T", out)
    }

    @Test
    fun dollarAndBackslashInTranscriptAreLiteral() {
        val out = builder.build(preset("{{transcript}}"), ctx, "cost \$1 \\n \$2", Locale.US)
        assertEquals("cost \$1 \\n \$2", out)
    }

    @Test
    fun resolvePresetFallsBackToMeeting() = runBlocking {
        val meeting = preset("m", "meeting")
        val b = PromptBuilder(FakePresets(meeting, preset("x", "standup")))
        assertEquals("standup", b.resolvePreset("standup")?.id)
        assertEquals("meeting", b.resolvePreset("deleted-custom")?.id)
        assertNull(PromptBuilder(FakePresets()).resolvePreset("meeting"))
    }

    @Test
    fun formatsTranscriptLines() {
        val lines = PromptBuilder.formatTranscript(
            listOf(
                Segment(0, 1000, " שלום "),
                Segment(65_000, 70_000, "  "),
                Segment(3_725_000, 3_730_000, "line one\nline two"),
            ),
        )
        assertEquals(listOf("[00:00] שלום", "[62:05] line one line two"), lines)
    }

    @Test
    fun formatsDuration() {
        assertEquals("0:00:00", PromptBuilder.formatDuration(0))
        assertEquals("1:02:05", PromptBuilder.formatDuration(3_725_000))
    }

    @Test
    fun languageNames() {
        assertEquals("Hebrew", PromptBuilder.languageName("he", hebrewUi = false))
        assertEquals("עברית", PromptBuilder.languageName("iw", hebrewUi = true))
        assertEquals("English", PromptBuilder.languageName("en", hebrewUi = false))
        assertNotNull(PromptBuilder.languageName("xx", hebrewUi = false))
    }
}

class TranscriptChunkerTest {
    private fun lines(n: Int, len: Int) = List(n) { i -> i.toString().padStart(4, '0') + "x".repeat(len - 4) }

    @Test
    fun estimateIsConservativeForHebrew() {
        assertEquals(0, TranscriptChunker.estimateTokens(0))
        assertEquals(40, TranscriptChunker.estimateTokens(100))
        assertEquals(24_000, TranscriptChunker.estimateTokens(60_000))
        assertEquals(24_001, TranscriptChunker.estimateTokens(60_001))
    }

    @Test
    fun smallInputIsOneChunk() {
        val chunks = TranscriptChunker.split(lines(3, 50), maxTokens = 1000)
        assertEquals(1, chunks.size)
        assertEquals(3, chunks[0].lines().size)
    }

    @Test
    fun splitsOnLineBoundariesPreservingOrderAndContent() {
        val input = lines(10, 100)
        val chunks = TranscriptChunker.split(input, maxTokens = 100) // 250 chars
        assertTrue(chunks.size > 1)
        chunks.forEach { assertTrue(it.length <= 250) }
        assertEquals(input, chunks.flatMap { it.lines() })
        // two 100-char lines + separator = 201 fit, a third does not
        assertEquals(2, chunks[0].lines().size)
    }

    @Test
    fun oversizedLineIsCutAtWhitespace() {
        val long = List(40) { "word$it" }.joinToString(" ") // > 250 chars
        val chunks = TranscriptChunker.split(listOf(long), maxTokens = 100)
        assertTrue(chunks.size > 1)
        chunks.forEach { assertTrue(it.length <= 250) }
        assertEquals(long.split(" "), chunks.flatMap { it.split(Regex("\\s+")) }.filter { it.isNotEmpty() })
    }

    @Test
    fun emptyInputGivesNoChunks() {
        assertTrue(TranscriptChunker.split(emptyList()).isEmpty())
    }

    @Test
    fun thresholdsMatchSpec() {
        assertEquals(24_000, TranscriptChunker.SINGLE_CALL_MAX_TOKENS)
        assertEquals(12_000, TranscriptChunker.CHUNK_TOKENS)
        val twentyHoursOfText = lines(2000, 100)
        val chunks = TranscriptChunker.split(twentyHoursOfText)
        chunks.forEach { assertTrue(TranscriptChunker.estimateTokens(it) <= 12_000) }
    }
}

class ProviderRulesTest {
    @Test
    fun privateHosts() {
        listOf("localhost", "192.168.1.20", "10.0.0.5", "172.16.3.1", "172.31.255.1", "127.0.0.1",
            "100.100.1.1", "mybox", "nas.local", "[::1]", "fd12::1").forEach { assertTrue(it, isPrivateHost(it)) }
        listOf("api.openai.com", "8.8.8.8", "172.32.0.1", "100.128.0.1", "example.org").forEach {
            assertFalse(it, isPrivateHost(it))
        }
    }

    @Test
    fun baseUrlNormalization() {
        assertEquals("https://api.openai.com/v1", normalizeBaseUrl("")?.toString()?.trimEnd('/'))
        assertEquals("http://192.168.1.5:11434/v1", normalizeBaseUrl("192.168.1.5:11434/v1/")?.toString())
        assertEquals("https://openrouter.ai/api/v1", normalizeBaseUrl("openrouter.ai/api/v1")?.toString())
    }

    @Test
    fun keyRequirement() {
        val local = com.ishay.summery.domain.ProviderConfig(
            com.ishay.summery.domain.ProviderType.OPENAI_COMPATIBLE, "http://192.168.1.5:11434/v1", "m",
        )
        assertFalse(requiresApiKey(local))
        assertTrue(requiresApiKey(local.copy(baseUrl = "")))
        assertTrue(requiresApiKey(local.copy(type = com.ishay.summery.domain.ProviderType.GEMINI)))
    }
}

class SpeakerLabelTest {
    private val segs = listOf(
        Segment(0, 1000, "שלום", speaker = 0),
        Segment(5_000, 6000, "hi", speaker = 1),
        Segment(9_000, 10_000, "no speaker"),
    )

    @Test
    fun noNamesMeansNoPrefix() {
        assertEquals(
            listOf("[00:00] שלום", "[00:05] hi", "[00:09] no speaker"),
            PromptBuilder.formatTranscript(segs),
        )
    }

    @Test
    fun customNameElseEnglishDefault() {
        assertEquals(
            listOf("[00:00] Dana: שלום", "[00:05] Speaker 2: hi", "[00:09] no speaker"),
            PromptBuilder.formatTranscript(segs, mapOf(0 to " Dana ", 1 to "  ")),
        )
    }

    @Test
    fun prefixCountsTowardTokenEstimate() {
        val plain = PromptBuilder.formatTranscript(segs).joinToString("\n")
        val labelled = PromptBuilder.formatTranscript(segs, emptyMap()).joinToString("\n")
        assertTrue(TranscriptChunker.estimateTokens(labelled) > TranscriptChunker.estimateTokens(plain))
    }

    @Test
    fun systemHintOnlyWhenLabelled() {
        assertEquals("base", PromptBuilder.systemPrompt("base", false))
        assertEquals("base " + PromptBuilder.SPEAKER_HINT, PromptBuilder.systemPrompt("base", true))
        assertTrue(PromptBuilder.hasSpeakers(segs))
        assertFalse(PromptBuilder.hasSpeakers(listOf(Segment(0, 1, "x"))))
    }
}

class SubtitleTextTest {
    @Test
    fun stripsQuotesMarkdownBulletsAndPeriod() {
        assertEquals("Budget review", SubtitleText.clean("\"Budget review.\""))
        assertEquals("Budget review", SubtitleText.clean("## **Budget review**"))
        assertEquals("ישיבת תקציב", SubtitleText.clean("- “ישיבת תקציב”."))
        assertEquals("Plan", SubtitleText.clean("* `Plan`"))
    }

    @Test
    fun takesFirstNonBlankLine() {
        assertEquals("First", SubtitleText.clean("\n  \n\"First\"\nSecond line"))
        assertEquals("Title", SubtitleText.clean("###\n**\nTitle\nmore"))
    }

    @Test
    fun capsAtEightyCharsOnWordBoundary() {
        val long = List(30) { "word$it" }.joinToString(" ")
        val out = SubtitleText.clean(long)!!
        assertTrue(out.length <= SubtitleText.MAX_CHARS)
        assertTrue(long.startsWith(out))
        assertFalse(out.endsWith(" "))
        assertEquals(80, SubtitleText.clean("x".repeat(200))!!.length)
    }

    @Test
    fun emptyOrDecorationOnlyIsNull() {
        assertNull(SubtitleText.clean(""))
        assertNull(SubtitleText.clean("  \n \n"))
        assertNull(SubtitleText.clean("\"\" ** - #"))
    }

    @Test
    fun promptContainsSourceTruncated() {
        val p = SubtitleText.prompt("a".repeat(10_000), fromSummary = true)
        assertTrue(p.contains("summary:\n\n"))
        assertTrue(p.length < 6_500)
        assertTrue(SubtitleText.prompt("x", fromSummary = false).contains("transcript:"))
    }
}
