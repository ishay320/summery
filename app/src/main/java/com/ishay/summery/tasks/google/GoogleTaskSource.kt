package com.ishay.summery.tasks.google

import android.content.Context
import android.content.Intent
import com.ishay.summery.R
import com.ishay.summery.domain.ConnectStep
import com.ishay.summery.domain.RemoteTaskList
import com.ishay.summery.domain.SettingsRepository
import com.ishay.summery.domain.SyncResult
import com.ishay.summery.domain.TaskSource
import com.ishay.summery.domain.TaskSourceConfig
import com.ishay.summery.domain.TaskSourceState
import com.ishay.summery.domain.TaskSyncStore
import com.ishay.summery.domain.TaskSources
import com.ishay.summery.domain.isReady
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Singleton
internal class GoogleTaskSource @Inject constructor(
    @ApplicationContext private val context: Context,
    private val auth: GoogleAuth,
    private val remote: GoogleTasksRemote,
    private val store: TaskSyncStore,
    private val settingsRepository: SettingsRepository,
) : TaskSource {
    override val id: String = TaskSources.GOOGLE
    override val label: String = "Google Tasks"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val syncing = MutableStateFlow(false)
    private val mutex = Mutex()

    override val state: StateFlow<TaskSourceState> =
        combine(settingsRepository.settings, syncing) { app, isSyncing ->
            val config = app.tasks.sources[id]
            TaskSourceState(
                connected = config?.connected == true,
                syncing = isSyncing,
                lastSyncAt = config?.lastSyncAt,
                error = config?.lastError,
                listTitles = config?.lists?.map { it.title }.orEmpty(),
            )
        }.stateIn(scope, SharingStarted.Eagerly, TaskSourceState())

    override suspend fun connect(): ConnectStep = auth.connect()

    override suspend fun completeConnect(result: Intent?): ConnectStep = auth.completeConnect(result)

    override suspend fun lists(): List<RemoteTaskList> = remote.lists().map { RemoteTaskList(it.id, it.title) }

    override suspend fun setLists(lists: List<RemoteTaskList>, defaultListId: String) = mutex.withLock {
        if (lists.isEmpty()) throw IllegalArgumentException(context.getString(R.string.gsync_err_no_lists))
        if (lists.none { it.id == defaultListId }) {
            throw IllegalArgumentException(context.getString(R.string.gsync_err_default_not_listed))
        }
        val old = currentConfig()
        val kept = lists.mapTo(HashSet()) { it.id }
        old?.lists?.filter { it.id !in kept }?.forEach { store.detachList(id, it.id) }
        writeConfig((old ?: TaskSourceConfig()).copy(connected = true, lists = lists, defaultListId = defaultListId))
    }

    override suspend fun disconnect(removeTasks: Boolean) = mutex.withLock {
        store.detach(id, removeTasks)
        try {
            auth.clear()
        } finally {
            settingsRepository.update { app ->
                val tasks = app.tasks
                app.copy(
                    tasks = tasks.copy(
                        defaultSource = if (tasks.defaultSource == id) TaskSources.LOCAL else tasks.defaultSource,
                        sources = tasks.sources - id,
                    ),
                )
            }
        }
    }

    override suspend fun sync(): SyncResult = mutex.withLock {
        val config = currentConfig()?.takeIf { it.isReady() } ?: return@withLock SyncResult(0, 0, 0, 0)
        syncing.value = true
        try {
            var total = SyncResult(0, 0, 0, 0)
            var firstError: Exception? = null
            for (list in config.lists) {
                try {
                    total = total + GoogleTaskSync(remote, store, list.id).run()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (firstError == null) firstError = e
                }
            }
            val error = firstError
            if (error != null) {
                recordError(errorMessage(error))
                throw error
            }
            currentConfig()?.let { writeConfig(it.copy(lastSyncAt = System.currentTimeMillis(), lastError = null)) }
            total
        } finally {
            syncing.value = false
        }
    }

    private suspend fun currentConfig(): TaskSourceConfig? = settingsRepository.current().tasks.sources[id]

    private suspend fun recordError(message: String) {
        currentConfig()?.let { writeConfig(it.copy(lastError = message)) }
    }

    private suspend fun writeConfig(config: TaskSourceConfig) {
        settingsRepository.update { app ->
            app.copy(tasks = app.tasks.copy(sources = app.tasks.sources + (id to config)))
        }
    }

    private fun errorMessage(e: Exception): String =
        (e as? GoogleTasksException)?.message ?: context.getString(R.string.gsync_err_sync_failed)

    private operator fun SyncResult.plus(other: SyncResult) = SyncResult(
        pushed + other.pushed,
        pulled + other.pulled,
        removedLocal + other.removedLocal,
        removedRemote + other.removedRemote,
    )
}
