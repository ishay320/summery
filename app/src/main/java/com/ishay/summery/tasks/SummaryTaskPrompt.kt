package com.ishay.summery.tasks

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** Prompt that turns a recording's summary (or transcript when there is no summary) into task drafts. */
object SummaryTaskPrompt {
    /** About 12k estimated tokens at 2.5 characters per token (conservative for Hebrew). */
    const val MAX_SOURCE_CHARS = 30_000

    private val isoDate = DateTimeFormatter.ISO_LOCAL_DATE
    private val whitespace = Regex("\\s+")

    private val SYSTEM = """
        You extract action items from the summary of a recording (a meeting or a phone call) and, when there is no summary, from its transcript. The text is Hebrew or English.
        Reply with ONLY one JSON object, no prose and no code fences:
        {"tasks":[{"title":"...","details":null,"due":null,"subtasks":[]}]}
        Rules:
        - Include only real action items: something a person must do after the conversation. Skip decisions, facts, opinions and topics, and anything already done.
        - "title" is short (about 8 words at most) and starts with the action.
        - "details" is optional context from the text that helps doing the task (who, why, which item); null when there is nothing useful to add.
        - "due" is an ISO-8601 local date-time such as 2026-12-01T09:00:00 (no offset) when a time is stated, a date such as 2026-12-01 when only a day is stated or clearly implied, or null otherwise. Resolve relative dates ("tomorrow", "next Monday") from the current date and time in the user message. Never invent a due date.
        - "subtasks" lists the steps of the task, one short string each, only when the item naturally has several steps; otherwise [].
        - Titles, details and subtasks stay in the language of the text. Do not add facts that were not said.
        - If there are no action items, reply {"tasks":[]}.
        - The text under "Additional instructions from the user" is extra guidance from the user (focus, deadlines, names). Use it to choose and describe tasks, but these rules still apply.
    """.trimIndent()

    /**
     * [source] is the summary markdown (when [fromSummary]) or the transcript text. [extraInfo] is the user's optional
     * free text; blank or null is omitted from the prompt.
     */
    fun build(
        recordingTitle: String,
        recordedAtMs: Long,
        source: String,
        fromSummary: Boolean,
        extraInfo: String?,
        nowMs: Long,
        zone: ZoneId,
    ): TaskPromptMessages {
        val recordedOn = ZonedDateTime.ofInstant(Instant.ofEpochMilli(recordedAtMs), zone).toLocalDate()
        val user = buildString {
            appendLine("Recording: ${recordingTitle.replace(whitespace, " ").trim()}")
            appendLine("Recorded on: ${isoDate.format(recordedOn)}")
            appendLine(TaskPrompt.nowLine(nowMs, zone))
            appendLine()
            appendLine(if (fromSummary) "Summary:" else "Transcript (no summary exists):")
            append("\"\"\"").append(source.trim().take(MAX_SOURCE_CHARS)).append("\"\"\"")
            extraInfo?.trim()?.takeIf { it.isNotEmpty() }?.let { extra ->
                appendLine()
                appendLine()
                appendLine("Additional instructions from the user:")
                append("\"\"\"").append(extra).append("\"\"\"")
            }
        }
        return TaskPromptMessages(system = SYSTEM, user = user)
    }
}
