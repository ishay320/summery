package com.ishay.summery.recording

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.ishay.summery.domain.RecordingImporter
import com.ishay.summery.domain.SettingsRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException

/**
 * Imports audio that appeared in the watched SAF folder (e.g. the dialer's call-recording folder) after the folder
 * was chosen. Files still being written (modified within [STABLE_AFTER_MS]) wait for the next run.
 */
@HiltWorker
class WatchedFolderWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val settings: SettingsRepository,
    private val importer: RecordingImporter,
    private val state: WatchedFolderState,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val folderUri = settings.current().watchedFolderUri ?: return Result.success()
        if (state.folderUri != folderUri) {
            state.reset(folderUri, System.currentTimeMillis())
            return Result.success()
        }
        val tree = DocumentFile.fromTreeUri(applicationContext, Uri.parse(folderUri))
        if (tree == null || !tree.canRead()) {
            Log.w(TAG, "Watched folder is not readable (permission revoked?)")
            return Result.success()
        }

        val mark = state.highWaterMs
        val stableBefore = System.currentTimeMillis() - STABLE_AFTER_MS
        val candidates = tree.listFiles()
            .filter { it.isFile && isAudio(it) }
            .map { it to it.lastModified() }
            .filter { (_, modified) -> modified == 0L || modified > mark }
            .sortedBy { it.second }

        var newMark = mark
        var blocked = false
        for ((file, modified) in candidates) {
            if (modified > stableBefore) break
            try {
                importer.import(file.uri)
            } catch (e: DuplicateImportException) {
                // already imported
            } catch (e: InvalidAudioException) {
                Log.w(TAG, "Skipping non-audio file ${file.name}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Import of ${file.name} failed, will retry", e)
                blocked = true
            }
            if (!blocked && modified > newMark) newMark = modified
        }
        state.highWaterMs = newMark
        return Result.success()
    }

    private fun isAudio(file: DocumentFile): Boolean {
        val type = file.type
        if (type != null && type.startsWith("audio/")) return true
        val ext = file.name?.substringAfterLast('.', "")?.lowercase().orEmpty()
        return ext in AUDIO_EXTENSIONS
    }

    private companion object {
        const val TAG = "WatchedFolderWorker"
        const val STABLE_AFTER_MS = 60_000L
        val AUDIO_EXTENSIONS = setOf("m4a", "mp3", "wav", "ogg", "opus", "aac", "amr", "3gp", "flac")
    }
}
