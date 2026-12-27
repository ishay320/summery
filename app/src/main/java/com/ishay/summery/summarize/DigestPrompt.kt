package com.ishay.summery.summarize

import com.ishay.summery.domain.DigestKind
import com.ishay.summery.domain.DigestRequest
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Prompts of a day or person digest: one block per recording, then the final or map call. */
object DigestPrompt {
    const val SYSTEM =
        "You write accurate digests that combine existing summaries of recordings. Never invent facts. " +
            "Cite recordings only by the numbers given to them."

    private val HEADER_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    /** One recording: a header `[n] yyyy-MM-dd HH:mm - title`, then its summary. */
    fun block(n: Int, title: String, startMs: Long, summary: String, zone: ZoneId): String {
        val time = Instant.ofEpochMilli(startMs).atZone(zone).format(HEADER_TIME)
        return "[$n] $time - $title\n$summary"
    }

    /** The user message of the final call; [body] = the blocks of all cited recordings, [template] = the user's format instructions. */
    fun final(request: DigestRequest, body: String, template: String): String = buildString {
        val person = request.kind == DigestKind.PERSON
        appendLine(
            if (person) {
                "Write a digest about the person \"${request.title}\", from the recording summaries below."
            } else {
                "Write a digest of one day (${request.title}), from the recording summaries below."
            },
        )
        appendLine(
            request.ownerName?.let {
                "The user, who made these recordings, appears in the summaries as \"$it\"."
            } ?: "The user is the person who made these recordings.",
        )
        if (person) {
            appendLine("The subject is \"${request.title}\". Other speakers are not the subject; mention them only as context for it.")
        }
        appendLine()
        appendLine(template.trim())
        appendLine()
        appendLine("Rules:")
        appendLine("- Every task, promise or follow-up is a checkbox line: `- [ ] text [n]`.")
        appendLine("- Never invent. If the summaries do not say who committed to something, say that it is unclear.")
        appendLine("- After every point cite its recordings as [n] (several: [1][3]), using only the numbers below.")
        appendLine("- Use square brackets only for citations and checkboxes.")
        appendLine()
        appendLine("Recordings, each starting with its [n] header:")
        appendLine()
        append(body)
    }

    /** The user message of a map call: condenses one part of the blocks, keeping citations. */
    fun map(part: String): String = buildString {
        appendLine(
            "Condense these recording summaries faithfully, in their language. Keep every [n] citation with the point " +
                "it supports, and keep names, numbers, dates, decisions and who committed to what. Output concise Markdown notes.",
        )
        appendLine()
        append(part)
    }
}
