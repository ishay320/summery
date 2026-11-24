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
                val part = store.downloadedBytes(spec)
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
        val parts = store.parts(spec)
        val knownTotal = parts.all { it.sizeBytes > 0 }
        val totalAll = if (knownTotal) parts.sumOf { it.sizeBytes } else 0L
        var remaining = 0L
        for (p in parts) {
            if (p.target.isFile && (p.sha256 == null || p.target.length() == p.sizeBytes)) continue
            if (p.sizeBytes > 0 && p.part.length() > p.sizeBytes) p.part.delete()
            remaining += if (p.sizeBytes > 0) p.sizeBytes - p.part.length() else 0L
        }
        val needed = remaining + FREE_MARGIN
        if (StatFs(store.dir.path).availableBytes < needed) {
            throw Fatal(appContext.getString(R.string.model_err_space, needed / 1_048_576))
        }
        var base = 0L
        for (p in parts) {
            if (p.target.isFile && (p.sha256 == null || p.target.length() == p.sizeBytes)) {
                base += p.target.length()
                continue
            }
            p.target.parentFile?.mkdirs()
            val start = if (p.part.exists()) p.part.length() else 0L
            if (p.sizeBytes <= 0 || start < p.sizeBytes) transfer(spec, p, start, base, totalAll)
            verifyAndRename(spec, p, base, totalAll)
            base += p.target.length()
        }
        finish(spec, base)
    }

    @OptIn(kotlinx.coroutines.InternalCoroutinesApi::class)
    private suspend fun transfer(spec: ModelSpec, p: ModelStore.Part, startIn: Long, base: Long, totalAll: Long) {
        val part = p.part
        var start = startIn
        val builder = Request.Builder().url(p.url)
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
                val fileTotal = if (p.sizeBytes > 0) p.sizeBytes
                else if (body.contentLength() > 0) start + body.contentLength() else 0L
                val total = if (totalAll > 0) totalAll else if (fileTotal > 0) base + fileTotal else 0L
                var done = start
                RandomAccessFile(part, "rw").use { out ->
                    if (append) out.seek(start) else out.setLength(0)
                    val buf = ByteArray(BUFFER)
                    val input = body.byteStream()
                    publish(spec, base + done, total, force = true)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        publish(spec, base + done, total, force = false)
                    }
                }
                if (fileTotal > 0 && done != fileTotal) throw IOException("Incomplete download: $done of $fileTotal bytes")
                states.set(DownloadState(spec.id, DownloadStatus.DOWNLOADING, base + done, total))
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

    private suspend fun verifyAndRename(spec: ModelSpec, p: ModelStore.Part, base: Long, totalAll: Long) {
        val part = p.part
        val size = part.length()
        states.set(DownloadState(spec.id, DownloadStatus.VERIFYING, base + size, if (totalAll > 0) totalAll else base + size))
        val expected = p.sha256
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
        if (!part.renameTo(p.target)) throw IOException("Could not move model into place")
    }

    private suspend fun finish(spec: ModelSpec, size: Long) {
        val id = spec.id
        store.refresh()
        states.set(DownloadState(id, DownloadStatus.DONE, size, size))
        settings.update { s ->
            when (spec.kind) {
                ModelKind.WHISPER -> if (s.activeModelId == null) s.copy(activeModelId = id) else s
                ModelKind.SPEAKER_SEGMENTATION ->
                    if (s.diarization.segmentationModelId == null) s.copy(diarization = s.diarization.copy(segmentationModelId = id)) else s
                ModelKind.SPEAKER_EMBEDDING ->
                    if (s.diarization.embeddingModelId == null) s.copy(diarization = s.diarization.copy(embeddingModelId = id)) else s
                ModelKind.ASR_ZIPFORMER -> if (s.zipformerModelId == null) s.copy(zipformerModelId = id) else s
            }
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val id = inputData.getString(KEY_MODEL_ID)
        return foregroundInfo(id?.let { store.find(it) }, 0, 0)
    }

    private fun foregroundInfo(spec: ModelSpec?, done: Long, total: Long): ForegroundInfo {
        val n = NotificationCompat.Builder(appContext, NotificationChannels.PIPELINE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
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
