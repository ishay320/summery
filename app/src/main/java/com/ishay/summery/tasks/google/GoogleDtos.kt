package com.ishay.summery.tasks.google

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal val GoogleJson = Json { ignoreUnknownKeys = true }

@Serializable
internal data class GTaskListsPageDto(
    val items: List<GTaskListDto> = emptyList(),
    val nextPageToken: String? = null,
)

@Serializable
internal data class GTaskListDto(
    val id: String,
    val title: String = "",
)

@Serializable
internal data class GTasksPageDto(
    val items: List<GTaskDto> = emptyList(),
    val nextPageToken: String? = null,
)

@Serializable
internal data class GTaskDto(
    val id: String,
    val title: String = "",
    val notes: String? = null,
    val status: String = "needsAction",
    val due: String? = null,
    val completed: String? = null,
    val parent: String? = null,
    val position: String = "",
    val updated: String = "",
    val deleted: Boolean = false,
    val hidden: Boolean = false,
)

internal fun GTaskListDto.toGTaskList(): GTaskList = GTaskList(id = id, title = title)

internal fun GTaskDto.toGTask(): GTask = GTask(
    id = id,
    title = title,
    notes = notes.orNullIfEmpty(),
    completed = status == "completed",
    due = due.orNullIfEmpty(),
    completedAt = completed.orNullIfEmpty(),
    parent = parent.orNullIfEmpty(),
    position = position,
    updated = updated,
    deleted = deleted,
    hidden = hidden,
)

/** Insert body: absent optional fields are omitted. */
internal fun GTaskWrite.toInsertBody(): JsonObject = buildJsonObject {
    put("title", title)
    notes?.let { put("notes", it) }
    put("status", if (completed) "completed" else "needsAction")
    dueDate?.let { put("due", it.toDueTimestamp()) }
}

/**
 * PATCH body: explicit JSON nulls clear notes and due. Reopening also sends `completed: null`,
 * because Google keeps the completion time otherwise.
 */
internal fun GTaskWrite.toPatchBody(): JsonObject = buildJsonObject {
    put("title", title)
    put("notes", notes)
    put("status", if (completed) "completed" else "needsAction")
    put("due", dueDate?.toDueTimestamp())
    if (!completed) put("completed", JsonNull)
}

private fun String?.orNullIfEmpty(): String? = this?.takeIf { it.isNotEmpty() }

private fun String.toDueTimestamp(): String = "${this}T00:00:00.000Z"
