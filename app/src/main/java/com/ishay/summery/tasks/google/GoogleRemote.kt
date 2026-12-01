package com.ishay.summery.tasks.google

import android.content.Intent
import com.ishay.summery.domain.ConnectStep

/**
 * CONTRACT between the Google API layer (GoogleAuthImpl, GoogleTasksRemoteImpl) and the sync engine (GoogleTaskSource).
 * Owned by the manager; workers must not edit it. Wire format reference: https://developers.google.com/tasks/reference/rest
 */

/** Google Tasks quirks the engine must respect: `due` keeps only the DATE (time is dropped by the server); subtasks are tasks with `parent`. */
internal data class GTaskList(val id: String, val title: String)

internal data class GTask(
    val id: String,
    val title: String,
    val notes: String?,
    /** "needsAction" or "completed". */
    val completed: Boolean,
    /** RFC 3339 as returned (e.g. 2026-12-03T00:00:00.000Z); only the date part is meaningful. */
    val due: String?,
    /** RFC 3339 completion time, when completed. */
    val completedAt: String?,
    /** Parent task id for subtasks, null for top-level. */
    val parent: String?,
    /** Lexicographically sortable ordering key among siblings. */
    val position: String,
    /** RFC 3339 last modification time. */
    val updated: String,
    val deleted: Boolean,
    val hidden: Boolean,
)

/** Fields the engine writes. [dueDate] is "yyyy-MM-dd" (sent as T00:00:00.000Z) or null to clear. */
internal data class GTaskWrite(
    val title: String,
    val notes: String?,
    val completed: Boolean,
    val dueDate: String?,
)

internal interface GoogleTasksRemote {
    /** All of the user's task lists. */
    suspend fun lists(): List<GTaskList>

    /** Every task of the list incl. completed, hidden and deleted ones (showCompleted/showHidden/showDeleted=true), all pages. */
    suspend fun tasks(listId: String): List<GTask>

    /** Creates a task; [parent] makes it a subtask, [previous] places it after that sibling (null = first). */
    suspend fun insert(listId: String, task: GTaskWrite, parent: String?, previous: String?): GTask

    /** Partial update (PATCH) of title/notes/status/due; clearing due and notes must really clear them. */
    suspend fun patch(listId: String, taskId: String, task: GTaskWrite): GTask

    /** Deletes the task (and its subtasks server-side). A task that is already gone is not an error. */
    suspend fun delete(listId: String, taskId: String)
}

internal interface GoogleAuth {
    /** Starts authorization for the Tasks scope; [ConnectStep.Connected] when consent already exists. */
    suspend fun connect(): ConnectStep

    /** Finishes the flow with the Intent returned by the consent screen. */
    suspend fun completeConnect(result: Intent?): ConnectStep

    /** Fresh short-lived access token. Throws [GoogleTasksException.Auth] when consent is missing/expired (user must reconnect). */
    suspend fun accessToken(): String

    /** Forgets cached authorization state. */
    suspend fun clear()
}

/** Failures of the Google layer. [message] is user-readable and localized (resource strings), never contains tokens. */
internal sealed class GoogleTasksException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class Auth(message: String, cause: Throwable? = null) : GoogleTasksException(message, cause)
    class Network(message: String, cause: Throwable? = null) : GoogleTasksException(message, cause)
    class RateLimit(message: String) : GoogleTasksException(message)
    class NotFound(message: String) : GoogleTasksException(message)
    class Server(message: String, val code: Int) : GoogleTasksException(message)
}
