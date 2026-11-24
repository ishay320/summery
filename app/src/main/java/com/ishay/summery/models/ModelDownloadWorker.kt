package com.ishay.summery.models

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.StatFs
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.ishay.summery.NotificationChannels
import com.ishay.summery.R
import com.ishay.summery.domain.DownloadState
import com.ishay.summery.domain.DownloadStatus
import com.ishay.summery.domain.ModelKind
import com.ishay.summery.domain.ModelSpec
import com.ishay.summery.domain.SettingsRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import javax.inject.Named

@HiltWorker
class ModelDownloadWorker @AssistedInject constructor(
    @Assisted private val appContext: Context,
    @Assisted params: WorkerParameters,
    private val store: ModelStore,
    private val states: DownloadStateStore,
    private val settings: SettingsRepository,
    @Named("download") private val client: OkHttpClient,
) : CoroutineWorker(appContext, params) {

    private class Fatal(message: String) : Exception(message)

    private var lastStateNs = 0L
    private var lastNotifyNs = 0L

    override suspend fun doWork(): Result {
        val id = inputData.getString(KEY_MODEL_ID) ?: return Result.failure()
        val spec = store.find(id) ?: return Result.failure()
        try {
            setForeground(foregroundInfo(spec, 0, spec.sizeBytes))
        } catch (_: IllegalStateException) {
            // Foreground start not allowed right now; continue as a regular worker.
        }
        return try {
            withContext(Dispatchers.IO) { download(spec) }
            Result.success()
        } catch (e: CancellationException) {
            states.clear(id)
            throw e
        } catch (e: Fatal) {
            fail(id, e.message)
        } catch (e: IOException) {
            if (runAttemptCount + 1 >= MAX_ATTEMPTS) {
                fail(id, e.message ?: appContext.getString(R.string.model_err_network))
            } else {
                val part = store.partFile(id).length()
                states.set(DownloadState(id, DownloadStatus.QUEUED, part, spec.sizeBytes, e.message))
                Result.retry()
            }
        }
    }

    private fun fail(id: String, message: String?): Result {
        states.set(DownloadState(id, DownloadStatus.FAILED, error = message ?: appContext.getString(R.string.model_err_unknown)))
        return Result.failure(workDataOf(KEY_ERROR to message))
    }

    private suspend fun download(spec: ModelSpec) {
        val id = spec.id
        val part = store.partFile(id)
        var start = part.length()
        if (spec.sizeBytes > 0 && start > spec.sizeBytes) {
            part.delete()
            start = 0
        }
        if (spec.sizeBytes <= 0 || start < spec.sizeBytes) {
            val free = StatFs(store.dir.path).availableBytes
            val needed = (if (spec.sizeBytes > 0) spec.sizeBytes - start else 0L) + FREE_MARGIN
            if (free < needed) throw Fatal(appContext.getString(R.string.model_err_space, needed / 1_048_576))
            transfer(spec, part, start)
        }
        verifyAndFinish(spec, part)
    }

    @OptIn(kotlinx.coroutines.InternalCoroutinesApi::class)
    private suspend fun transfer(spec: ModelSpec, part: File, startIn: Long) {
        val id = spec.id
        var start = startIn
        val builder = Request.Builder().url(spec.url)
        if (start > 0) builder.header("Range", "bytes=$start-")
        val call = client.newCall(builder.build())
        val reg = currentCoroutineContext().job.invokeOnCompletion(onCancelling = true) { call.cancel() }
        try {
            call.execute().use { resp ->
                when {
                    resp.code == 416 -> {
                        part.delete()
                        throw IOException("Range not satisfiable, restarting")
                    }
                    resp.code in 400..499 -> throw Fatal(appContext.getString(R.string.model_err_http, resp.code))
                    !resp.isSuccessful -> throw IOException("HTTP ${resp.code}")
                }
                val body = resp.body ?: throw IOException("Empty body")
                val append: Boolean
                if (resp.code == 206) {
                    val range = resp.header("Content-Range").orEmpty()
                    if (!range.startsWith("bytes $start-")) {
                        part.delete()
                        throw IOException("Unexpected Content-Range: $range")
                    }
                    append = true
                } else {
                    start = 0
                    append = false
                }
                val total = if (spec.sizeBytes > 0) spec.sizeBytes
                else if (body.contentLength() > 0) start + body.contentLength() else 0L
                var done = start
                RandomAccessFile(part, "rw").use { out ->
                    if (append) out.seek(start) else out.setLength(0)
                    val buf = ByteArray(BUFFER)
                    val input = body.byteStream()
                    publish(spec, done, total, force = true)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        publish(spec, done, total, force = false)
                    }
                }
                if (total > 0 && done != total) throw IOException("Incomplete download: $done of $total bytes")
                states.set(DownloadState(id, DownloadStatus.DOWNLOADING, done, total))
            }
        } finally {
            reg.dispose()
        }
    }

    private suspend fun publish(spec: ModelSpec, done: Long, total: Long, force: Boolean) {
        val now = System.nanoTime()
        if (force || now - lastStateNs >= 250_000_000L) {
            lastStateNs = now
            states.set(DownloadState(spec.id, DownloadStatus.DOWNLOADING, done, total))
            setProgress(workDataOf(KEY_DONE to done, KEY_TOTAL to total))
        }
        if (now - lastNotifyNs >= 1_000_000_000L) {
            lastNotifyNs = now
            runCatching { setForeground(foregroundInfo(spec, done, total)) }
        }
    }

    private suspend fun verifyAndFinish(spec: ModelSpec, part: File) {
        val id = spec.id
        val size = part.length()
        states.set(DownloadState(id, DownloadStatus.VERIFYING, size, size))
        val expected = spec.sha256
        if (expected != null) {
            val md = MessageDigest.getInstance("SHA-256")
            part.inputStream().use { input ->
                val buf = ByteArray(BUFFER)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            }
            val actual = md.digest().joinToString("") { "%02x".format(it) }
            if (!actual.equals(expected, ignoreCase = true)) {
                part.delete()
                throw Fatal(appContext.getString(R.string.model_err_hash))
            }
        }
        val target = store.finalFile(id)
        if (!part.renameTo(target)) throw IOException("Could not move model into place")
        store.refresh()
        states.set(DownloadState(id, DownloadStatus.DONE, size, size))
        settings.update { s ->
            when (spec.kind) {
                ModelKind.WHISPER -> if (s.activeModelId == null) s.copy(activeModelId = id) else s
                ModelKind.SPEAKER_SEGMENTATION ->
                    if (s.diarization.segmentationModelId == null) s.copy(diarization = s.diarization.copy(segmentationModelId = id)) else s
                ModelKind.SPEAKER_EMBEDDING ->
                    if (s.diarization.embeddingModelId == null) s.copy(diarization = s.diarization.copy(embeddingModelId = id)) else s
            }
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val id = inputData.getString(KEY_MODEL_ID)
        return foregroundInfo(id?.let { store.find(it) }, 0, 0)
    }

    private fun foregroundInfo(spec: ModelSpec?, done: Long, total: Long): ForegroundInfo {
        val n = NotificationCompat.Builder(appContext, NotificationChannels.PIPELINE)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(appContext.getString(R.string.model_notif_downloading))
            .setContentText(spec?.label)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(if (total > 0) 1000 else 0, if (total > 0) (done * 1000 / total).toInt() else 0, total <= 0)
            .build()
        return ForegroundInfo(NOTIFICATION_BASE + (spec?.id.hashCode() and 0xFFF), n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    companion object {
        const val KEY_MODEL_ID = "model_id"
        const val KEY_DONE = "done"
        const val KEY_TOTAL = "total"
        const val KEY_ERROR = "error"
        private const val MAX_ATTEMPTS = 5
        private const val BUFFER = 256 * 1024
        private const val FREE_MARGIN = 100L * 1024 * 1024
        private const val NOTIFICATION_BASE = 7000

        fun workName(modelId: String) = "model-download-$modelId"
    }
}
