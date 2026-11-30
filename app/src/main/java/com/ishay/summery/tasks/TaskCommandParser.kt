package com.ishay.summery.tasks

import com.ishay.summery.domain.TaskCommand
import java.time.ZoneId
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Turns the LLM reply into [TaskCommand]s. Tolerates code fences and prose around the JSON object.
 * Ids not in [shownIds] are dropped; commands left without usable content are dropped. When nothing usable
 * remains the result is a single [TaskCommand.Clarify] carrying [unclearMessage].
 */
object TaskCommandParser {
    fun parse(
        reply: String,
        shownIds: Set<Long>,
        zone: ZoneId,
        unclearMessage: String,
        mergeMessage: String,
    ): List<TaskCommand> {
        val commands = jsonObjectIn(reply)?.get("commands") as? JsonArray
            ?: return listOf(TaskCommand.Clarify(unclearMessage))
        val parsed = commands.mapNotNull { element ->
            (element as? JsonObject)?.let { parseCommand(it, shownIds, zone, unclearMessage, mergeMessage) }
        }
        return parsed.ifEmpty { listOf(TaskCommand.Clarify(unclearMessage)) }
    }

    private fun parseCommand(
        obj: JsonObject,
        shownIds: Set<Long>,
        zone: ZoneId,
        unclearMessage: String,
        mergeMessage: String,
    ): TaskCommand? = when (obj.text("type")?.lowercase()) {
        "create" -> obj.text("title")?.let { title ->
            TaskCommand.Create(title, obj.text("notes"), obj.dueAt(zone), obj.subtaskTitles())
        }
        "complete" -> ids(obj, shownIds).takeIf { it.isNotEmpty() }?.let { TaskCommand.Complete(it) }
        "delete" -> ids(obj, shownIds).takeIf { it.isNotEmpty() }?.let { TaskCommand.Delete(it) }
        "merge" -> {
            val ids = ids(obj, shownIds)
            if (ids.size < 2) {
                TaskCommand.Clarify(mergeMessage)
            } else {
                obj.text("title")?.let { TaskCommand.Merge(ids, it, obj.text("notes"), obj.dueAt(zone), obj.subtaskTitles()) }
            }
        }
        "clarify" -> TaskCommand.Clarify(obj.text("message") ?: unclearMessage)
        else -> null
    }

    private fun ids(obj: JsonObject, shownIds: Set<Long>): List<Long> {
        val raw = obj["ids"] ?: obj["id"]
        val values = when (raw) {
            null -> emptyList()
            is JsonArray -> raw.toList()
            else -> listOf(raw)
        }
        return values
            .mapNotNull { (it as? JsonPrimitive)?.content?.toLongOrNull() }
            .filter { it in shownIds }
            .distinct()
    }
}
