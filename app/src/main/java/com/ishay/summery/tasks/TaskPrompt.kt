package com.ishay.summery.tasks

import com.ishay.summery.domain.Task
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

data class TaskPromptMessages(val system: String, val user: String)

/** Prompt for one spoken command. The model sees only the transcript and the open task ids + titles. */
object TaskPrompt {
    private val isoLocal = DateTimeFormatter.ISO_LOCAL_DATE_TIME
    private val whitespace = Regex("\\s+")

    private val SYSTEM = """
        You turn one spoken command about a to-do list into JSON. The user speaks Hebrew or English.
        Reply with ONLY one JSON object, no prose and no code fences:
        {"commands":[...]}
        Allowed commands, exactly these shapes:
        {"type":"create","title":"...","notes":null,"due":null,"subtasks":[]}
        {"type":"complete","ids":[1,2]}
        {"type":"delete","ids":[1]}
        {"type":"merge","ids":[1,2],"title":"...","notes":null,"due":null,"subtasks":[]}
        {"type":"clarify","message":"..."}
        Rules:
        - "ids" are ids from the OPEN TASKS list in the user message. Never invent an id.
        - Match tasks by meaning, not by exact words: "get milk" matches "Buy milk".
        - If the command names no task, names one that is not in the list, or could match several tasks, reply with a single clarify command asking what the user means. Do not guess.
        - A request to add something is create. Several items in one command are several create commands.
        - merge replaces two or more OPEN TASKS with one new task; give it a short combined title.
        - complete marks tasks done; delete removes tasks. Do only what the user asked for.
        - "due" is an ISO-8601 local date-time such as 2026-12-01T09:00:00 (no offset) when a time is said, a date such as 2026-12-01 when only a day is said, or null when no date is said.
        - "subtasks" are short checklist steps of the task, one string each, only when the user names several parts or steps; otherwise []. Never invent steps.
        - Resolve relative dates ("tomorrow", "next Monday", "in two hours") from the current date and time given in the user message.
        - Titles, notes and clarify messages stay in the language the user spoke. Keep titles short; do not add facts that were not said.
    """.trimIndent()

    fun build(spoken: String, openTasks: List<Task>, nowMs: Long, zone: ZoneId): TaskPromptMessages {
        val user = buildString {
            appendLine(nowLine(nowMs, zone))
            appendLine("Open tasks (id | title):")
            if (openTasks.isEmpty()) {
                appendLine("(none)")
            } else {
                openTasks.forEach { appendLine("${it.id} | ${it.title.replace(whitespace, " ").trim()}") }
            }
            append("Spoken command:\n\"\"\"").append(spoken.trim()).append("\"\"\"")
        }
        return TaskPromptMessages(system = SYSTEM, user = user)
    }

    /** "Now: ..." line shared with other prompts: local date-time, weekday and zone. */
    internal fun nowLine(nowMs: Long, zone: ZoneId): String {
        val now = ZonedDateTime.ofInstant(Instant.ofEpochMilli(nowMs), zone)
            .truncatedTo(ChronoUnit.SECONDS)
            .toLocalDateTime()
        return "Now: ${isoLocal.format(now)}, ${now.dayOfWeek}, time zone ${zone.id}"
    }
}
