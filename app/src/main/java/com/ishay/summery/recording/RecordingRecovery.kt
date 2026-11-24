package com.ishay.summery.recording

import android.util.Log
import com.ishay.summery.domain.Pipeline
import com.ishay.summery.domain.Recording
import com.ishay.summery.domain.RecordingRepository
import com.ishay.summery.domain.RecordingSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/** Adopts recordings whose service died before the clean stop (marker file still present, no database row). */
@Singleton
class RecordingRecovery @Inject constructor(
    private val storage: AudioStorage,
    private val recordings: RecordingRepository,
    private val pipeline: Pipeline,
    private val holder: RecorderStateHolder,
) {
    private val ran = AtomicBoolean(false)

    suspend fun runOnce() {
        if (!ran.compareAndSet(false, true)) return
        withContext(Dispatchers.IO) { recover() }
    }

    private suspend fun recover() {
        val orphans = storage.orphans()
        if (orphans.isEmpty()) return
        val known = recordings.observeAll().first().map { it.audioPath }.toSet()
        for (orphan in orphans) {
            val path = orphan.audio.absolutePath
            if (path == holder.activeFile) continue
            try {
                if (path in known) {
                    orphan.marker.delete()
                    continue
                }
                val duration = if (orphan.audio.length() > 0) storage.audioDurationMs(orphan.audio) else 0L
                if (duration < MIN_DURATION_MS) {
                    orphan.audio.delete()
                    orphan.marker.delete()
                    continue
                }
                val id = recordings.insert(
                    Recording(
                        title = storage.recordingTitle(orphan.startedAt, recovered = true),
                        audioPath = path,
                        source = RecordingSource.MIC,
                        durationMs = duration,
                        createdAt = orphan.startedAt,
                    ),
                )
                orphan.marker.delete()
                pipeline.onNewRecording(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Recovery of $path failed; marker kept for the next start", e)
            }
        }
    }

    private companion object {
        const val TAG = "RecordingRecovery"
        const val MIN_DURATION_MS = 1_000L
    }
}
