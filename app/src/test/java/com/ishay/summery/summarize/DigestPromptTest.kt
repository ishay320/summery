package com.ishay.summery.summarize

import com.ishay.summery.domain.DigestKind
import com.ishay.summery.domain.DigestRange
import com.ishay.summery.domain.DigestRequest
import com.ishay.summery.domain.defaultDigestTemplate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DigestPromptTest {
    private val utc = ZoneId.of("UTC")

    // 2026-01-01 13:05 UTC
    private val start = 1_767_225_600_000L + (13 * 60 + 5) * 60_000L

    private fun request(kind: DigestKind, title: String, ownerName: String?) = DigestRequest(
        kind = kind,
        key = "k",
        title = title,
        range = DigestRange.ALL,
        sinceMs = 0L,
        sources = emptyList(),
        ownerName = ownerName,
    )

    @Test
    fun blockHeaderCarriesCitationNumberTimeAndTitle() {
        val block = DigestPrompt.block(3, "Standup", start, "Summary text", utc)
        assertEquals("[3] 2026-01-01 13:05 - Standup\nSummary text", block)
    }

    private fun final(kind: DigestKind, title: String, ownerName: String?, body: String = "body") =
        DigestPrompt.final(request(kind, title, ownerName), body, defaultDigestTemplate(kind))

    @Test
    fun finalNamesOwnerWhenKnown() {
        assertTrue(final(DigestKind.DAY, "2026-01-01", "Ishay").contains("\"Ishay\""))
    }

    @Test
    fun finalFallsBackToRecorderWhenOwnerUnknown() {
        val text = final(DigestKind.DAY, "2026-01-01", null)
        assertTrue(text.contains("the person who made these recordings"))
        assertFalse(text.contains("appears in the summaries as"))
    }

    @Test
    fun personDefaultAsksForHebrewAndPersonSections() {
        val text = final(DigestKind.PERSON, "Dana", "Ishay")
        assertTrue(text.contains("\"Dana\""))
        assertTrue(text.contains("בעברית"))
        assertTrue(text.contains("## מה הבטחתי"))
        assertFalse(text.contains("## החלטות"))
    }

    @Test
    fun userTemplateReplacesDefaultButKeepsCitationAndTaskRules() {
        val text = DigestPrompt.final(request(DigestKind.DAY, "2026-01-01", null), "body", "Just one line.")
        assertTrue(text.contains("Just one line."))
        assertFalse(text.contains("## החלטות"))
        assertTrue(text.contains("- [ ] text [n]"))
        assertTrue(text.contains("cite its recordings as [n]"))
    }

    @Test
    fun finalIncludesBody() {
        val body = "[1] 2026-01-01 13:05 - Standup\nx"
        assertTrue(final(DigestKind.DAY, "2026-01-01", null, body).contains(body))
    }
}
