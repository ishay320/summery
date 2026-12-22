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
 * Imports audio that appeared in the watched SAF folders (e.g. the dialer's call-recording folder) after each folder
 * was added. Files still being written (modified within [STABLE_AFTER_MS]) wait for the next run.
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
        val folders = settings.current().watchedFolderUris
        state.retain(folders, System.currentTimeMillis())
        for (folderUri in folders) scanFolder(folderUri)
        return Result.success()
    }

    /** Imports what appeared in [folderUri] since its high-water mark. An unreadable folder is left untouched. */
    private suspend fun scanFolder(folderUri: String) {
        val mark = state.highWaterMs(folderUri) ?: return
        val current = settings.current()
        val tagId = current.watchedFolderTags[folderUri]
        val presetId = current.watchedFolderPresets[folderUri]
        val tree = DocumentFile.fromTreeUri(applicationContext, Uri.parse(folderUri))
        if (tree == null || !tree.canRead()) {
            Log.w(TAG, "Watched folder $folderUri is not readable (permission revoked?)")
            return
        }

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
                importer.import(file.uri, fromWatchedFolder = true, folderTagId = tagId, folderPresetId = presetId)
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
        state.setHighWaterMs(folderUri, newMark)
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
