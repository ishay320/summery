package com.ishay.summery.pipeline

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.ishay.summery.NotificationChannels
import com.ishay.summery.R
import com.ishay.summery.domain.GroupRepository
import com.ishay.summery.domain.RecordingRepository
import com.ishay.summery.domain.StageStatus
import com.ishay.summery.domain.Summarizer
import com.ishay.summery.domain.Transcriber
import com.ishay.summery.domain.WorkKeys
import com.ishay.summery.transcribe.TranscribeException
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException

/**
 * Summary of a group: transcribes the parts lacking a DONE transcript, refreshes the group's stored transcript, then summarizes
 * the group. Input: [WorkKeys.RECORDING_ID] = group id. Failure output key "error".
 * A transcription or refresh failure is stored as the group's summary FAILED; a summary failure is stored by the Summarizer.
 */
@HiltWorker
class MergeWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val groups: GroupRepository,
    private val transcriber: Transcriber,
    private val summarizer: Summarizer,
    private val recordings: RecordingRepository,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val groupId = inputData.getLong(WorkKeys.RECORDING_ID, -1L)
        if (groupId < 0) return Result.failure(workDataOf(KEY_ERROR to "Missing group id"))

        try {
            val pending = groups.parts(groupId).filter { it.transcriptStatus != StageStatus.DONE }
            pending.forEachIndexed { i, part ->
                enterForeground(groupId, percent = i * 100 / pending.size)
                if (recordings.get(part.id)?.transcriptStatus == StageStatus.DONE) return@forEachIndexed
                transcriber.transcribe(part.id)
            }
            groups.refresh(groupId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val message = if (e is TranscribeException) applicationContext.getString(e.messageRes) else e.message ?: e.javaClass.simpleName
            recordings.setSummaryStatus(groupId, StageStatus.FAILED, message)
            return Result.failure(workDataOf(KEY_ERROR to message))
        }

        try {
            summarizer.summarize(groupId, null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Result.failure(workDataOf(KEY_ERROR to (e.message ?: e.javaClass.simpleName)))
        }
        return Result.success(workDataOf(WorkKeys.RECORDING_ID to groupId))
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo(title = "", percent = 0)

    private suspend fun enterForeground(groupId: Long, percent: Int) {
        val title = recordings.get(groupId)?.title.orEmpty()
        try {
            setForeground(foregroundInfo(title, percent))
        } catch (e: IllegalStateException) {
            // Android 12+ forbids starting a dataSync FGS from the background; the job still runs and resumes if killed.
            Log.w(TAG, "Foreground start not allowed", e)
        } catch (e: SecurityException) {
            Log.w(TAG, "Foreground start denied", e)
        }
    }

    private fun foregroundInfo(title: String, percent: Int): ForegroundInfo {
        ensureChannel()
        val ctx = applicationContext
        val cancel = WorkManager.getInstance(ctx).createCancelPendingIntent(id)
        val notification = NotificationCompat.Builder(ctx, NotificationChannels.TRANSCRIBE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(ctx.getString(R.string.tr_notif_title, title, percent))
            .setProgress(100, percent, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, ctx.getString(R.string.tr_notif_cancel), cancel)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    private fun ensureChannel() {
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(NotificationChannels.TRANSCRIBE) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    NotificationChannels.TRANSCRIBE,
                    applicationContext.getString(R.string.tr_channel_name),
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
        }
    }

    private companion object {
        const val TAG = "MergeWorker"
        const val KEY_ERROR = "error"
        const val NOTIFICATION_ID = 4202
    }
}
