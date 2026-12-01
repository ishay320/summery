package com.ishay.summery.tasks.google

import com.ishay.summery.domain.Subtask
import com.ishay.summery.domain.SyncResult
import com.ishay.summery.domain.SyncTask
import com.ishay.summery.domain.Task
import com.ishay.summery.domain.TaskSources
import com.ishay.summery.domain.TaskSyncState
import com.ishay.summery.domain.TaskSyncStore
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleTaskSyncTest {
    private val zone = ZoneId.of("Asia/Jerusalem")
    private val t0 = "2026-01-01T00:00:00.000Z"
    private val t0Ms = Instant.parse(t0).toEpochMilli()
    private val t5 = "2026-01-05T00:00:00.000Z"
    private val t5Ms = Instant.parse(t5).toEpochMilli()
    private val localOldMs = Instant.parse("2026-01-03T00:00:00Z").toEpochMilli()
    private val localNewMs = Instant.parse("2026-01-09T00:00:00Z").toEpochMilli()

    private fun engine(remote: FakeRemote, store: FakeStore) =
        GoogleTaskSync(remote, store, "L1", clock = { 1_000L }, zone = zone)

    private fun remote(
        id: String,
        title: String,
        parent: String? = null,
        position: String = "1",
        updated: String = t0,
        deleted: Boolean = false,
    ) = GTask(id, title, null, false, null, null, parent, position, updated, deleted = deleted, hidden = false)

    private fun local(
        id: Long,
        title: String,
        externalId: String?,
        state: TaskSyncState,
        remoteUpdatedAt: Long?,
        updatedAt: Long = localOldMs,
        subtasks: List<Subtask> = emptyList(),
        listId: String = "L1",
    ) = SyncTask(
        Task(id = id, title = title, createdAt = 1, updatedAt = updatedAt, subtasks = subtasks, source = TaskSources.GOOGLE, listId = listId, externalId = externalId),
        state,
        remoteUpdatedAt,
    )

    @Test
    fun newLocalTaskIsInsertedWithSubtasks() = runBlocking {
        val remote = FakeRemote()
        val store = FakeStore(
            local(1, "Buy", null, TaskSyncState.DIRTY, null, subtasks = listOf(Subtask(id = 1, title = "milk"), Subtask(id = 2, title = "eggs"))),
        )
        val result = engine(remote, store).run()
        assertEquals(SyncResult(1, 0, 0, 0), result)
        assertEquals(
            listOf("insert:Buy:parent=null:previous=null", "insert:milk:parent=g1:previous=null", "insert:eggs:parent=g1:previous=g2"),
            remote.calls,
        )
        val row = store.rows.getValue(1)
        assertEquals(TaskSyncState.CLEAN, row.state)
        assertEquals("g1", row.task.externalId)
        assertEquals(listOf("g2", "g3"), row.task.subtasks.map { it.externalId })
    }

    @Test
    fun childInsertFailureLeavesRowRetryableWithoutDuplicateParent() = runBlocking {
        val remote = FakeRemote()
        remote.failInsertTitle = "eggs"
        val store = FakeStore(
            local(1, "Trip", null, TaskSyncState.DIRTY, null, subtasks = listOf(Subtask(id = 1, title = "eggs"), Subtask(id = 2, title = "milk"))),
        )
        assertTrue(runCatching { engine(remote, store).run() }.isFailure)
        val afterFailure = store.rows.getValue(1)
        assertEquals(TaskSyncState.DIRTY, afterFailure.state)
        assertEquals("g1", afterFailure.task.externalId)

        remote.failInsertTitle = null
        remote.calls.clear()
        assertEquals(SyncResult(1, 0, 0, 0), engine(remote, store).run())
        assertEquals(
            listOf("patch:g1:Trip", "insert:eggs:parent=g1:previous=null", "insert:milk:parent=g1:previous=g2"),
            remote.calls,
        )
        assertEquals(1, remote.items.values.count { !it.deleted && it.parent == null })
        val row = store.rows.getValue(1)
        assertEquals(TaskSyncState.CLEAN, row.state)
        assertEquals(listOf("g2", "g3"), row.task.subtasks.map { it.externalId })
    }

    @Test
    fun partialChildInsertKeepsLocalSubtasksAndPushesRest() = runBlocking {
        val remote = FakeRemote()
        remote.failInsertTitle = "milk"
        val store = FakeStore(
            local(1, "Trip", null, TaskSyncState.DIRTY, null, subtasks = listOf(Subtask(id = 1, title = "eggs"), Subtask(id = 2, title = "milk"))),
        )
        assertTrue(runCatching { engine(remote, store).run() }.isFailure)
        assertEquals(listOf("g2"), store.rows.getValue(1).task.subtasks.mapNotNull { it.externalId })

        remote.failInsertTitle = null
        remote.calls.clear()
        assertEquals(SyncResult(1, 0, 0, 0), engine(remote, store).run())
        assertEquals(listOf("patch:g1:Trip", "insert:milk:parent=g1:previous=g2"), remote.calls)
        assertEquals(1, remote.items.values.count { !it.deleted && it.parent == null })
        val row = store.rows.getValue(1)
        assertEquals(TaskSyncState.CLEAN, row.state)
        assertEquals(listOf("g2", "g3"), row.task.subtasks.map { it.externalId })
    }

    @Test
    fun editDuringPushKeepsRowDirty() = runBlocking {
        val remote = FakeRemote(remote("r1", "Buy"))
        val store = FakeStore(local(1, "Buy milk", "r1", TaskSyncState.DIRTY, t0Ms, updatedAt = localOldMs))
        remote.onPatch = { store.simulateEdit(1, "Buy bread", localNewMs) }
        assertEquals(SyncResult(1, 0, 0, 0), engine(remote, store).run())
        val row = store.rows.getValue(1)
        assertEquals(TaskSyncState.DIRTY, row.state)
        assertEquals("Buy bread", row.task.title)
        assertEquals("r1", row.task.externalId)
    }

    @Test
    fun localEditIsPatchedToRemote() = runBlocking {
        val remote = FakeRemote(remote("r1", "Buy"))
        val store = FakeStore(local(1, "Buy milk", "r1", TaskSyncState.DIRTY, t0Ms, updatedAt = localOldMs))
        assertEquals(SyncResult(1, 0, 0, 0), engine(remote, store).run())
        assertEquals(listOf("patch:r1:Buy milk"), remote.calls)
        val row = store.rows.getValue(1)
        assertEquals(TaskSyncState.CLEAN, row.state)
        assertTrue(row.remoteUpdatedAt!! > t0Ms)
    }

    @Test
    fun remoteEditIsPulledIntoLocal() = runBlocking {
        val remote = FakeRemote(remote("r1", "Buy eggs", updated = t5))
        val store = FakeStore(local(1, "Buy", "r1", TaskSyncState.CLEAN, t0Ms, updatedAt = t0Ms))
        assertEquals(SyncResult(0, 1, 0, 0), engine(remote, store).run())
        assertEquals(emptyList<String>(), remote.calls)
        val row = store.rows.getValue(1)
        assertEquals("Buy eggs", row.task.title)
        assertEquals(t5Ms, row.remoteUpdatedAt)
    }

    @Test
    fun bothEditedLocalNewerKeepsLocal() = runBlocking {
        val remote = FakeRemote(remote("r1", "Remote", updated = t5))
        val store = FakeStore(local(1, "Local", "r1", TaskSyncState.DIRTY, t0Ms, updatedAt = localNewMs))
        assertEquals(SyncResult(1, 0, 0, 0), engine(remote, store).run())
        assertEquals(listOf("patch:r1:Local"), remote.calls)
    }

    @Test
    fun bothEditedRemoteNewerKeepsRemote() = runBlocking {
        val remote = FakeRemote(remote("r1", "Remote", updated = t5))
        val store = FakeStore(local(1, "Local", "r1", TaskSyncState.DIRTY, t0Ms, updatedAt = localOldMs))
        assertEquals(SyncResult(0, 1, 0, 0), engine(remote, store).run())
        assertEquals(emptyList<String>(), remote.calls)
        assertEquals("Remote", store.rows.getValue(1).task.title)
    }

    @Test
    fun remoteDeletePurgesCleanLocal() = runBlocking {
        val remote = FakeRemote(remote("r1", "Buy", deleted = true))
        val store = FakeStore(local(1, "Buy", "r1", TaskSyncState.CLEAN, t0Ms, updatedAt = t0Ms))
        assertEquals(SyncResult(0, 0, 1, 0), engine(remote, store).run())
        assertTrue(store.rows.isEmpty())
    }

    @Test
    fun remoteDeleteRecreatesDirtyLocal() = runBlocking {
        val remote = FakeRemote(remote("r1", "Buy", deleted = true))
        val store = FakeStore(local(1, "Buy", "r1", TaskSyncState.DIRTY, t0Ms, updatedAt = localNewMs))
        assertEquals(SyncResult(1, 0, 0, 0), engine(remote, store).run())
        assertEquals(listOf("insert:Buy:parent=null:previous=null"), remote.calls)
        assertEquals("g1", store.rows.getValue(1).task.externalId)
    }

    @Test
    fun tombstoneDeletesRemoteAndIsNotResurrected() = runBlocking {
        val remote = FakeRemote(remote("r1", "Buy"))
        val store = FakeStore(local(1, "Buy", "r1", TaskSyncState.DELETED, t0Ms, updatedAt = localNewMs))
        assertEquals(SyncResult(0, 0, 0, 1), engine(remote, store).run())
        assertEquals(listOf("delete:r1"), remote.calls)
        assertTrue(store.rows.isEmpty())
    }

    @Test
    fun subtasksAreReconciledByExternalId() = runBlocking {
        val remote = FakeRemote(
            remote("R1", "Old top"),
            remote("S1", "eggs", parent = "R1", position = "1"),
            remote("S2", "old", parent = "R1", position = "2"),
        )
        val store = FakeStore(
            local(
                1, "Top", "R1", TaskSyncState.DIRTY, t0Ms, updatedAt = localNewMs,
                subtasks = listOf(Subtask(id = 10, title = "eggs-2", externalId = "S1"), Subtask(id = 11, title = "milk")),
            ),
        )
        assertEquals(SyncResult(1, 0, 0, 0), engine(remote, store).run())
        assertEquals(
            listOf("patch:R1:Top", "patch:S1:eggs-2", "insert:milk:parent=R1:previous=S1", "delete:S2"),
            remote.calls,
        )
        assertEquals(listOf("S1", "g1"), store.rows.getValue(1).task.subtasks.map { it.externalId })
    }

    @Test
    fun newRemoteTaskIsPulledWithFlattenedSubtasks() = runBlocking {
        val remote = FakeRemote(
            remote("R5", "Trip"),
            remote("C1", "sub", parent = "R5", position = "1"),
            remote("G", "deep", parent = "C1", position = "1"),
        )
        val store = FakeStore()
        val engine = engine(remote, store)
        assertEquals(SyncResult(0, 1, 0, 0), engine.run())
        val row = store.rows.values.single()
        assertEquals("R5", row.task.externalId)
        assertEquals(listOf("sub", "deep"), row.task.subtasks.map { it.title })
        assertEquals(listOf("C1", "G"), row.task.subtasks.map { it.externalId })
        assertEquals(SyncResult(0, 0, 0, 0), engine.run())
    }

    @Test
    fun runOnOneListLeavesOtherListsRowsAlone() = runBlocking {
        val remote = FakeRemote(remote("r1", "Work item"), remote("r2", "New remote"))
        val store = FakeStore(
            local(1, "Work item", "r1", TaskSyncState.CLEAN, t0Ms, updatedAt = t0Ms),
            local(2, "Personal new", null, TaskSyncState.DIRTY, null, listId = "L2"),
            local(3, "Personal clean", "p1", TaskSyncState.CLEAN, t0Ms, updatedAt = t0Ms, listId = "L2"),
        )
        assertEquals(SyncResult(0, 1, 0, 0), engine(remote, store).run())
        assertEquals(emptyList<String>(), remote.calls)
        assertEquals(TaskSyncState.DIRTY, store.rows.getValue(2).state)
        assertEquals(TaskSyncState.CLEAN, store.rows.getValue(3).state)
        val pulled = store.rows.values.single { it.task.externalId == "r2" }
        assertEquals("L1", pulled.task.listId)
    }

    @Test
    fun failedListRunLeavesStoreUntouchedForOtherList() = runBlocking {
        val remote = FakeRemote()
        remote.failListId = "L1"
        val store = FakeStore(
            local(1, "Work", "r1", TaskSyncState.DIRTY, t0Ms, updatedAt = localNewMs),
            local(2, "Personal", null, TaskSyncState.DIRTY, null, listId = "L2"),
        )
        assertTrue(runCatching { engine(remote, store).run() }.isFailure)
        assertEquals(SyncResult(1, 0, 0, 0), GoogleTaskSync(remote, store, "L2", clock = { 1_000L }, zone = zone).run())
        assertEquals(TaskSyncState.DIRTY, store.rows.getValue(1).state)
        assertEquals("g1", store.rows.getValue(2).task.externalId)
    }
}

