package com.ishay.summery.tasks

import com.ishay.summery.domain.TaskDraft
import com.ishay.summery.summarize.SummarizeException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class SummaryTaskParserTest {
    private val zone = ZoneId.of("Asia/Jerusalem")

    private fun parse(reply: String): List<TaskDraft> = SummaryTaskParser.parse(reply, zone, BAD_REPLY)

    @Test
    fun mapsTitleDetailsDueAndSubtasks() {
        val dateTime = LocalDateTime.of(2026, 12, 1, 9, 0).atZone(zone).toInstant().toEpochMilli()
        assertEquals(
            listOf(TaskDraft("Send report", "to the client", dateTime, listOf("Draft", "Review"))),
            parse("""{"tasks":[{"title":"Send report","details":"to the client","due":"2026-12-01T09:00:00","subtasks":["Draft","Review"]}]}"""),
        )
    }

    @Test
    fun fencedJsonWrappedInProseIsAccepted() {
        assertEquals(
            listOf(TaskDraft("Call Dana")),
            parse("Here you go:\n```json\n{\"tasks\":[{\"title\":\"Call Dana\"}]}\n```\nThanks"),
        )
    }

    @Test
    fun emptyTaskListIsValid() {
        assertEquals(emptyList<TaskDraft>(), parse("""{"tasks":[]}"""))
    }

    @Test
    fun replyWithoutTasksArrayThrowsUserMessage() {
        listOf("no json at all", """{"items":[]}""", """{"tasks":"none"}""").forEach { reply ->
            try {
                parse(reply)
                fail("expected SummarizeException for $reply")
            } catch (e: SummarizeException) {
                assertEquals(BAD_REPLY, e.message)
            }
        }
    }

    @Test
    fun blankOrNonObjectItemsAreDropped() {
        assertEquals(
            listOf(TaskDraft("Keep")),
            parse("""{"tasks":[{"title":"  "},"oops",{"details":"no title"},{"title":"Keep","details":"  "}]}"""),
        )
    }

    @Test
    fun dateOnlyDueBecomesNineAmLocal() {
        val nineAm = LocalDate.of(2026, 12, 1).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        assertEquals(
            listOf(TaskDraft("Pay rent", dueAt = nineAm)),
            parse("""{"tasks":[{"title":"Pay rent","due":"2026-12-01"}]}"""),
        )
    }

    @Test
    fun hebrewSurvives() {
        assertEquals(listOf(TaskDraft("לשלוח את הדוח")), parse("""{"tasks":[{"title":"לשלוח את הדוח"}]}"""))
    }

    @Test
    fun capsAtMaxTasks() {
        val items = (1..40).joinToString(",") { """{"title":"t$it"}""" }
        val drafts = parse("""{"tasks":[$items]}""")
        assertEquals(SummaryTaskParser.MAX_TASKS, drafts.size)
        assertEquals("t1", drafts.first().title)
    }

    private companion object {
        const val BAD_REPLY = "bad reply"
    }
}
