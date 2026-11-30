package com.ishay.summery.tasks

import android.content.Context
import com.ishay.summery.R
import com.ishay.summery.domain.LlmCompletion
import com.ishay.summery.domain.RecordingRepository
import com.ishay.summery.domain.SummaryRepository
import com.ishay.summery.domain.SummaryTaskExtractor
import com.ishay.summery.domain.TaskDraft
import com.ishay.summery.domain.TranscriptRepository
import com.ishay.summery.summarize.SummarizeException
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SummaryTaskExtractorImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val recordings: RecordingRepository,
    private val transcripts: TranscriptRepository,
    private val summaries: SummaryRepository,
    private val llm: LlmCompletion,
) : SummaryTaskExtractor {

    override suspend fun extract(recordingId: Long, extraInfo: String?): List<TaskDraft> {
        val recording = recordings.get(recordingId)
            ?: throw SummarizeException(context.getString(R.string.task_extract_no_recording))
        val summary = summaries.get(recordingId)?.markdown?.takeIf { it.isNotBlank() }
        val source = summary
            ?: transcripts.get(recordingId)?.fullText?.takeIf { it.isNotBlank() }
            ?: throw SummarizeException(context.getString(R.string.task_extract_no_source))
        val zone = ZoneId.systemDefault()
        val prompt = SummaryTaskPrompt.build(
            recordingTitle = recording.title,
            recordedAtMs = recording.createdAt,
            source = source,
            fromSummary = summary != null,
            extraInfo = extraInfo,
            nowMs = System.currentTimeMillis(),
            zone = zone,
        )
        val reply = llm.complete(prompt.system, prompt.user)
        return SummaryTaskParser.parse(reply, zone, context.getString(R.string.task_extract_bad_reply))
    }
}
