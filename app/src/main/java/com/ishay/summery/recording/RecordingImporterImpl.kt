package com.ishay.summery.recording

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.ishay.summery.R
import com.ishay.summery.domain.Pipeline
import com.ishay.summery.domain.Recording
import com.ishay.summery.domain.RecordingRepository
import com.ishay.summery.domain.RecordingSource
import com.ishay.summery.domain.RecordingImporter
import com.ishay.summery.domain.SettingsRepository
import com.ishay.summery.domain.TagRepository
import com.ishay.summery.domain.decide
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/** The same (uri, size, lastModified) was already imported. */
class DuplicateImportException(message: String) : Exception(message)

/** The file is unreadable as audio or has no duration. */
class InvalidAudioException(message: String) : Exception(message)

@Singleton
class RecordingImporterImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val storage: AudioStorage,
    private val recordings: RecordingRepository,
    private val pipeline: Pipeline,
    private val settings: SettingsRepository,
    private val tags: TagRepository,
) : RecordingImporter {

    private class SourceInfo(val name: String?, val size: Long, val lastModified: Long)

    private val mutex = Mutex()
    private val prefs by lazy { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }

    override suspend fun import(uri: Uri, fromWatchedFolder: Boolean, folderTagId: Long?, folderPresetId: String?): Long = mutex.withLock {
        withContext(Dispatchers.IO) { importLocked(uri, fromWatchedFolder, folderTagId, folderPresetId) }
    }

    private suspend fun importLocked(uri: Uri, fromWatchedFolder: Boolean, folderTagId: Long?, folderPresetId: String?): Long {
        val info = querySource(uri)
        val key = sha256("$uri|${info.size}|${info.lastModified}")
        if (key in prefs.getStringSet(KEY_IMPORTED, emptySet()).orEmpty()) {
            throw DuplicateImportException(context.getString(R.string.rec_error_duplicate))
        }
        if (info.size > 0 && !storage.hasSpaceFor(info.size)) {
            throw IOException(context.getString(R.string.rec_error_low_storage))
        }

        val target = storage.newImportFile(info.name ?: "audio")
        var inserted = false
        try {
            copy(uri, target)
            val duration = storage.audioDurationMs(target)
            if (duration <= 0L) {
                throw InvalidAudioException(context.getString(R.string.rec_error_not_audio))
            }
            val id = recordings.insert(
                Recording(
                    title = titleOf(info.name),
                    audioPath = target.absolutePath,
                    source = RecordingSource.IMPORT,
                    durationMs = duration,
                    createdAt = if (info.lastModified > 0) info.lastModified else System.currentTimeMillis(),
                    sourceName = info.name,
                    presetId = folderPresetId,
                ),
            )
            inserted = true
            rememberKey(key)
            if (folderTagId != null) {
                try {
                    tags.addFolderTag(id, folderTagId)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // the tag was deleted meanwhile; the import itself must still succeed
                }
            }
            if (fromWatchedFolder) {
                pipeline.onNewRecording(id, settings.current().importRules.decide(info.name, duration))
            } else {
                pipeline.onNewRecording(id)
            }
            return id
        } finally {
            if (!inserted) target.delete()
        }
    }

    private fun titleOf(displayName: String?): String {
        val stem = displayName?.substringBeforeLast('.', displayName)?.trim().orEmpty()
        return stem.ifEmpty { context.getString(R.string.rec_import_default_title) }
    }

    private fun copy(uri: Uri, target: File) {
        val resolver: ContentResolver = context.contentResolver
        try {
            val input = resolver.openInputStream(uri) ?: throw IOException(context.getString(R.string.rec_error_unreadable))
            input.use { source -> FileOutputStream(target).use { out -> source.copyTo(out, COPY_BUFFER) } }
        } catch (e: SecurityException) {
            throw IOException(context.getString(R.string.rec_error_unreadable), e)
        } catch (e: FileNotFoundException) {
            throw IOException(context.getString(R.string.rec_error_unreadable), e)
        }
    }

    private fun querySource(uri: Uri): SourceInfo {
        if (uri.scheme == ContentResolver.SCHEME_FILE) {
            val file = File(uri.path.orEmpty())
            return SourceInfo(file.name, file.length(), file.lastModified())
        }
        val resolver = context.contentResolver
        var name: String? = null
        var size = -1L
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0 && !c.isNull(nameIdx)) name = c.getString(nameIdx)
                    if (sizeIdx >= 0 && !c.isNull(sizeIdx)) size = c.getLong(sizeIdx)
                }
            }
        }
        var lastModified = 0L
        runCatching {
            resolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_LAST_MODIFIED), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) lastModified = c.getLong(0)
            }
        }
        return SourceInfo(name ?: uri.lastPathSegment, size, lastModified)
    }

    @Synchronized
    private fun rememberKey(key: String) {
        val updated = HashSet(prefs.getStringSet(KEY_IMPORTED, emptySet()).orEmpty())
        updated.add(key)
        prefs.edit().putStringSet(KEY_IMPORTED, updated).apply()
    }

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    private companion object {
        const val PREFS = "recording_import"
        const val KEY_IMPORTED = "imported_keys"
        const val COPY_BUFFER = 64 * 1024
    }
}
