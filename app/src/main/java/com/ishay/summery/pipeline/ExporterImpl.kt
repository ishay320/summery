package com.ishay.summery.pipeline

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import com.ishay.summery.R
import com.ishay.summery.domain.Exporter
import com.ishay.summery.domain.PromptPresetRepository
import com.ishay.summery.domain.RecordingRepository
import com.ishay.summery.domain.SummaryRepository
import com.ishay.summery.domain.TranscriptRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.text.DateFormat as JavaDateFormat
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Singleton
class ExporterImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val recordings: RecordingRepository,
    private val transcripts: TranscriptRepository,
    private val summaries: SummaryRepository,
    private val presets: PromptPresetRepository,
) : Exporter {

    override suspend fun toMarkdown(recordingId: Long, includeTranscript: Boolean): String {
        val recording = recordings.get(recordingId) ?: throw IllegalArgumentException("Recording $recordingId not found")
        val summary = summaries.get(recordingId)
        val transcript = if (includeTranscript) transcripts.get(recordingId) else null
        val names = if (transcript?.segments?.any { it.speaker != null } == true) transcripts.getSpeakerNames(recordingId) else emptyMap()
        val presetName = summary?.let { presets.get(it.presetId)?.name ?: it.presetId }
        val dateText = JavaDateFormat
            .getDateTimeInstance(JavaDateFormat.LONG, JavaDateFormat.SHORT)
            .format(Date(recording.createdAt))
        return MarkdownBuilder.build(
            title = recording.title,
            dateText = dateText,
            durationMs = recording.durationMs,
            presetName = presetName,
            summaryMarkdown = summary?.markdown,
            segments = transcript?.segments?.map { seg ->
                MarkdownSegment(
                    seg.startMs,
                    seg.text,
                    seg.speaker?.let { names[it]?.takeIf(String::isNotBlank) ?: context.getString(R.string.pipe_speaker_default, it + 1) },
                )
            },
            labels = MarkdownLabels(
                summary = context.getString(R.string.pipe_export_summary),
                transcript = context.getString(R.string.pipe_export_transcript),
                duration = context.getString(R.string.pipe_export_duration),
                preset = context.getString(R.string.pipe_export_preset),
            ),
        )
    }

    override suspend fun toShareUri(recordingId: Long, includeTranscript: Boolean): Uri {
        val markdown = toMarkdown(recordingId, includeTranscript)
        val title = recordings.get(recordingId)?.title.orEmpty()
        return withContext(Dispatchers.IO) {
            val file = File(exportDir(), MarkdownBuilder.sanitizeFileName(title) + ".md")
            file.writeText(markdown, Charsets.UTF_8)
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }
    }

    override suspend fun toPlainText(recordingId: Long, includeTranscript: Boolean): String =
        MarkdownBuilder.toPlainText(toMarkdown(recordingId, includeTranscript))

    override suspend fun toDocxUri(recordingId: Long, includeTranscript: Boolean): Uri {
        val markdown = toMarkdown(recordingId, includeTranscript)
        val title = recordings.get(recordingId)?.title.orEmpty()
        return withContext(Dispatchers.IO) {
            val file = File(exportDir(), MarkdownBuilder.sanitizeFileName(title) + ".docx")
            file.writeBytes(DocxBuilder.build(markdown))
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }
    }

    private fun exportDir(): File {
        val dir = File(context.cacheDir, "export").apply { mkdirs() }
        val cutoff = System.currentTimeMillis() - DAY_MS
        dir.listFiles()?.forEach { if (it.lastModified() < cutoff) it.delete() }
        return dir
    }

    private companion object {
        const val DAY_MS = 24L * 60 * 60 * 1000
    }
}
