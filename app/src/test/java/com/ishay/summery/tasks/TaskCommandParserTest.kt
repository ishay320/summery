package com.ishay.summery.tasks

import com.ishay.summery.domain.TaskCommand
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class TaskCommandParserTest {
    private val zone = ZoneId.of("Asia/Jerusalem")
    private val shown = setOf(1L, 2L, 3L)

    private fun parse(reply: String, ids: Set<Long> = shown): List<TaskCommand> =
        TaskCommandParser.parse(reply, ids, zone, UNCLEAR, MERGE)

    @Test
    fun acceptsFencedJsonWrappedInProse() {
        val reply = """
            Sure, here you go:
            ```json
            {"commands":[{"type":"create","title":"Call mom"}]}
            ```
            Hope that helps.
        """.trimIndent()
        assertEquals(listOf(TaskCommand.Create("Call mom")), parse(reply))
    }

    @Test
    fun malformedRepliesBecomeClarify() {
        assertEquals(listOf(TaskCommand.Clarify(UNCLEAR)), parse("not json at all"))
        assertEquals(listOf(TaskCommand.Clarify(UNCLEAR)), parse("""{"commands":[{"type":"create",""".trimIndent()))
        assertEquals(listOf(TaskCommand.Clarify(UNCLEAR)), parse("""{"items":[]}"""))
        assertEquals(listOf(TaskCommand.Clarify(UNCLEAR)), parse("""{"commands":[]}"""))
    }

    @Test
    fun unknownIdsAreDropped() {
        assertEquals(
            listOf(TaskCommand.Complete(listOf(1L))),
            parse("""{"commands":[{"type":"complete","ids":[1,99]}]}"""),
        )
        assertEquals(
            listOf(TaskCommand.Clarify(UNCLEAR)),
            parse("""{"commands":[{"type":"delete","ids":[99]}]}"""),
        )
    }

    @Test
    fun numericStringIdsAreAccepted() {
        assertEquals(
            listOf(TaskCommand.Delete(listOf(2L))),
            parse("""{"commands":[{"type":"delete","ids":["2"]}]}"""),
        )
    }

    @Test
    fun mergeNeedsTwoDistinctKnownIds() {
        assertEquals(
            listOf(TaskCommand.Clarify(MERGE)),
            parse("""{"commands":[{"type":"merge","ids":[1,99],"title":"X"}]}"""),
        )
        assertEquals(
            listOf(TaskCommand.Clarify(MERGE)),
            parse("""{"commands":[{"type":"merge","ids":[1,1],"title":"X"}]}"""),
        )
        assertEquals(
            listOf(TaskCommand.Merge(listOf(1L, 2L), "Groceries", null)),
            parse("""{"commands":[{"type":"merge","ids":[1,2],"title":"Groceries"}]}"""),
        )
    }

    @Test
    fun emptyTitleIsDropped() {
        assertEquals(
            listOf(TaskCommand.Create("Pay rent")),
            parse("""{"commands":[{"type":"create","title":"  "},{"type":"create","title":"Pay rent"}]}"""),
        )
        assertEquals(
            listOf(TaskCommand.Clarify(UNCLEAR)),
            parse("""{"commands":[{"type":"create","title":""}]}"""),
        )
    }

    @Test
    fun hebrewTextSurvives() {
        val reply = """{"commands":[{"type":"create","title":"לקנות חלב","notes":"בסופר"},""" +
            """{"type":"clarify","message":"איזו משימה?"}]}"""
        assertEquals(
            listOf(TaskCommand.Create("לקנות חלב", "בסופר"), TaskCommand.Clarify("איזו משימה?")),
            parse(reply),
        )
    }

    @Test
    fun dueDatesAreResolvedInGivenZone() {
        val dateTime = LocalDateTime.of(2026, 12, 1, 9, 0).atZone(zone).toInstant().toEpochMilli()
        val dateOnly = LocalDate.of(2026, 12, 1).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        val withOffset = Instant.parse("2026-12-01T09:00:00Z").toEpochMilli()
        assertEquals(
            listOf(TaskCommand.Create("Dentist", null, dateTime)),
            parse("""{"commands":[{"type":"create","title":"Dentist","due":"2026-12-01T09:00:00"}]}"""),
        )
        assertEquals(
            listOf(TaskCommand.Create("Dentist", null, dateOnly)),
            parse("""{"commands":[{"type":"create","title":"Dentist","due":"2026-12-01"}]}"""),
        )
        assertEquals(
            listOf(TaskCommand.Create("Dentist", null, withOffset)),
            parse("""{"commands":[{"type":"create","title":"Dentist","due":"2026-12-01T09:00:00Z"}]}"""),
        )
        assertEquals(
            listOf(TaskCommand.Create("Dentist", null, null)),
            parse("""{"commands":[{"type":"create","title":"Dentist","due":"next week-ish"}]}"""),
        )
    }

    @Test
    fun createAndMergeCarryDueAndSubtasks() {
        val dateTime = LocalDateTime.of(2026, 12, 1, 9, 0).atZone(zone).toInstant().toEpochMilli()
        assertEquals(
            listOf(TaskCommand.Create("Trip", "bring passport", dateTime, listOf("Book flight", "Pack"))),
            parse("""{"commands":[{"type":"create","title":"Trip","notes":"bring passport","due":"2026-12-01T09:00:00","subtasks":["Book flight","Pack"]}]}"""),
        )
        assertEquals(
            listOf(TaskCommand.Merge(listOf(1L, 2L), "Trip", null, dateTime, listOf("Pack"))),
            parse("""{"commands":[{"type":"merge","ids":[1,2],"title":"Trip","due":"2026-12-01T09:00:00","subtasks":["Pack"]}]}"""),
        )
    }

    @Test
    fun blankAndExcessSubtasksAreTrimmedAndCapped() {
        val many = (1..25).joinToString(",") { "\"s$it\"" }
        val created = parse("""{"commands":[{"type":"create","title":"Big","subtasks":[" ",$many]}]}""").single()
        assertEquals((1..20).map { "s$it" }, (created as TaskCommand.Create).subtasks)
    }

    @Test
    fun clarifyWithoutMessageUsesFallback() {
        assertEquals(
            listOf(TaskCommand.Clarify(UNCLEAR)),
            parse("""{"commands":[{"type":"clarify"}]}"""),
        )
    }

    private companion object {
        const val UNCLEAR = "unclear"
        const val MERGE = "merge"
    }
}
