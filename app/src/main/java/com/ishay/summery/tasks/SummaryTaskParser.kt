package com.ishay.summery.tasks

import com.ishay.summery.domain.TaskDraft
import com.ishay.summery.summarize.SummarizeException
import java.time.ZoneId
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** Turns the summary-to-tasks LLM reply into [TaskDraft]s. Tolerates code fences and prose around the JSON. */
object SummaryTaskParser {
    const val MAX_TASKS = 30

    /**
     * Throws [SummarizeException] with [badReplyMessage] when the reply has no `tasks` array. An empty list is a
     * valid answer (no action items). Items without a title are dropped.
     */
    fun parse(reply: String, zone: ZoneId, badReplyMessage: String): List<TaskDraft> {
        val tasks = jsonObjectIn(reply)?.get("tasks") as? JsonArray
            ?: throw SummarizeException(badReplyMessage)
        return tasks
            .mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                val title = obj.text("title") ?: return@mapNotNull null
                TaskDraft(
                    title = title,
                    notes = obj.text("details"),
                    dueAt = obj.dueAt(zone),
                    subtasks = obj.subtaskTitles(),
                )
            }
            .take(MAX_TASKS)
    }
}
