package com.ishay.summery.diarize

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.ishay.summery.NotificationChannels
import com.ishay.summery.R
import com.ishay.summery.domain.Diarizer
import com.ishay.summery.domain.RecordingRepository
import com.ishay.summery.domain.StageStatus
import com.ishay.summery.domain.WorkKeys
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Thin foreground wrapper around [Diarizer]. Input: [WorkKeys.RECORDING_ID]. Output: the same key (for a chained worker);
 * failure output key "error". The Diarizer already stored FAILED + message.
 */
@HiltWorker
class DiarizeWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val diarizer: Diarizer,
    private val recordings: RecordingRepository,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val recordingId = inputData.getLong(WorkKeys.RECORDING_ID, -1L)
        if (recordingId < 0) return Result.failure(workDataOf(KEY_ERROR to "Missing recording id"))

        val title = recordings.get(recordingId)?.title.orEmpty()
        enterForeground(recordingId, title)
        return try {
            diarizer.diarize(recordingId)
            Result.success(workDataOf(WorkKeys.RECORDING_ID to recordingId))
        } catch (e: CancellationException) {
            withContext(NonCancellable) { releaseQueuedIfUserCancelled(recordingId) }
            Result.retry()
        } catch (e: Exception) {
            // Speaker identification is optional: the failure is already stored in Recording.speakersStatus/error, and
            // returning failure would cancel the rest of the chain (the summary). Report success so the chain continues.
            Log.w("DiarizeWorker", "speaker identification failed: " + (e.message ?: e.javaClass.simpleName))
            Result.success(workDataOf(WorkKeys.RECORDING_ID to recordingId, KEY_ERROR to (if (e is DiarizeException) e.localized(applicationContext) else e.message ?: e.javaClass.simpleName)))
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val recordingId = inputData.getLong(WorkKeys.RECORDING_ID, -1L)
        return foregroundInfo(recordingId, recordings.get(recordingId)?.title.orEmpty())
    }

    /** The Diarizer leaves QUEUED on cancel (so a stop-reason retry restarts); a user "Cancel" would otherwise stay QUEUED forever. */
    private suspend fun releaseQueuedIfUserCancelled(recordingId: Long) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || stopReason != WorkInfo.STOP_REASON_CANCELLED_BY_APP) return
        val current = recordings.get(recordingId) ?: return
        if (current.speakersStatus == StageStatus.QUEUED) recordings.setSpeakersStatus(recordingId, StageStatus.NONE, null)
    }

    private suspend fun enterForeground(recordingId: Long, title: String) {
        try {
            setForeground(foregroundInfo(recordingId, title))
        } catch (e: IllegalStateException) {
            // Android 12+ forbids starting a dataSync FGS from the background; the job still runs.
            Log.w(TAG, "Foreground start not allowed", e)
        } catch (e: SecurityException) {
            Log.w(TAG, "Foreground start denied", e)
        }
    }

    private fun foregroundInfo(recordingId: Long, title: String): ForegroundInfo {
        val notification = buildNotification(recordingId, title)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(recordingId: Long, title: String): Notification {
        val ctx = applicationContext
        val cancel = WorkManager.getInstance(ctx).createCancelPendingIntent(id)
        val open = PendingIntent.getActivity(
            ctx,
            recordingId.toInt(),
            Intent(Intent.ACTION_VIEW, Uri.parse("summery://recording/$recordingId")).setPackage(ctx.packageName),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(ctx, NotificationChannels.TRANSCRIBE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(ctx.getString(R.string.dia_notif_title, title))
            .setProgress(0, 0, true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(open)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, ctx.getString(R.string.dia_notif_cancel), cancel)
            .build()
    }

    private companion object {
        const val TAG = "DiarizeWorker"
        const val KEY_ERROR = "error"
        const val NOTIFICATION_ID = 4202
    }
}
