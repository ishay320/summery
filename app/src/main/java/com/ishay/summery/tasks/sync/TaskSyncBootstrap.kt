package com.ishay.summery.tasks.sync

import android.content.Context
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import com.ishay.summery.domain.TaskSyncManager
import com.ishay.summery.domain.TaskSyncStore
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.launch

/** Call [start] once at app start: periodic sync while any source is connected, and sync soon after local changes. */
@Singleton
class TaskSyncBootstrap @Inject constructor(
    @ApplicationContext private val context: Context,
    private val manager: TaskSyncManager,
    private val store: TaskSyncStore,
) {
    private val started = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun start() {
        if (!started.compareAndSet(false, true)) return
        val workManager = WorkManager.getInstance(context)
        scope.launch {
            // The first value can be the not-yet-loaded default (connected=false); cancelling then would restart the period on every launch.
            var first = true
            manager.states
                .map { states -> states.values.any { it.connected } }
                .distinctUntilChanged()
                .collect { connected ->
                    if (connected) {
                        workManager.enqueueUniquePeriodicWork(
                            TaskSyncWorker.PERIODIC_NAME,
                            ExistingPeriodicWorkPolicy.KEEP,
                            PeriodicWorkRequest.Builder(TaskSyncWorker::class.java, PERIODIC_HOURS, TimeUnit.HOURS)
                                .setConstraints(TaskSyncWorker.networkConstraints())
                                .build(),
                        )
                    } else if (!first) {
                        workManager.cancelUniqueWork(TaskSyncWorker.PERIODIC_NAME)
                    }
                    first = false
                }
        }
        scope.launch {
            store.observePendingCount()
                .runningFold(0 to false) { (previous, _), count -> count to (count > previous) }
                .filter { (_, grew) -> grew }
                .debounce(SYNC_DEBOUNCE_MS)
                .collect {
                    if (manager.sources.any { it.state.value.connected }) manager.syncNow()
                }
        }
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                if (manager.sources.any { it.state.value.connected }) manager.syncNow()
            }
        })
    }

    private companion object {
        const val PERIODIC_HOURS = 6L
        const val SYNC_DEBOUNCE_MS = 5_000L
    }
}
