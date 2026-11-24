package com.ishay.summery.transcribe

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.SystemClock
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
import com.ishay.summery.domain.RecordingRepository
import com.ishay.summery.domain.StageStatus
import com.ishay.summery.domain.Transcriber
import com.ishay.summery.domain.WorkKeys
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Thin foreground wrapper: all logic lives in [Transcriber]. Input: [WorkKeys.RECORDING_ID]. Failure output key "error". */
@HiltWorker
class TranscribeWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val transcriber: Transcriber,
    private val recordings: RecordingRepository,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val recordingId = inputData.getLong(WorkKeys.RECORDING_ID, -1L)
        if (recordingId < 0) return Result.failure(workDataOf(KEY_ERROR to "Missing recording id"))

        val title = recordings.get(recordingId)?.title.orEmpty()
        enterForeground(recordingId, title, 0)

        return coroutineScope {
            val notifier = launch {
                var lastUpdate = SystemClock.elapsedRealtime()
                recordings.observe(recordingId).collect { rec ->
                    if (rec == null || rec.transcriptStatus != StageStatus.RUNNING) return@collect
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastUpdate >= NOTIFICATION_INTERVAL_MS) {
                        lastUpdate = now
                        enterForeground(recordingId, rec.title, (rec.transcriptProgress * 100).toInt().coerceIn(0, 100))
                    }
                }
            }
            try {
                transcriber.transcribe(recordingId)
                Result.success()
            } catch (e: CancellationException) {
                withContext(NonCancellable) { releaseQueuedIfUserCancelled(recordingId) }
                Result.retry()
            } catch (e: Exception) {
                val message = if (e is TranscribeException) applicationContext.getString(e.messageRes) else e.message ?: e.javaClass.simpleName
                Result.failure(workDataOf(KEY_ERROR to message))
            } finally {
                notifier.cancel()
            }
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val recordingId = inputData.getLong(WorkKeys.RECORDING_ID, -1L)
        val title = recordings.get(recordingId)?.title.orEmpty()
        return foregroundInfo(recordingId, title, 0)
    }

    /** The Transcriber leaves QUEUED on cancel (so a stop-reason retry resumes); a user "Cancel" would otherwise stay QUEUED forever. */
    private suspend fun releaseQueuedIfUserCancelled(recordingId: Long) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || stopReason != WorkInfo.STOP_REASON_CANCELLED_BY_APP) return
        val current = recordings.get(recordingId) ?: return
        if (current.transcriptStatus == StageStatus.QUEUED) recordings.setTranscriptStatus(recordingId, StageStatus.NONE, 0f, null)
    }

    private suspend fun enterForeground(recordingId: Long, title: String, percent: Int) {
        try {
            setForeground(foregroundInfo(recordingId, title, percent))
        } catch (e: IllegalStateException) {
            // Android 12+ forbids starting a dataSync FGS from the background; the job still runs and resumes if killed.
            Log.w(TAG, "Foreground start not allowed", e)
        } catch (e: SecurityException) {
            Log.w(TAG, "Foreground start denied", e)
        }
    }

    private fun foregroundInfo(recordingId: Long, title: String, percent: Int): ForegroundInfo {
        ensureChannel()
        val notification = buildNotification(recordingId, title, percent)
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

    private fun buildNotification(recordingId: Long, title: String, percent: Int): Notification {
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
            .setContentTitle(ctx.getString(R.string.tr_notif_title, title, percent))
            .setProgress(100, percent, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(open)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, ctx.getString(R.string.tr_notif_cancel), cancel)
            .build()
    }

    private companion object {
        const val TAG = "TranscribeWorker"
        const val KEY_ERROR = "error"
        const val NOTIFICATION_ID = 4201
        const val NOTIFICATION_INTERVAL_MS = 2000L
    }
}
