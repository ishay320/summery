package com.ishay.summery.tasks.google

import com.ishay.summery.domain.Subtask
import com.ishay.summery.domain.Task
import com.ishay.summery.domain.TaskSources
import com.ishay.summery.domain.TaskStatus
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GoogleTaskMapperTest {
    private val zone: ZoneId = ZoneId.of("Asia/Jerusalem")

    private fun localMs(y: Int, mo: Int, d: Int, h: Int, mi: Int = 0): Long =
        ZonedDateTime.of(y, mo, d, h, mi, 0, 0, zone).toInstant().toEpochMilli()

    private fun gtask(
        id: String,
        title: String,
        parent: String? = null,
        position: String = "00000001",
        updated: String = "2026-01-01T00:00:00.000Z",
        completed: Boolean = false,
        due: String? = null,
        completedAt: String? = null,
        notes: String? = null,
    ) = GTask(id, title, notes, completed, due, completedAt, parent, position, updated, deleted = false, hidden = false)

    private fun localTask(
        title: String,
        dueAt: Long? = null,
        status: TaskStatus = TaskStatus.OPEN,
        notes: String? = null,
        id: Long = 0,
    ) = Task(id = id, title = title, notes = notes, status = status, createdAt = 100, updatedAt = 200, dueAt = dueAt)

    @Test
    fun toWriteSendsDueDateInLocalZone() {
        val write = GoogleTaskMapper.toWrite(localTask("a", dueAt = localMs(2026, 12, 3, 1)), zone)
        assertEquals("2026-12-03", write.dueDate)
    }

    @Test
    fun toWriteWithoutDueClearsDate() {
        assertNull(GoogleTaskMapper.toWrite(localTask("a"), zone).dueDate)
    }

    @Test
    fun toWriteMarksDoneAndKeepsNotes() {
        val write = GoogleTaskMapper.toWrite(localTask("a", status = TaskStatus.DONE, notes = "n"), zone)
        assertEquals(true, write.completed)
        assertEquals("n", write.notes)
    }

    @Test
    fun toLocalNewTaskGetsNineAmDueInLocalZone() {
        val local = GoogleTaskMapper.toLocal(
            gtask("r1", "a", due = "2026-12-03T00:00:00.000Z"), emptyList(), "L1", null, zone, nowMs = 555,
        )
        assertEquals(localMs(2026, 12, 3, 9), local.dueAt)
    }

    @Test
    fun toLocalKeepsExistingTimeWhenDateUnchanged() {
        val existing = localTask("a", dueAt = localMs(2026, 12, 3, 18, 30), id = 7)
        val local = GoogleTaskMapper.toLocal(
            gtask("r1", "a", due = "2026-12-03T00:00:00.000Z"), emptyList(), "L1", existing, zone, nowMs = 555,
        )
        assertEquals(existing.dueAt, local.dueAt)
        assertEquals(7L, local.id)
    }

    @Test
    fun toLocalResetsTimeWhenDateChanged() {
        val existing = localTask("a", dueAt = localMs(2026, 12, 2, 18, 30))
        val local = GoogleTaskMapper.toLocal(
            gtask("r1", "a", due = "2026-12-03T00:00:00.000Z"), emptyList(), "L1", existing, zone, nowMs = 555,
        )
        assertEquals(localMs(2026, 12, 3, 9), local.dueAt)
    }

    @Test
    fun toLocalWithoutRemoteDueClearsDue() {
        val existing = localTask("a", dueAt = localMs(2026, 12, 3, 18, 30))
        assertNull(GoogleTaskMapper.toLocal(gtask("r1", "a"), emptyList(), "L1", existing, zone, nowMs = 555).dueAt)
    }

    @Test
    fun toLocalCompletedUsesRemoteCompletionTime() {
        val local = GoogleTaskMapper.toLocal(
            gtask("r1", "a", completed = true, completedAt = "2026-12-01T10:00:00.000Z"),
            emptyList(), "L1", null, zone, nowMs = 555,
        )
        assertEquals(TaskStatus.DONE, local.status)
        assertEquals(Instant.parse("2026-12-01T10:00:00Z").toEpochMilli(), local.completedAt)
    }

    @Test
    fun toLocalCompletedWithoutRemoteTimeUsesNow() {
        val local = GoogleTaskMapper.toLocal(gtask("r1", "a", completed = true), emptyList(), "L1", null, zone, nowMs = 555)
        assertEquals(555L, local.completedAt)
    }

    @Test
    fun toLocalOpenTaskHasNoCompletionAndEmptyNotesAreNull() {
        val local = GoogleTaskMapper.toLocal(gtask("r1", "a", notes = ""), emptyList(), "L1", null, zone, nowMs = 555)
        assertEquals(TaskStatus.OPEN, local.status)
        assertNull(local.completedAt)
        assertNull(local.notes)
        assertEquals(TaskSources.GOOGLE, local.source)
        assertEquals("r1", local.externalId)
        assertEquals("L1", local.listId)
    }

    @Test
    fun toLocalMapsSubtasksAndUsesLatestVersion() {
        val top = gtask("r1", "top", updated = "2026-01-01T00:00:00.000Z")
        val subs = listOf(
            gtask("c1", "milk", parent = "r1", completed = true, updated = "2026-01-05T00:00:00.000Z"),
            gtask("c2", "eggs", parent = "r1", updated = "2026-01-02T00:00:00.000Z"),
        )
        val local = GoogleTaskMapper.toLocal(top, subs, "L1", null, zone, nowMs = 555)
        assertEquals(
            listOf(Subtask(title = "milk", done = true, externalId = "c1"), Subtask(title = "eggs", externalId = "c2")),
            local.subtasks,
        )
        assertEquals(Instant.parse("2026-01-05T00:00:00Z").toEpochMilli(), local.updatedAt)
    }

    @Test
    fun childIndexSortsByPositionAndDescendantsFlattenDepthFirst() {
        val live = listOf(
            gtask("c2", "b", parent = "p", position = "2"),
            gtask("g1", "deep", parent = "c1", position = "1"),
            gtask("c1", "a", parent = "p", position = "1"),
            gtask("p", "top"),
        )
        val index = GoogleTaskMapper.childIndex(live)
        assertEquals(listOf("c1", "c2"), index.getValue("p").map { it.id })
        assertEquals(listOf("c1", "g1", "c2"), GoogleTaskMapper.descendants("p", index).map { it.id })
    }
}