private class FakeRemote(vararg seed: GTask) : GoogleTasksRemote {
    val items = LinkedHashMap<String, GTask>().apply { seed.forEach { put(it.id, it) } }
    val calls = mutableListOf<String>()
    var failInsertTitle: String? = null
    var onPatch: (() -> Unit)? = null
    var failListId: String? = null
    private var nextId = 1
    private var tick = Instant.parse("2026-02-01T00:00:00Z").toEpochMilli()

    private fun stamp(): String {
        tick += 1000
        return Instant.ofEpochMilli(tick).toString()
    }

    override suspend fun lists(): List<GTaskList> = listOf(GTaskList("L1", "Work"))

    override suspend fun tasks(listId: String): List<GTask> {
        if (listId == failListId) throw GoogleTasksException.Network("boom")
        return items.values.toList()
    }

    override suspend fun insert(listId: String, task: GTaskWrite, parent: String?, previous: String?): GTask {
        calls += "insert:${task.title}:parent=$parent:previous=$previous"
        if (task.title == failInsertTitle) throw GoogleTasksException.Network("boom")
        val id = "g${nextId++}"
        val created = GTask(
            id, task.title, task.notes, task.completed, task.dueDate?.let { "${it}T00:00:00.000Z" }, null,
            parent, id, stamp(), deleted = false, hidden = false,
        )
        items[id] = created
        return created
    }

