package com.ishay.summery.tasks

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal const val MAX_SUBTASKS = 20

/** Date-only due values mean this local time. */
private val DATE_ONLY_TIME: LocalTime = LocalTime.of(9, 0)

private val json = Json { isLenient = true }

/** The first `{` .. last `}` of [reply] as a JSON object; null when there is none or it does not parse. */
internal fun jsonObjectIn(reply: String): JsonObject? {
    val start = reply.indexOf('{')
    val end = reply.lastIndexOf('}')
    if (start < 0 || end <= start) return null
    return runCatching { json.parseToJsonElement(reply.substring(start, end + 1)) as? JsonObject }.getOrNull()
}

/** The `due` field: ISO-8601 instant, local date-time, or local date (09:00). Null when unparsable. */
internal fun JsonObject.dueAt(zone: ZoneId): Long? = text("due")?.let { parseDue(it, zone) }

private fun parseDue(text: String, zone: ZoneId): Long? {
    val s = text.trim()
    return runCatching { OffsetDateTime.parse(s).toInstant() }
        .recoverCatching { LocalDateTime.parse(s).atZone(zone).toInstant() }
        .recoverCatching { LocalDate.parse(s).atTime(DATE_ONLY_TIME).atZone(zone).toInstant() }
        .getOrNull()
        ?.toEpochMilli()
}

/** Trimmed non-blank string field, or null. */
internal fun JsonObject.text(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }

/** The `subtasks` array as trimmed non-blank titles, at most [MAX_SUBTASKS]. */
internal fun JsonObject.subtaskTitles(): List<String> =
    (this["subtasks"] as? JsonArray).orEmpty()
        .mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.trim()?.takeIf { s -> s.isNotEmpty() } }
        .take(MAX_SUBTASKS)
