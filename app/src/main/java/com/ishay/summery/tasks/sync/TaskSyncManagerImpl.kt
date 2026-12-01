package com.ishay.summery.tasks.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import com.ishay.summery.domain.TaskSource
import com.ishay.summery.domain.TaskSourceState
import com.ishay.summery.domain.TaskSyncManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

@Singleton
class TaskSyncManagerImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    sourceSet: Set<@JvmSuppressWildcards TaskSource>,
) : TaskSyncManager {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    override val sources: List<TaskSource> = sourceSet.sortedBy { it.id }
    private val byId = sources.associateBy { it.id }

    override val states: StateFlow<Map<String, TaskSourceState>> =
        if (sources.isEmpty()) {
            MutableStateFlow<Map<String, TaskSourceState>>(emptyMap())
        } else {
            combine(sources.map { source -> source.state.map { source.id to it } }) { it.toMap() }
                .stateIn(scope, SharingStarted.Eagerly, emptyMap())
        }

    override fun source(id: String): TaskSource? = byId[id]

    override fun syncNow() {
        val request = OneTimeWorkRequest.Builder(TaskSyncWorker::class.java)
            .setConstraints(TaskSyncWorker.networkConstraints())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork(TaskSyncWorker.UNIQUE_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }
}
