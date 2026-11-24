package com.ishay.summery.recording

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.ishay.summery.NotificationChannels
import com.ishay.summery.R

internal enum class PauseReason { USER, FOCUS_TRANSIENT, FOCUS_LOST }

internal object RecordingNotifications {
    const val ID = 4101

    /** Idempotent: an existing channel with the same id (created by the Application class) is left untouched. */
    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            NotificationChannels.RECORDING,
            context.getString(R.string.rec_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        )
        manager.createNotificationChannel(channel)
    }

    fun build(context: Context, elapsedMs: Long, paused: Boolean, reason: PauseReason?): Notification {
        val time = formatElapsed(elapsedMs)
        val text = when {
            !paused -> context.getString(R.string.rec_notif_text_recording, time)
            reason == PauseReason.FOCUS_TRANSIENT || reason == PauseReason.FOCUS_LOST ->
                context.getString(R.string.rec_notif_text_paused_focus, time)
            else -> context.getString(R.string.rec_notif_text_paused, time)
        }
        val builder = NotificationCompat.Builder(context, NotificationChannels.RECORDING)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setSmallIcon(if (paused) android.R.drawable.ic_media_pause else android.R.drawable.ic_btn_speak_now)
            .setContentTitle(context.getString(R.string.rec_notif_title))
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)

        context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { launch ->
            builder.setContentIntent(
                PendingIntent.getActivity(context, 0, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
            )
        }
        if (paused) {
            builder.addAction(0, context.getString(R.string.rec_action_resume), servicePendingIntent(context, RecordingService.ACTION_RESUME, 2))
        } else {
            builder.addAction(0, context.getString(R.string.rec_action_pause), servicePendingIntent(context, RecordingService.ACTION_PAUSE, 1))
        }
        builder.addAction(0, context.getString(R.string.rec_action_stop), servicePendingIntent(context, RecordingService.ACTION_STOP, 3))
        return builder.build()
    }

    fun buildFinishing(context: Context): Notification =
        NotificationCompat.Builder(context, NotificationChannels.RECORDING)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(context.getString(R.string.rec_notif_title))
            .setContentText(context.getString(R.string.rec_notif_finishing))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setProgress(0, 0, true)
            .build()

    private fun servicePendingIntent(context: Context, action: String, requestCode: Int): PendingIntent =
        PendingIntent.getService(
            context,
            requestCode,
            Intent(context, RecordingService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    fun formatElapsed(ms: Long): String {
        val total = ms / 1000
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }
}
