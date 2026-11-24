package com.ishay.summery.recording

import android.content.Context
import android.media.MediaMetadataRetriever
import dagger.hilt.android.qualifiers.ApplicationContext
import com.ishay.summery.R
import java.io.File
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton

/** File layout, crash markers, duration probing and titles for everything under `filesDir/recordings`. */
@Singleton
class AudioStorage @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    class Session(val audio: File, val marker: File, val startedAt: Long)

    class Orphan(val audio: File, val marker: File, val startedAt: Long)

    val dir: File
        get() = File(context.filesDir, DIR_NAME).also { it.mkdirs() }

    fun hasSpaceForRecording(): Boolean = dir.usableSpace > MIN_FREE_BYTES

    fun hasSpaceFor(bytes: Long): Boolean = dir.usableSpace > bytes + MIN_FREE_BYTES

    /** Creates the marker first: it exists for exactly as long as the audio file is not yet owned by the database. */
    fun newSession(): Session {
        val startedAt = System.currentTimeMillis()
        var stamp = startedAt
        var audio = File(dir, "rec_$stamp.ogg")
        while (audio.exists()) {
            stamp++
            audio = File(dir, "rec_$stamp.ogg")
        }
        val marker = File(dir, "rec_$stamp$MARKER_SUFFIX")
        marker.writeText("${audio.absolutePath}\n$startedAt")
        return Session(audio, marker, startedAt)
    }

    fun clearMarker(session: Session) {
        session.marker.delete()
    }

    fun discard(session: Session) {
        session.audio.delete()
        session.marker.delete()
    }

    fun orphans(): List<Orphan> {
        val markers = dir.listFiles { f -> f.isFile && f.name.endsWith(MARKER_SUFFIX) } ?: return emptyList()
        return markers.mapNotNull { marker ->
            val lines = runCatching { marker.readLines() }.getOrNull()
            val path = lines?.getOrNull(0)?.takeIf { it.isNotBlank() }
            val startedAt = lines?.getOrNull(1)?.trim()?.toLongOrNull()
            if (path == null || startedAt == null) {
                marker.delete()
                null
            } else {
                Orphan(File(path), marker, startedAt)
            }
        }
    }

    /** Duration of a readable audio file, 0 when the file is unreadable or has no audio track. */
    fun audioDurationMs(file: File): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            if (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) != "yes") {
                0L
            } else {
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            }
        } catch (e: RuntimeException) {
            0L
        } finally {
            retriever.release()
        }
    }

    fun recordingTitle(startedAt: Long, recovered: Boolean = false): String {
        val stamp = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(startedAt))
        return context.getString(if (recovered) R.string.rec_recovered_title else R.string.rec_default_title, stamp)
    }

    fun newImportFile(displayName: String): File {
        val base = "imported_${System.currentTimeMillis()}_${sanitize(displayName)}"
        var file = File(dir, base)
        var n = 1
        while (file.exists()) {
            file = File(dir, "${n++}_$base")
        }
        return file
    }

    private fun sanitize(name: String): String {
        val ext = name.substringAfterLast('.', "").filter { it.isLetterOrDigit() }.take(8)
        val stem = name.substringBeforeLast('.', name)
            .replace(UNSAFE, "_")
            .trim('_', '.')
            .take(80)
            .ifEmpty { "audio" }
        return if (ext.isEmpty()) stem else "$stem.$ext"
    }

    companion object {
        const val DIR_NAME = "recordings"
        const val MARKER_SUFFIX = ".recording"
        private const val MIN_FREE_BYTES = 50L * 1024 * 1024
        private val UNSAFE = Regex("[^\\p{L}\\p{N}_-]+")
    }
}
