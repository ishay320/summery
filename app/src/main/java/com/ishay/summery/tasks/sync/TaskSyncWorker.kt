package com.ishay.summery.tasks.sync

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.NetworkType
import androidx.work.WorkerParameters
import com.ishay.summery.domain.TaskSyncManager
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException

/** Syncs every connected task source. Retries only when every connected source failed (up to [MAX_ATTEMPTS] runs). */
@HiltWorker
class TaskSyncWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val manager: TaskSyncManager,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val connected = manager.sources.filter { it.state.value.connected }
        if (connected.isEmpty()) return Result.success()
        var failed = 0
        for (source in connected) {
            try {
                source.sync()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed++
                Log.w(TAG, "Sync of ${source.id} failed", e)
            }
        }
        return if (failed == connected.size && runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.success()
    }

    companion object {
        const val UNIQUE_NAME = "task-sync"
        const val PERIODIC_NAME = "task-sync-periodic"
        private const val TAG = "TaskSyncWorker"
        private const val MAX_ATTEMPTS = 3

        fun networkConstraints(): Constraints =
            Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
    }
}
