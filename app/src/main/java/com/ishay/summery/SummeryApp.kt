package com.ishay.summery

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import androidx.core.content.getSystemService
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.ishay.summery.tasks.sync.TaskSyncBootstrap
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

object NotificationChannels {
    const val RECORDING = "recording"
    const val TRANSCRIBE = "transcribe"
    const val PIPELINE = "pipeline"
}

@HiltAndroidApp
class SummeryApp : Application(), Configuration.Provider {

    @Inject lateinit var workerFactory: HiltWorkerFactory
    @Inject lateinit var taskSyncBootstrap: TaskSyncBootstrap

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
        taskSyncBootstrap.start()
    }

    private fun createNotificationChannels() {
        val manager = getSystemService<NotificationManager>() ?: return
        manager.createNotificationChannels(
            listOf(
                NotificationChannel(
                    NotificationChannels.RECORDING,
                    getString(R.string.channel_recording),
                    NotificationManager.IMPORTANCE_LOW,
                ).apply { lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC },
                NotificationChannel(
                    NotificationChannels.TRANSCRIBE,
                    getString(R.string.channel_transcribe),
                    NotificationManager.IMPORTANCE_LOW,
                ).apply { lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC },
                NotificationChannel(
                    NotificationChannels.PIPELINE,
                    getString(R.string.channel_pipeline),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply { lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC },
            ),
        )
    }
}