    override suspend fun patch(listId: String, taskId: String, task: GTaskWrite): GTask {
        calls += "patch:$taskId:${task.title}"
        val old = items[taskId] ?: throw GoogleTasksException.NotFound("missing $taskId")
        val patched = old.copy(title = task.title, notes = task.notes, completed = task.completed, updated = stamp())
        items[taskId] = patched
        onPatch?.invoke()
        return patched
    }

    override suspend fun delete(listId: String, taskId: String) {
        calls += "delete:$taskId"
        items[taskId]?.let { items[taskId] = it.copy(deleted = true) }
    }
}

private class FakeStore(vararg seed: SyncTask) : TaskSyncStore {
    val rows = LinkedHashMap<Long, SyncTask>().apply { seed.forEach { put(it.task.id, it) } }
    private var nextId = 100L

    override suspend fun all(source: String, listId: String): List<SyncTask> =
        rows.values.filter { it.task.source == source && it.task.listId == listId }

    override suspend fun saveFromRemote(source: String, task: Task, remoteUpdatedAt: Long): Long {
        val id = if (task.id == 0L) nextId++ else task.id
        val prior = rows[id]?.task?.subtasks.orEmpty()
        val subtasks = task.subtasks.map { s ->
            val kept = prior.firstOrNull { it.externalId != null && it.externalId == s.externalId }?.id
            s.copy(id = kept ?: nextId++)
        }
        rows[id] = SyncTask(task.copy(id = id, source = source, subtasks = subtasks), TaskSyncState.CLEAN, remoteUpdatedAt)
        return id
    }

