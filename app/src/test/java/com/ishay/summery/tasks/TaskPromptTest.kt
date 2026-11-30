package com.ishay.summery.tasks

import com.ishay.summery.domain.Task
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskPromptTest {
    private val zone = ZoneId.of("Asia/Jerusalem")
    // 2026-11-30 is a Monday.
    private val now = ZonedDateTime.of(2026, 11, 30, 14, 5, 0, 0, zone).toInstant().toEpochMilli()

    private fun task(id: Long, title: String) = Task(id = id, title = title, createdAt = 0, updatedAt = 0)

    @Test
    fun userMessageCarriesNowAndZone() {
        val p = TaskPrompt.build("remind me tomorrow", emptyList(), now, zone)
        assertTrue(p.user.contains("Now: 2026-11-30T14:05:00, MONDAY, time zone Asia/Jerusalem"))
        assertTrue(p.user.contains("(none)"))
    }

    @Test
    fun listsOpenTasksWithIdsAndOneLineTitles() {
        val p = TaskPrompt.build("x", listOf(task(12, "Buy milk"), task(7, "Call\n  dentist")), now, zone)
        assertTrue(p.user.contains("12 | Buy milk"))
        assertTrue(p.user.contains("7 | Call dentist"))
    }

    @Test
    fun spokenHebrewTextIsKeptVerbatim() {
        val spoken = "תמחק את המשימה על החלב"
        val p = TaskPrompt.build(spoken, listOf(task(1, "לקנות חלב")), now, zone)
        assertTrue(p.user.contains(spoken))
        assertTrue(p.user.contains("1 | לקנות חלב"))
    }

    @Test
    fun systemPromptDemandsJsonWithAllCommandTypes() {
        val system = TaskPrompt.build("a", emptyList(), now, zone).system
        listOf("commands", "create", "complete", "delete", "merge", "clarify", "ISO-8601", "subtasks", "Never invent")
            .forEach { assertTrue("missing $it", system.contains(it)) }
    }

    @Test
    fun systemPromptDoesNotDependOnTasksOrSpeech() {
        val a = TaskPrompt.build("one", emptyList(), now, zone)
        val b = TaskPrompt.build("two", listOf(task(1, "x")), now + 1_000_000, zone)
        assertEquals(a.system, b.system)
    }
}
