package com.ishay.summery.tasks.google

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleDtoTest {

    @Test
    fun tasksPageDecodesIgnoringUnknownFieldsAndMapsEveryField() {
        val page = GoogleJson.decodeFromString<GTasksPageDto>(TASKS_PAGE)

        assertEquals("next-page", page.nextPageToken)
        val tasks = page.items.map { it.toGTask() }
        assertEquals(3, tasks.size)
        assertEquals(
            GTask(
                id = "t1",
                title = "Plan trip",
                notes = "Pack bags\nBook tickets",
                completed = false,
                due = "2026-12-03T00:00:00.000Z",
                completedAt = null,
                parent = null,
                position = "00000000000000000001",
                updated = "2026-11-29T08:00:00.000Z",
                deleted = false,
                hidden = false,
            ),
            tasks[0],
        )
        assertEquals(
            GTask(
                id = "t2",
                title = "Write report",
                notes = null,
                completed = true,
                due = "2026-12-03T00:00:00.000Z",
                completedAt = "2026-11-30T10:00:00.000Z",
                parent = "t1",
                position = "00000000000000000002",
                updated = "2026-11-30T10:00:01.000Z",
                deleted = false,
                hidden = true,
            ),
            tasks[1],
        )
        assertTrue(tasks[2].deleted)
        assertFalse(tasks[2].completed)
        assertEquals("", tasks[2].title)
        assertNull(tasks[2].due)
    }

    @Test
    fun listsPageDecodesTitlesAndPagingToken() {
        val page = GoogleJson.decodeFromString<GTaskListsPageDto>(LISTS_PAGE)

        assertNull(page.nextPageToken)
        assertEquals(listOf(GTaskList(id = "l1", title = "My Tasks")), page.items.map { it.toGTaskList() })
    }

    @Test
    fun insertBodyOmitsAbsentFieldsAndSendsDateAsMidnightUtc() {
        val body = GTaskWrite(title = "Buy milk", notes = null, completed = false, dueDate = "2026-12-03")
            .toInsertBody()

        assertEquals("""{"title":"Buy milk","status":"needsAction","due":"2026-12-03T00:00:00.000Z"}""", body.toString())
    }

    @Test
    fun patchBodyClearsNotesAndDueWithJsonNullAndReopensWithNullCompleted() {
        val body = GTaskWrite(title = "Buy milk", notes = null, completed = false, dueDate = null).toPatchBody()

        assertEquals(
            """{"title":"Buy milk","notes":null,"status":"needsAction","due":null,"completed":null}""",
            body.toString(),
        )
    }

    @Test
    fun patchBodyKeepsCompletionTimeWhenCompleting() {
        val body = GTaskWrite(title = "Done", notes = "n", completed = true, dueDate = null).toPatchBody()

        assertEquals("""{"title":"Done","notes":"n","status":"completed","due":null}""", body.toString())
    }

    private companion object {
        val TASKS_PAGE = """
            {
              "kind": "tasks#tasks",
              "etag": "\"abc\"",
              "nextPageToken": "next-page",
              "items": [
                {
                  "kind": "tasks#task",
                  "id": "t1",
                  "title": "Plan trip",
                  "updated": "2026-11-29T08:00:00.000Z",
                  "selfLink": "https://example.invalid/t1",
                  "position": "00000000000000000001",
                  "notes": "Pack bags\nBook tickets",
                  "status": "needsAction",
                  "due": "2026-12-03T00:00:00.000Z",
                  "links": []
                },
                {
                  "id": "t2",
                  "title": "Write report",
                  "updated": "2026-11-30T10:00:01.000Z",
                  "parent": "t1",
                  "position": "00000000000000000002",
                  "notes": "",
                  "status": "completed",
                  "completed": "2026-11-30T10:00:00.000Z",
                  "due": "2026-12-03T00:00:00.000Z",
                  "deleted": false,
                  "hidden": true
                },
                {
                  "id": "t3",
                  "updated": "2026-11-30T11:00:00.000Z",
                  "position": "00000000000000000003",
                  "status": "needsAction",
                  "deleted": true
                }
              ]
            }
        """.trimIndent()

        val LISTS_PAGE = """
            {
              "kind": "tasks#taskLists",
              "items": [
                {"kind": "tasks#taskList", "id": "l1", "title": "My Tasks", "updated": "2026-11-29T08:00:00.000Z"}
              ]
            }
        """.trimIndent()
    }
}