    override suspend fun markPushed(
        taskId: Long,
        externalId: String,
        remoteUpdatedAt: Long,
        subtaskExternalIds: Map<Long, String>,
        pushedUpdatedAt: Long,
    ) {
        val row = rows.getValue(taskId)
        val subtasks = row.task.subtasks.map { s -> subtaskExternalIds[s.id]?.let { s.copy(externalId = it) } ?: s }
        val task = row.task.copy(externalId = externalId, subtasks = subtasks)
        val allPushed = subtasks.all { it.externalId != null }
        val clean = task.updatedAt == pushedUpdatedAt && allPushed
        rows[taskId] = SyncTask(task, if (clean) TaskSyncState.CLEAN else TaskSyncState.DIRTY, remoteUpdatedAt)
    }

    fun simulateEdit(taskId: Long, title: String, updatedAt: Long) {
        val row = rows.getValue(taskId)
        rows[taskId] = SyncTask(row.task.copy(title = title, updatedAt = updatedAt), TaskSyncState.DIRTY, row.remoteUpdatedAt)
    }

    override suspend fun purge(taskIds: List<Long>) {
        taskIds.forEach { rows.remove(it) }
    }

    override suspend fun detach(source: String, deleteTasks: Boolean) {
        error("not used by sync")
    }

    override suspend fun detachList(source: String, listId: String) {
        rows.entries.removeAll { it.value.task.source == source && it.value.task.listId == listId }
    }

    override fun observePendingCount(): Flow<Int> = error("not used by sync")
}
