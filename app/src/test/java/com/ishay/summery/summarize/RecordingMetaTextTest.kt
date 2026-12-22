package com.ishay.summery.summarize

import com.ishay.summery.domain.Tag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecordingMetaTextTest {
    private val call = Tag(id = 1, name = "Call", color = 0xFF1E88E5.toInt())
    private val order = Tag(id = 2, name = "Order", color = 0xFF43A047.toInt(), description = "Customer orders")
    private val available = listOf(call, order)

    @Test
    fun parsesSubtitleAndTagsMatchedIgnoringCase() {
        val result = RecordingMetaText.parse(
            """{"subtitle": "Pizza order", "tags": ["call", " ORDER "]}""",
            available,
        )
        assertEquals("Pizza order", result.subtitle)
        assertEquals(listOf(call, order), result.tags)
    }

    @Test
    fun dropsUnknownTagNames() {
        val result = RecordingMetaText.parse(
            """{"subtitle": "Plan", "tags": ["Unknown", "Call", "Call"]}""",
            available,
        )
        assertEquals(listOf(call), result.tags)
    }

    @Test
    fun parsesJsonWrappedInFences() {
        val raw = "```json\n{\"subtitle\": \"Plan\", \"tags\": [\"Order\"]}\n```"
        val result = RecordingMetaText.parse(raw, available)
        assertEquals("Plan", result.subtitle)
        assertEquals(listOf(order), result.tags)
    }

    @Test
    fun plainTextBecomesSubtitleWithoutTags() {
        val result = RecordingMetaText.parse("- \"Budget review.\"", available)
        assertEquals(SubtitleText.clean("- \"Budget review.\""), result.subtitle)
        assertEquals("Budget review", result.subtitle)
        assertNull(result.tags)
    }

    @Test
    fun keepsAtMostFiveTags() {
        val tags = (1..7).map { Tag(id = it.toLong(), name = "T$it", color = 0) }
        val names = tags.joinToString(", ") { "\"${it.name}\"" }
        val result = RecordingMetaText.parse("""{"subtitle": "Many", "tags": [$names]}""", tags)
        assertEquals(tags.take(5), result.tags)
    }

    @Test
    fun emptyTagArrayIsEmptyListNotNull() {
        val result = RecordingMetaText.parse("""{"subtitle": "Quiet", "tags": []}""", available)
        assertEquals("Quiet", result.subtitle)
        assertEquals(emptyList<Tag>(), result.tags)
    }

    @Test
    fun parseTagsMatchesIgnoringCaseAndWhitespace() {
        val tags = RecordingMetaText.parseTags("""Sure: ["call", " ORDER "]""", available)
        assertEquals(listOf(call, order), tags)
    }

    @Test
    fun parseTagsDropsUnknownAndDuplicates() {
        val tags = RecordingMetaText.parseTags("""["Unknown", "Call", "call"]""", available)
        assertEquals(listOf(call), tags)
    }

    @Test
    fun parseTagsUndecodableIsNull() {
        assertNull(RecordingMetaText.parseTags("no array here", available))
        assertNull(RecordingMetaText.parseTags("[1, 2", available))
    }

    @Test
    fun parseTagsEmptyArrayIsEmptyList() {
        assertEquals(emptyList<Tag>(), RecordingMetaText.parseTags("[]", available))
    }

    @Test
    fun parseSuggestionsReadsJsonArray() {
        val names = RecordingMetaText.parseSuggestions("""["Budget", "Team sync"]""", available)
        assertEquals(listOf("Budget", "Team sync"), names)
    }

    @Test
    fun parseSuggestionsDropsExistingTagsIgnoringCase() {
        val names = RecordingMetaText.parseSuggestions("""["CALL", "Travel"]""", available)
        assertEquals(listOf("Travel"), names)
    }

    @Test
    fun parseSuggestionsRemovesDuplicates() {
        val names = RecordingMetaText.parseSuggestions("""["Travel", "travel ", "Health"]""", available)
        assertEquals(listOf("Travel", "Health"), names)
    }

    @Test
    fun parseSuggestionsFallsBackToLinesAndCommas() {
        val raw = "1. \"Budget\"\n- Travel, Health\n* Call\n"
        assertEquals(listOf("Budget", "Travel", "Health"), RecordingMetaText.parseSuggestions(raw, available))
    }

    @Test
    fun parseSuggestionsDropsLongNamesAndKeepsAtMostSix() {
        val long = "x".repeat(31)
        val raw = """["$long", "A", "B", "C", "D", "E", "F", "G"]"""
        assertEquals(listOf("A", "B", "C", "D", "E", "F"), RecordingMetaText.parseSuggestions(raw, available))
    }
}
