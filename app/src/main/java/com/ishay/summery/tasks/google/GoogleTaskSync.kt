package com.ishay.summery.tasks.google

import com.ishay.summery.domain.SyncResult
import com.ishay.summery.domain.Subtask
import com.ishay.summery.domain.SyncTask
import com.ishay.summery.domain.Task
import com.ishay.summery.domain.TaskSources
import com.ishay.summery.domain.TaskSyncState
import com.ishay.summery.domain.TaskSyncStore
import java.time.ZoneId

/** One two-way sync of [listId]: push local pending changes, then pull remote ones. Remote deleted items count as absent. */
internal class GoogleTaskSync(
    private val remote: GoogleTasksRemote,
    private val store: TaskSyncStore,
    private val listId: String,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    private var pushed = 0
    private var pulled = 0
    private var removedLocal = 0
    private var removedRemote = 0
    private val deletedRemote = HashSet<String>()

    suspend fun run(): SyncResult {
        pushed = 0
        pulled = 0
        removedLocal = 0
        removedRemote = 0
        deletedRemote.clear()
        val live = remote.tasks(listId).filter { !it.deleted }
        val liveById = live.associateBy { it.id }
        val index = GoogleTaskMapper.childIndex(live)
        val handled = pushPending(liveById, index)
        val tops = live.filter { task -> task.parent.let { it == null || it !in liveById } && task.id !in deletedRemote }
        pullRemote(tops, index, handled)
        return SyncResult(pushed, pulled, removedLocal, removedRemote)
    }

    private suspend fun pushPending(liveById: Map<String, GTask>, index: Map<String, List<GTask>>): Set<Long> {
        val handled = HashSet<Long>()
        val locals = store.all(TaskSources.GOOGLE, listId)
        for (local in locals.filter { it.state == TaskSyncState.DELETED }) {
            val externalId = local.task.externalId
            if (externalId != null) {
                remote.delete(listId, externalId)
                deletedRemote += externalId
                removedRemote++
            }
            store.purge(listOf(local.task.id))
        }
        val dirty = locals.filter { it.state == TaskSyncState.DIRTY }
        for (local in dirty.filter { it.task.externalId == null }) {
            insertTask(local.task)
            handled += local.task.id
        }
        for (local in dirty.filter { it.task.externalId != null }) {
            val remoteTop = local.task.externalId?.let { liveById[it] }
            if (remoteTop == null) insertTask(local.task) else pushExisting(local, remoteTop, index)
            handled += local.task.id
        }
        return handled
    }

    private suspend fun insertTask(task: Task) {
        val created = remote.insert(listId, GoogleTaskMapper.toWrite(task, zone), parent = null, previous = null)
        val createdMs = GoogleTaskMapper.toEpochMs(created.updated)
        store.markPushed(task.id, created.id, createdMs, emptyMap(), task.updatedAt)
        syncChildren(task, created.id, emptyList(), createdMs)
        pushed++
    }

    private suspend fun pushExisting(local: SyncTask, remoteTop: GTask, index: Map<String, List<GTask>>) {
        val task = local.task
        val remoteSubs = GoogleTaskMapper.descendants(remoteTop.id, index)
        val remoteVersion = GoogleTaskMapper.remoteVersion(remoteTop, remoteSubs)
        val remoteChanged = local.remoteUpdatedAt == null || remoteVersion > local.remoteUpdatedAt
        val localUnpushed = task.subtasks.any { it.externalId == null }
        if (remoteChanged && remoteVersion > task.updatedAt && !localUnpushed) {
            storeRemote(remoteTop, remoteSubs, task)
            return
        }
        val patched = try {
            remote.patch(listId, remoteTop.id, GoogleTaskMapper.toWrite(task, zone))
        } catch (e: GoogleTasksException.NotFound) {
            insertTask(task)
            return
        }
        syncChildren(task, remoteTop.id, remoteSubs, GoogleTaskMapper.toEpochMs(patched.updated))
        pushed++
    }

    /** Makes the remote children of [parentId] match [subtasks]; records each local id to remote id in [ids] as it is written. */
    private suspend fun syncSubtasks(subtasks: List<Subtask>, parentId: String, remoteSubs: List<GTask>, ids: MutableMap<Long, String>): Long {
        val remoteById = remoteSubs.associateBy { it.id }
        var latest = 0L
        var previous: String? = null
        for (sub in subtasks) {
            val existing = sub.externalId?.let { remoteById[it] }
            val written = if (existing == null) {
                remote.insert(listId, GoogleTaskMapper.subtaskWrite(sub), parentId, previous)
            } else if (existing.title != sub.title || existing.completed != sub.done) {
                remote.patch(listId, existing.id, GoogleTaskMapper.subtaskWrite(sub))
            } else {
                existing
            }
            ids[sub.id] = written.id
            latest = maxOf(latest, GoogleTaskMapper.toEpochMs(written.updated))
            previous = written.id
        }
        remoteSubs.filter { it.id !in ids.values }.forEach { remote.delete(listId, it.id) }
        return latest
    }

    /** Pushes the subtasks of [task] under [parentId]; links written children even when a later write fails. */
    private suspend fun syncChildren(task: Task, parentId: String, remoteSubs: List<GTask>, parentMs: Long) {
        val ids = LinkedHashMap<Long, String>()
        val latest = try {
            syncSubtasks(task.subtasks, parentId, remoteSubs, ids)
        } catch (e: Exception) {
            store.markPushed(task.id, parentId, parentMs, ids, task.updatedAt)
            throw e
        }
        store.markPushed(task.id, parentId, maxOf(parentMs, latest), ids, task.updatedAt)
    }

    private suspend fun pullRemote(tops: List<GTask>, index: Map<String, List<GTask>>, handled: Set<Long>) {
        val fresh = store.all(TaskSources.GOOGLE, listId)
        val byExternalId = fresh.mapNotNull { s -> s.task.externalId?.let { it to s } }.toMap()
        for (top in tops) {
            val subtasks = GoogleTaskMapper.descendants(top.id, index)
            val local = byExternalId[top.id]
            if (local == null) {
                storeRemote(top, subtasks, null)
            } else if (local.state == TaskSyncState.CLEAN && local.task.id !in handled &&
                GoogleTaskMapper.remoteVersion(top, subtasks) != local.remoteUpdatedAt
            ) {
                storeRemote(top, subtasks, local.task)
            }
        }
        val topIds = tops.mapTo(HashSet()) { it.id }
        val stale = fresh
            .filter { it.state == TaskSyncState.CLEAN && it.task.id !in handled }
            .filter { s -> s.task.externalId?.let { it !in topIds } == true }
            .map { it.task.id }
        if (stale.isNotEmpty()) {
            store.purge(stale)
            removedLocal += stale.size
        }
    }

    private suspend fun storeRemote(top: GTask, subtasks: List<GTask>, existing: Task?) {
        val local = GoogleTaskMapper.toLocal(top, subtasks, listId, existing, zone, clock())
        store.saveFromRemote(TaskSources.GOOGLE, local, GoogleTaskMapper.remoteVersion(top, subtasks))
        pulled++
    }
}
