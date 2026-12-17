package com.ishay.summery.recording

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import com.ishay.summery.domain.AppSettings
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class WatchedFolderScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val state: WatchedFolderState,
) {
    /** Enqueues/cancels the periodic scan. A newly chosen folder only imports files that appear after the choice. */
    fun apply(settings: AppSettings) {
        val manager = WorkManager.getInstance(context)
        val folders = settings.watchedFolderUris
        if (folders.isEmpty()) {
            manager.cancelUniqueWork(UNIQUE_NAME)
            state.clear()
            return
        }
        state.retain(folders, System.currentTimeMillis())
        manager.enqueueUniquePeriodicWork(
            UNIQUE_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequest.Builder(WatchedFolderWorker::class.java, 15, TimeUnit.MINUTES).build(),
        )
    }

    companion object {
        const val UNIQUE_NAME = "watched-folder"
    }
}
